package com.rumblebot.android.core

import kotlin.math.abs
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min

data class PixelComponent(val rect: RectD, val count: Int)

object PixelComponents {
    fun find(
        frame: Frame,
        region: RectD,
        step: Int = 1,
        matches: (r: Double, g: Double, b: Double) -> Boolean
    ): List<PixelComponent> {
        val r = region.intersection(frame.bounds).integral()
        if (r.isEmpty) return emptyList()
        val s = max(1, step)
        val columns = max(1, r.width.toInt() / s)
        val rows = max(1, r.height.toInt() / s)
        val mask = ByteArray(columns * rows)
        val rMinX = r.minX.toInt()
        val rMinY = r.minY.toInt()

        for (y in 0 until rows) {
            val py = rMinY + y * s
            for (x in 0 until columns) {
                val px = rMinX + x * s
                val cr = frame.red(px, py).toDouble()
                val cg = frame.green(px, py).toDouble()
                val cb = frame.blue(px, py).toDouble()
                if (matches(cr, cg, cb)) {
                    mask[y * columns + x] = 1
                }
            }
        }

        val result = ArrayList<PixelComponent>()
        val queue = IntArray(columns * rows)
        for (start in mask.indices) {
            if (mask[start].toInt() != 1) continue
            var head = 0
            var tail = 0
            queue[tail++] = start
            mask[start] = 0
            var minX = columns
            var maxX = 0
            var minY = rows
            var maxY = 0

            while (head < tail) {
                val i = queue[head++]
                val x = i % columns
                val y = i / columns
                if (x < minX) minX = x
                if (x > maxX) maxX = x
                if (y < minY) minY = y
                if (y > maxY) maxY = y

                for (dy in -1..1) {
                    val ny = y + dy
                    if (ny !in 0 until rows) continue
                    for (dx in -1..1) {
                        if (dx == 0 && dy == 0) continue
                        val nx = x + dx
                        if (nx !in 0 until columns) continue
                        val ni = ny * columns + nx
                        if (mask[ni].toInt() == 1) {
                            mask[ni] = 0
                            queue[tail++] = ni
                        }
                    }
                }
            }

            result.add(
                PixelComponent(
                    rect = RectD(
                        (rMinX + minX * s).toDouble(),
                        (rMinY + minY * s).toDouble(),
                        ((maxX - minX + 1) * s).toDouble(),
                        ((maxY - minY + 1) * s).toDouble()
                    ),
                    count = tail
                )
            )
        }
        return result
    }
}

data class HandSlot(
    val costBounds: RectD,
    val artwork: RectD,
    val base: RectD
) {
    val center: PointD get() = PointD(artwork.midX, artwork.midY)
}

data class CombatHUD(
    val energyBounds: RectD,
    val slots: List<HandSlot>
) {
    val top: Double get() = slots.minOfOrNull { it.artwork.minY } ?: energyBounds.minY
}

/**
 * Finds the repeated numeral row on the actual hand, then the energy badge below it.
 * Mirrors `HUDLocator` from `native/Core/VisualLayout.swift`.
 */
class HUDLocator {
    fun numeralCandidates(frame: Frame): List<RectD> {
        val viewport = frame.contentBounds
        val region = RectD(viewport.minX, viewport.midY, viewport.width, viewport.height / 2.0)
        val step = max(1, (viewport.width / 900.0).toInt())
        val components = PixelComponents.find(frame, region, step) { r, g, b ->
            val minC = min(r, min(g, b))
            val maxC = max(r, max(g, b))
            val isWhite = minC > 175.0 && maxC - minC < 70.0
            // Buffed / discounted unit costs render in bright green instead of white.
            val isDiscountGreen = g > 155.0 && g > r * 1.18 && g > b * 1.18 && (g - min(r, b)) > 45.0
            isWhite || isDiscountGreen
        }
        val rects = components.filter {
            it.rect.height > viewport.width * 0.014 &&
                it.rect.height < viewport.width * 0.09 &&
                it.rect.width > it.rect.height * 0.12 &&
                it.rect.width < it.rect.height * 1.7 &&
                it.count > 10
        }.map { it.rect }.toMutableList()

        // '10' consists of two disconnected glyphs; combine only aligned close neighbors.
        var merged = true
        while (merged) {
            merged = false
            outer@ for (i in rects.indices) {
                for (j in i + 1 until rects.size) {
                    val a = rects[i]
                    val b = rects[j]
                    val h = max(a.height, b.height)
                    val gap = max(a.minX, b.minX) - min(a.maxX, b.maxX)
                    if (abs(a.midY - b.midY) < h * 0.2 &&
                        gap >= 0.0 && gap < h * 0.3 &&
                        a.union(b).width < h * 1.6 &&
                        min(a.height, b.height) > h * 0.65
                    ) {
                        rects[i] = a.union(b)
                        rects.removeAt(j)
                        merged = true
                        break@outer
                    }
                }
            }
        }
        return rects
    }

