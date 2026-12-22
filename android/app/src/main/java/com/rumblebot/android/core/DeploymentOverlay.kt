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
    private val distances: IntArray
) {
    data class PickResult(
        val point: PointD,
        val zoneCount: Int,
        val choseUpperZone: Boolean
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
        val minZoneCells = max(3, totalSafe / 20)
        val zones = rawZones.filter { it.cells.size >= minZoneCells }
        if (zones.isEmpty()) {
            return PickResult(point, 1, false)
        }

        // Prefer the upper-most deployment zone (smallest Y = closer to enemy base).
        val upperZone = zones.minByOrNull { it.minY } ?: zones.first()
        val choseUpper = zones.size > 1

        val chosenPoint = if (enemyTarget != null) {
            var bestDist = Double.POSITIVE_INFINITY
            var bestPt = pointOf(upperZone.safestIndex, rMinX, rMinY)
            for (idx in upperZone.cells) {
                val pt = pointOf(idx, rMinX, rMinY)
                val d = hypot(pt.x - enemyTarget.x, pt.y - enemyTarget.y)
                if (d < bestDist) {
                    bestDist = d
                    bestPt = pt
                }
            }
            bestPt
        } else {
            pointOf(upperZone.safestIndex, rMinX, rMinY)
        }

        return PickResult(chosenPoint, zones.size, choseUpper)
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
        fun detect(before: Frame, held: Frame, hud: CombatHUD): DeploymentOverlay? {
            if (before.width != held.width || before.height != held.height) return null
            val bounds = held.contentBounds
            val region = RectD(
                bounds.minX,
                bounds.minY + bounds.height * 0.18,
                bounds.width,
                hud.top - bounds.minY - bounds.height * 0.18
            )
            if (region.height <= 0.0) return null
            val step = max(1, (hud.energyBounds.height / 12.0).toInt())
            val cols = region.width.toInt() / step
            val rows = region.height.toInt() / step
            if (cols <= 2 || rows <= 2) return null

            val infinity = cols + rows
            val distances = IntArray(cols * rows)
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
                    // Calibrated against live Rumble blue placement overlay (e.g. rgb(98,143,204) where g-r=45).
                    if (b > 150 && g > 90 && g < 215 && b - g > 35 && g - r > 32) {
                        distances[y * cols + x] = infinity
                        area++
                        val pr = before.red(px, py)
                        val pg = before.green(px, py)
                        val pb = before.blue(px, py)
                        if (abs(r - pr) + abs(g - pg) + abs(b - pb) > 45) changed++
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
                distances = distances
            )
        }
    }
}
