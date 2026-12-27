package com.rumblebot.android.core

import kotlin.math.abs
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min

/**
 * Accepts only a broad, newly visible blue placement overlay and retains its
 * safe interior distance grid so deployment can:
 * 1) Split multiple disconnected placement zones (base, meeting stones, captured towers),
 * 2) Prefer the upper-most zone (advancing upward faster),
 * 3) Pick the safe interior blue pixel closest to observed enemies inside that zone.
 */
data class DeploymentOverlay(
    val point: PointD,
    val clearance: Double,
    val area: Double,
    private val region: RectD,
    private val step: Int,
    private val cols: Int,
    private val rows: Int,
    private val distances: IntArray,
    private val changedMask: BooleanArray = BooleanArray(0)
) {
    data class PickResult(
        val point: PointD,
        val zoneCount: Int,
        val choseUpperZone: Boolean,
        val choseDefenseZone: Boolean = false
    )

    fun chooseTarget(enemyTarget: PointD?): PickResult {
        val rMinX = region.minX.toInt()
        val rMinY = region.minY.toInt()
        val minCellClearance = if (distances.any { it >= 2 }) 2 else 1

        // Find connected safe blue zones (8-neighborhood).
        val visited = BooleanArray(cols * rows)
        val queue = IntArray(cols * rows)
        data class Zone(
            val cells: IntArray,
            val minY: Double,
            val safestIndex: Int
        )

        val rawZones = ArrayList<Zone>()
        for (start in distances.indices) {
            if (visited[start] || distances[start] < minCellClearance) continue
            var head = 0
            var tail = 0
            queue[tail++] = start
            visited[start] = true
            var zoneMinY = Double.POSITIVE_INFINITY
            var safestIdx = start
            var safestClear = distances[start]

            while (head < tail) {
                val i = queue[head++]
                val x = i % cols
                val y = i / cols
                val py = (rMinY + y * step).toDouble()
                if (py < zoneMinY) zoneMinY = py
                if (distances[i] > safestClear) {
                    safestClear = distances[i]
                    safestIdx = i
                }
                for (dy in -1..1) {
                    val ny = y + dy
                    if (ny !in 0 until rows) continue
                    for (dx in -1..1) {
                        if (dx == 0 && dy == 0) continue
                        val nx = x + dx
                        if (nx !in 0 until cols) continue
                        val ni = ny * cols + nx
                        if (!visited[ni] && distances[ni] >= minCellClearance) {
                            visited[ni] = true
                            queue[tail++] = ni
                        }
                    }
                }
            }
            rawZones.add(Zone(queue.copyOf(tail), zoneMinY, safestIdx))
        }

        val totalSafe = rawZones.sumOf { it.cells.size }
        val minZoneCells = max(8, totalSafe / 20)
        // Reject static pale-blue snow/water patches that did not change when the card overlay popped in.
        val zones = rawZones.filter { zone ->
            if (zone.cells.size < minZoneCells) return@filter false
            if (changedMask.size == distances.size) {
                var zChanged = 0
                for (idx in zone.cells) if (changedMask[idx]) zChanged++
                zChanged >= max(1, zone.cells.size / 4)
            } else {
                true
            }
        }
        if (zones.isEmpty()) {
            return PickResult(point, 1, false)
        }

        // Prefer the upper-most deployment zone for offense, unless an enemy is threatening a lower zone.
        val upperZone = zones.minByOrNull { it.minY } ?: zones.first()
        var selectedZone = upperZone
        var choseDefense = false
        if (zones.size > 1 && enemyTarget != null) {
            val defenseThreshold = max(region.width * 0.25, step * 8.0)
            var nearestZone = upperZone
            var nearestDist = Double.POSITIVE_INFINITY
            for (zone in zones) {
                var zoneBest = Double.POSITIVE_INFINITY
                for (idx in zone.cells) {
                    val pt = pointOf(idx, rMinX, rMinY)
                    val d = hypot(pt.x - enemyTarget.x, pt.y - enemyTarget.y)
                    if (d < zoneBest) zoneBest = d
                }
                if (zoneBest < nearestDist) {
                    nearestDist = zoneBest
                    nearestZone = zone
                }
            }
            if (nearestZone !== upperZone && nearestDist <= defenseThreshold) {
                selectedZone = nearestZone
                choseDefense = true
            }
        }
        val choseUpper = zones.size > 1 && selectedZone === upperZone

        // Prefer the top/front-most safe band inside selectedZone so units immediately advance upward.
        val frontBandMaxY = selectedZone.minY + max(step * 2.0, 28.0)
        val frontCells = selectedZone.cells.filter { idx ->
            pointOf(idx, rMinX, rMinY).y <= frontBandMaxY
        }

        val chosenPoint = when {
            enemyTarget != null && (choseDefense || enemyTarget.y > frontBandMaxY + step * 4.0) -> {
                // Enemy is threatening this zone (defending lower base or already past front edge): intercept closest.
                var bestDist = Double.POSITIVE_INFINITY
                var bestPt = pointOf(selectedZone.safestIndex, rMinX, rMinY)
                for (idx in selectedZone.cells) {
                    val pt = pointOf(idx, rMinX, rMinY)
                    val d = hypot(pt.x - enemyTarget.x, pt.y - enemyTarget.y)
                    if (d < bestDist) {
                        bestDist = d
                        bestPt = pt
                    }
                }
                bestPt
            }
            enemyTarget != null && frontCells.isNotEmpty() -> {
                // Enemy/warning is ahead: place along the top-most safe edge aligned with enemy X.
                frontCells.minByOrNull { idx ->
                    val pt = pointOf(idx, rMinX, rMinY)
                    abs(pt.x - enemyTarget.x)
                }?.let { pointOf(it, rMinX, rMinY) } ?: pointOf(selectedZone.safestIndex, rMinX, rMinY)
            }
            frontCells.isNotEmpty() -> {
                // No enemy detected: deploy at the horizontal center of the top-most safe edge.
                val avgX = frontCells.sumOf { pointOf(it, rMinX, rMinY).x } / frontCells.size
                frontCells.minByOrNull { idx ->
                    abs(pointOf(idx, rMinX, rMinY).x - avgX)
                }?.let { pointOf(it, rMinX, rMinY) } ?: pointOf(selectedZone.safestIndex, rMinX, rMinY)
            }
            else -> pointOf(selectedZone.safestIndex, rMinX, rMinY)
        }

        return PickResult(chosenPoint, zones.size, choseUpper, choseDefense)
    }

    private fun pointOf(index: Int, rMinX: Int, rMinY: Int): PointD =
        PointD(
            (rMinX + (index % cols) * step).toDouble(),
            (rMinY + (index / cols) * step).toDouble()
        )

    override fun equals(other: Any?): Boolean {
        if (this === other) return true
        if (other !is DeploymentOverlay) return false
        return point == other.point && clearance == other.clearance && area == other.area
    }

    override fun hashCode(): Int {
        var result = point.hashCode()
        result = 31 * result + clearance.hashCode()
        result = 31 * result + area.hashCode()
        return result
    }

    companion object {
        fun detect(
            before: Frame,
            held: Frame,
            hud: CombatHUD,
            topHudBottom: Double? = null
        ): DeploymentOverlay? {
            if (before.width != held.width || before.height != held.height) return null
            val bounds = held.contentBounds
            val regionTop = (topHudBottom ?: (bounds.minY + bounds.height * 0.16))
                .coerceIn(bounds.minY, hud.top - 1.0)
            val region = RectD(
                bounds.minX,
                regionTop,
                bounds.width,
                hud.top - regionTop
            )
            if (region.height <= 0.0) return null
            val step = max(1, (hud.energyBounds.height / 12.0).toInt())
            val cols = region.width.toInt() / step
            val rows = region.height.toInt() / step
            if (cols <= 2 || rows <= 2) return null

            val infinity = cols + rows
            val distances = IntArray(cols * rows)
            val changedMask = BooleanArray(cols * rows)
            var area = 0
            var changed = 0
            val rMinX = region.minX.toInt()
            val rMinY = region.minY.toInt()

            for (y in 1 until rows - 1) {
                val py = rMinY + y * step
                for (x in 1 until cols - 1) {
                    val px = rMinX + x * step
                    val r = held.red(px, py)
                    val g = held.green(px, py)
                    val b = held.blue(px, py)
                    // Calibrated against both cool snow/stone blue overlays (rgb(177,174,254)) and warm brown-dirt
                    // overlays (rgb(112,137,203)) while static snow/water is filtered per-zone via changedMask.
                    if (b > 150 && g > 90 && b - g > 32 && b - r > 50) {
                        val idx = y * cols + x
                        distances[idx] = infinity
                        area++
                        val pr = before.red(px, py)
                        val pg = before.green(px, py)
                        val pb = before.blue(px, py)
                        if (abs(r - pr) + abs(g - pg) + abs(b - pb) > 45) {
                            changedMask[idx] = true
                            changed++
                        }
                    }
                }
            }
            if (area <= cols * rows / 40 || changed <= area / 5) return null

            // Forward pass (Chebyshev distance transform).
            for (y in 1 until rows - 1) {
                for (x in 1 until cols - 1) {
                    val i = y * cols + x
                    if (distances[i] > 0) {
                        val m = min(
                            min(distances[i - 1], distances[i - cols]),
                            min(distances[i - cols - 1], distances[i - cols + 1])
                        )
                        distances[i] = min(distances[i], 1 + m)
                    }
                }
            }

            // Backward pass.
            var best = 0
            for (y in rows - 2 downTo 1) {
                for (x in cols - 2 downTo 1) {
                    val i = y * cols + x
                    if (distances[i] > 0) {
                        val m = min(
                            min(distances[i + 1], distances[i + cols]),
                            min(distances[i + cols - 1], distances[i + cols + 1])
                        )
                        distances[i] = min(distances[i], 1 + m)
                        if (distances[i] > distances[best]) best = i
                    }
                }
            }

            val clearance = (distances[best] * step).toDouble()
            if (clearance <= hud.energyBounds.height * 0.65) return null
            return DeploymentOverlay(
                point = PointD(
                    (rMinX + (best % cols) * step).toDouble(),
                    (rMinY + (best / cols) * step).toDouble()
                ),
                clearance = clearance,
                area = (area * step * step).toDouble(),
                region = region,
                step = step,
                cols = cols,
                rows = rows,
                distances = distances,
                changedMask = changedMask
            )
        }
    }
}