    fun locate(frame: Frame): CombatHUD? {
        val candidates = numeralCandidates(frame)
        var bestQuality = Double.NEGATIVE_INFINITY
        var bestCosts: List<RectD>? = null
        var bestEnergy: RectD? = null

        for (seed in candidates) {
            val row = candidates.filter {
                abs(it.midY - seed.midY) < seed.height * 0.35 &&
                    it.height / seed.height > 0.65 &&
                    it.height / seed.height < 1.5
            }.sortedBy { it.midX }
            if (row.size < 3) continue

            val groups = ArrayList<Pair<List<RectD>, Int>>()
            for (i in row.indices) {
                for (j in i + 1 until row.size) {
                    for (gap in 1..3) {
                        val spacing = (row[j].midX - row[i].midX) / gap.toDouble()
                        if (spacing <= seed.height * 2.5 || spacing >= seed.height * 8.0) continue
                        for (offset in 0..3) {
                            val firstX = row[i].midX - spacing * offset.toDouble()
                            val centers = (0 until 4).map { firstX + it * spacing }
                            val observed = centers.map { cx ->
                                row.minByOrNull { abs(it.midX - cx) }
                                    ?.takeIf { abs(it.midX - cx) < spacing * 0.13 }
                            }
                            val support = observed.count { it != null }
                            if (support < 3) continue
                            val four = centers.mapIndexed { k, cx ->
                                observed[k] ?: RectD(
                                    cx - seed.width / 2.0,
                                    seed.minY,
                                    seed.width,
                                    seed.height
                                )
                            }
                            groups.add(four to support)
                        }
                    }
                }
            }

            for ((four, support) in groups) {
                val gaps = (0 until 3).map { four[it + 1].midX - four[it].midX }
                val spacing = gaps.sum() / 3.0
                val h = four.sumOf { it.height } / 4.0
                val maxCostY = four.maxOf { it.maxY }
                val below = candidates.filter {
                    it.minY > maxCostY + h * 0.3 &&
                        it.midY < seed.midY + h * 4.0 &&
                        it.midX < four[0].midX - h * 0.6 &&
                        it.height / h > 0.65 &&
                        it.height / h < 1.8 &&
                        four[0].midX - it.midX < spacing * 0.75
                }
                val energy = below.filter { rect ->
                    val ring = rect.insetBy(-rect.height * 0.4, -rect.height * 0.3)
                        .intersection(frame.bounds)
                    val s = max(1, (rect.height / 12.0).toInt())
                    var gold = 0
                    var samples = 0
                    var y = ring.minY.toInt()
                    while (y < ring.maxY.toInt()) {
                        var x = ring.minX.toInt()
                        while (x < ring.maxX.toInt()) {
                            val r = frame.red(x, y).toDouble()
                            val g = frame.green(x, y).toDouble()
                            val b = frame.blue(x, y).toDouble()
                            if (r > 130.0 && g > 85.0 && r > b * 1.5 && g > b * 1.1) gold++
                            samples++
                            x += s
                        }
                        y += s
                    }
                    gold.toDouble() / max(1, samples).toDouble() > 0.08
                }.maxByOrNull { it.midY } ?: continue

                val avgY = four.sumOf { it.midY } / 4.0
                val quality = support * 10.0 +
                    avgY / frame.contentBounds.height -
                    gaps.sumOf { abs(it - spacing) / spacing }
                if (bestCosts == null || quality > bestQuality) {
                    bestQuality = quality
                    bestCosts = four
                    bestEnergy = energy
                }
            }
        }

        val costs = bestCosts ?: return null
        val energy = bestEnergy ?: return null
        val spacing = (costs[3].midX - costs[0].midX) / 3.0
        val slots = costs.map { cost ->
            val h = cost.height
            HandSlot(
                costBounds = cost.insetBy(-h * 0.08, -h * 0.08),
                artwork = RectD(
                    cost.midX - spacing * 0.35,
                    cost.minY - h * 3.4,
                    spacing * 0.7,
                    h * 2.8
                ).intersection(frame.bounds),
                base = RectD(
                    cost.midX - spacing * 0.43,
                    cost.minY - h * 0.6,
                    spacing * 0.86,
                    h * 1.2
                ).intersection(frame.bounds)
            )
        }
        return CombatHUD(
            energyBounds = energy.insetBy(-energy.height * 0.08, -energy.height * 0.08),
            slots = slots
        )
    }
}

/**
 * Uses visible friendly structure evidence. No hard-coded map position fallback.
 */
