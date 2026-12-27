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
        val choseDefenseZone: Boolean = false,
        val tacticalNote: String = ""
    )

    fun chooseTarget(
        enemyTarget: PointD?,
        enemyIsBaseDefense: Boolean = false,
        cardCost: Int? = null,
        goldVeins: List<PointD> = emptyList(),
        friendlyUnits: List<PointD> = emptyList(),
        glyph: Double = 72.0,
        deployParity: Int = 0,
        cardRole: CardRole? = null
    ): PickResult {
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

        val role = cardRole ?: when {
            cardCost == 1 -> CardRole.MINER
            cardCost != null && cardCost >= 4 -> CardRole.TANK
            else -> CardRole.RANGED
        }

        // Real gold veins are non-deployable map obstacles, never deep inside a solid blue zone.
        val filteredVeins = goldVeins.filter { cellDistanceAt(it) < 3 }

        // Prefer the upper-most deployment zone for offense, unless an enemy threatens a lower zone
        // or a miner sees a safe gold vein in another zone.
        val upperZone = zones.minByOrNull { it.minY } ?: zones.first()
        var selectedZone = upperZone
        var choseDefense = false
        val safeVeins = if (role == CardRole.MINER) {
            filteredVeins.filter { v ->
                enemyTarget == null || hypot(v.x - enemyTarget.x, v.y - enemyTarget.y) > glyph * 3.2
            }
        } else {
            emptyList()
        }

        if (zones.size > 1 && enemyTarget != null && !(role == CardRole.MINER && safeVeins.isNotEmpty())) {
            val defenseThreshold = max(region.width * 0.42, glyph * 7.0)
            var nearestZone = upperZone
            var nearestDist = Double.POSITIVE_INFINITY
            var upperDist = Double.POSITIVE_INFINITY
            for (zone in zones) {
                var zoneBest = Double.POSITIVE_INFINITY
                for (idx in zone.cells) {
                    val pt = pointOf(idx, rMinX, rMinY)
                    val d = hypot(pt.x - enemyTarget.x, pt.y - enemyTarget.y)
                    if (d < zoneBest) zoneBest = d
                }
                if (zone === upperZone) upperDist = zoneBest
                if (zoneBest < nearestDist) {
                    nearestDist = zoneBest
                    nearestZone = zone
                }
            }
            if (nearestZone !== upperZone && nearestDist <= defenseThreshold && nearestDist + glyph * 1.2 < upperDist) {
                selectedZone = nearestZone
                choseDefense = true
            }
        } else if (zones.size > 1 && role == CardRole.MINER && safeVeins.isNotEmpty()) {
            val targetVein = safeVeins.first()
            selectedZone = zones.minByOrNull { zone ->
                zone.cells.minOf { idx ->
                    val pt = pointOf(idx, rMinX, rMinY)
                    hypot(pt.x - targetVein.x, pt.y - targetVein.y)
                }
            } ?: upperZone
        }
        val choseUpper = zones.size > 1 && selectedZone === upperZone

        // Prefer the top/front-most safe band inside selectedZone so units immediately advance upward.
        val frontBandMaxY = selectedZone.minY + max(step * 2.0, 28.0)
        val frontCells = selectedZone.cells.filter { idx ->
            pointOf(idx, rMinX, rMinY).y <= frontBandMaxY
        }
        val bandCells = frontCells.ifEmpty { selectedZone.cells.toList() }
        val zonePoints = selectedZone.cells.map { pointOf(it, rMinX, rMinY) }
        val zoneMinX = zonePoints.minOf { it.x }
        val zoneMaxX = zonePoints.maxOf { it.x }
        val zoneMaxY = zonePoints.maxOf { it.y }
        val zoneMidX = (zoneMinX + zoneMaxX) / 2.0
        val zoneWidth = max(1.0, zoneMaxX - zoneMinX)
        val zoneMinDist = if (enemyTarget != null) {
            zonePoints.minOf { hypot(it.x - enemyTarget.x, it.y - enemyTarget.y) }
        } else {
            Double.POSITIVE_INFINITY
        }

        val advancingAlly = friendlyUnits
            .filter { it.y <= selectedZone.minY + glyph * 2.5 }
            .minByOrNull { ally ->
                if (enemyTarget != null) abs(ally.x - enemyTarget.x) else ally.y
            }
            ?.takeIf { ally ->
                enemyTarget == null || abs(ally.x - enemyTarget.x) <= glyph * 4.5
            }

        var tacticalNote = ""
        val chosenPoint: PointD = when {
            // A. Kobold Miner: mine safe gold veins or dodge away from active combat lane.
            role == CardRole.MINER -> {
                if (safeVeins.isNotEmpty()) {
                    val vein = safeVeins.minByOrNull { v ->
                        zonePoints.minOf { pt -> hypot(pt.x - v.x, pt.y - v.y) }
                    }!!
                    tacticalNote = "采矿"
                    zonePoints.minByOrNull { pt -> hypot(pt.x - vein.x, pt.y - vein.y) }
                        ?: pointOf(selectedZone.safestIndex, rMinX, rMinY)
                } else {
                    tacticalNote = "避战采矿"
                    val dodgeX = when {
                        enemyTarget != null && enemyTarget.x < zoneMidX -> zoneMinX + zoneWidth * 0.78
                        enemyTarget != null -> zoneMinX + zoneWidth * 0.22
                        deployParity % 2 == 0 -> zoneMinX + zoneWidth * 0.22
                        else -> zoneMinX + zoneWidth * 0.78
                    }
                    bandCells.minByOrNull { idx ->
                        abs(pointOf(idx, rMinX, rMinY).x - dodgeX)
                    }?.let { pointOf(it, rMinX, rMinY) } ?: pointOf(selectedZone.safestIndex, rMinX, rMinY)
                }
            }

            // B. Base / in-zone defense: tanks body-block, melee engage, ranged/flying kite at stand-off range.
            enemyTarget != null && (choseDefense || enemyIsBaseDefense || (enemyTarget.y > frontBandMaxY + step * 4.0 && zoneMinDist <= glyph * 5.5)) -> {
                when {
                    role == CardRole.TANK -> {
                        tacticalNote = "前顶拦截"
                        val idealDist = if (zoneMinDist < glyph * 1.6) glyph * 1.25 else zoneMinDist
                        zonePoints.minByOrNull { pt ->
                            val d = hypot(pt.x - enemyTarget.x, pt.y - enemyTarget.y)
                            val behindPenalty = if (pt.y < enemyTarget.y) glyph * 0.5 else 0.0
                            abs(d - idealDist) + behindPenalty
                        } ?: pointOf(selectedZone.safestIndex, rMinX, rMinY)
                    }
                    role == CardRole.MELEE -> {
                        tacticalNote = "近战拦截"
                        val idealDist = if (zoneMinDist < glyph * 1.2) glyph * 1.0 else zoneMinDist
                        zonePoints.minByOrNull { pt ->
                            val d = hypot(pt.x - enemyTarget.x, pt.y - enemyTarget.y)
                            abs(d - idealDist)
                        } ?: pointOf(selectedZone.safestIndex, rMinX, rMinY)
                    }
                    zoneMinDist < glyph * 2.2 -> {
                        tacticalNote = "拉扯回防"
                        val idealDist = glyph * 2.7
                        val enemyDistFromMid = abs(enemyTarget.x - zoneMidX)
                        zonePoints.minByOrNull { pt ->
                            val d = hypot(pt.x - enemyTarget.x, pt.y - enemyTarget.y)
                            val backBonus = if (pt.y >= enemyTarget.y) glyph * 0.25 else 0.0
                            // Keep ranged defenders on the tower-shielded inner/opposite side of the base
                            // instead of spawning further outside behind incoming enemy waves.
                            val outsidePenalty = if (enemyDistFromMid > glyph * 0.8 &&
                                abs(pt.x - zoneMidX) > enemyDistFromMid
                            ) glyph * 0.9 else 0.0
                            abs(d - idealDist) - backBonus + outsidePenalty
                        } ?: pointOf(selectedZone.safestIndex, rMinX, rMinY)
                    }
                    else -> {
                        tacticalNote = "回防拦截"
                        zonePoints.minByOrNull { pt -> hypot(pt.x - enemyTarget.x, pt.y - enemyTarget.y) }
                            ?: pointOf(selectedZone.safestIndex, rMinX, rMinY)
                    }
                }
            }

            // C. Offensive push / ally synergy with lateral anti-AoE spread.
            (enemyTarget != null || advancingAlly != null) -> {
                val anchorX = advancingAlly?.x ?: enemyTarget!!.x
                val spread = if (role == CardRole.TANK) {
                    0.0
                } else {
                    (if (deployParity % 2 == 0) -1.0 else 1.0) * glyph * 0.45
                }
                val desiredX = anchorX + spread
                if (advancingAlly != null && (role == CardRole.RANGED || role == CardRole.FLYING)) {
                    tacticalNote = "后排协同"
                    val desiredY = min(zoneMaxY, selectedZone.minY + glyph * 0.85)
                    val escortBand = zonePoints.filter { it.y <= selectedZone.minY + glyph * 1.6 }
                        .ifEmpty { zonePoints }
                    escortBand.minByOrNull { pt -> hypot(pt.x - desiredX, pt.y - desiredY) }
                        ?: pointOf(selectedZone.safestIndex, rMinX, rMinY)
                } else {
                    if (advancingAlly != null) tacticalNote = "前排协同"
                    bandCells.minByOrNull { idx ->
                        abs(pointOf(idx, rMinX, rMinY).x - desiredX)
                    }?.let { pointOf(it, rMinX, rMinY) } ?: pointOf(selectedZone.safestIndex, rMinX, rMinY)
                }
            }

            // D. Open-field two-lane split: avoid center obstacle/divider by alternating 28% / 72% lanes.
            else -> {
                tacticalNote = "分路推进"
                val bandMinX = bandCells.minOf { pointOf(it, rMinX, rMinY).x }
                val bandMaxX = bandCells.maxOf { pointOf(it, rMinX, rMinY).x }
                val bandSpan = max(1.0, bandMaxX - bandMinX)
                val laneFrac = when {
                    filteredVeins.isNotEmpty() -> if (filteredVeins.first().x < (bandMinX + bandMaxX) / 2.0) 0.28 else 0.72
                    (deployParity / 2) % 2 == 0 -> 0.28
                    else -> 0.72
                }
                val targetX = bandMinX + bandSpan * laneFrac
                bandCells.minByOrNull { idx ->
                    abs(pointOf(idx, rMinX, rMinY).x - targetX)
                }?.let { pointOf(it, rMinX, rMinY) } ?: pointOf(selectedZone.safestIndex, rMinX, rMinY)
            }
        }

        return PickResult(chosenPoint, zones.size, choseUpper, choseDefense, tacticalNote)
    }

    private fun cellDistanceAt(pt: PointD): Int {
        val gx = ((pt.x - region.minX) / step).toInt()
        val gy = ((pt.y - region.minY) / step).toInt()
        if (gx !in 0 until cols || gy !in 0 until rows) return 0
        return distances[gy * cols + gx]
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
                    // Calibrated against cool snow/stone blue overlays (rgb(177,174,254)), warm brown-dirt
                    // overlays (rgb(112,137,203)), and yellow-sand beach overlays (rgb(165,172,209)).
                    // Static snow/water is filtered per-zone via changedMask.
                    if (b > 150 && g > 90 && b - g > 28 && b - r > 36) {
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