class PlacementPlanner {
    fun targets(frame: Frame): List<PointD> {
        val hud = frame.combatHUD ?: return emptyList()
        val v = frame.contentBounds
        val battlefield = RectD(
            v.minX,
            v.minY + v.height * 0.15,
            v.width,
            hud.top - v.minY - v.height * 0.15
        )
        val glyphHeight = hud.slots.sumOf { it.costBounds.height } / max(1, hud.slots.size)
        val step = max(1, (glyphHeight / 8.0).toInt())
        val minExtent = glyphHeight * 0.8
        val components = PixelComponents.find(frame, battlefield, step) { r, g, b ->
            b > 140.0 && g > 65.0 && r < 150.0 && b > r * 1.45 && b > g * 1.05
        }.filter {
            it.rect.width > minExtent && it.rect.height > minExtent &&
                it.count > 18 && it.rect.width < v.width * 0.5 && it.rect.height < v.width * 0.5
        }
        val badges = friendlyBadges(frame, battlefield, hud)
        val bars = PixelComponents.find(frame, battlefield, step) { r, g, b ->
            b > 160.0 && g > 85.0 && g < 205.0 && r < 100.0 && b > g * 1.15
        }.filter {
            it.rect.width > v.width * 0.02 &&
                it.rect.height < v.width * 0.08 &&
                it.rect.width > it.rect.height * 2.0
        }
        val markers = bars.map { it.rect } + badges
        val structures = components.filter { structure ->
            markers.any { marker ->
                abs(marker.midX - structure.rect.midX) < max(structure.rect.width, marker.width) * 1.5 &&
                    marker.midY < structure.rect.midY &&
                    structure.rect.midY - marker.midY < structure.rect.height * 3.5
            }
        }
        val own = structures.maxByOrNull { it.rect.midY } ?: return emptyList()
        val p = PointD(own.rect.midX, own.rect.maxY + own.rect.height * 0.25)
        return if (battlefield.contains(p)) listOf(p) else emptyList()
    }

    private fun friendlyBadges(frame: Frame, battlefield: RectD, hud: CombatHUD): List<RectD> {
        val step = max(1, (hud.energyBounds.height / 25.0).toInt())
        val digitHeight = hud.slots.sumOf { it.costBounds.height } / max(1, hud.slots.size)
        val digits = PixelComponents.find(frame, battlefield, step) { r, g, b ->
            min(r, min(g, b)) > 175.0 && max(r, max(g, b)) - min(r, min(g, b)) < 70.0
        }.filter {
            it.rect.height >= digitHeight * 0.35 &&
                it.rect.height <= digitHeight * 1.4 &&
                it.rect.width > it.rect.height * 0.12 &&
                it.rect.width < it.rect.height * 1.8
        }
        return digits.mapNotNull { digit ->
            val r = digit.rect
            val ring = r.insetBy(-r.height * 1.4, -r.height * 0.3).intersection(battlefield)
            var blue = 0
            var gold = 0
            var samples = 0
            var y = ring.minY.toInt()
            while (y < ring.maxY.toInt()) {
                var x = ring.minX.toInt()
                while (x < ring.maxX.toInt()) {
                    val cr = frame.red(x, y).toDouble()
                    val cg = frame.green(x, y).toDouble()
                    val cb = frame.blue(x, y).toDouble()
                    if (cb > 140.0 && cg > 55.0 && cg < 210.0 && cr < 120.0 && cb > cg * 1.15) blue++
                    if (cr > 130.0 && cg > 85.0 && cr > cb * 1.5 && cg > cb * 1.1) gold++
                    samples++
                    x += step
                }
                y += step
            }
            val denom = max(1, samples).toDouble()
            if (blue / denom >= 0.04 && gold / denom >= 0.08) ring else null
        }
    }
}

class PlacementTracker {
    private var target: PointD? = null
    private var imageSize: SizeD = SizeD.ZERO
    private var handCenters: List<PointD> = emptyList()
    private var lastSeenMs: Long = Long.MIN_VALUE

    fun update(observed: List<PointD>, frame: Frame, nowMs: Long): PointD? {
        val centers = frame.combatHUD?.slots?.map { it.center } ?: emptyList()
        val threshold = (frame.combatHUD?.slots?.firstOrNull()?.artwork?.width ?: 1.0) * 0.2
        val layoutChanged = imageSize != frame.originalSize ||
            centers.size != handCenters.size ||
            centers.zip(handCenters).any { (a, b) -> hypot(a.x - b.x, a.y - b.y) > threshold }
        if (layoutChanged) {
            target = null
            lastSeenMs = Long.MIN_VALUE
        }
        imageSize = frame.originalSize
        handCenters = centers
        observed.firstOrNull()?.let {
            target = it
            lastSeenMs = nowMs
        }
        return if (lastSeenMs != Long.MIN_VALUE && nowMs - lastSeenMs <= 3000L) target else null
    }
}
