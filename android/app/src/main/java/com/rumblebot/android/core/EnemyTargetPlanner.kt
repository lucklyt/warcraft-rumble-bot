package com.rumblebot.android.core

import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min

data class EnemyTarget(val point: PointD, val neighbors: Int, val source: String = "enemy")

/**
 * Finds enemy targets on the held-card frame:
 * 1) Full & damaged enemy health bars (checks dark empty-bar track to the right of short red fills).
 * 2) Enemy red level badges (accepts white digits inside or slightly overlapping adjacent badges).
 * 3) Off-screen incoming enemy warning portraits (red ring + upward pointer near the top lane)
 *    so units still intercept on the correct lane when no enemy HP bar is currently in view.
 */
class EnemyTargetPlanner {
    fun target(frame: Frame, hud: CombatHUD): EnemyTarget? {
        val v = frame.contentBounds
        val glyph = hud.slots.sumOf { it.costBounds.height } / max(1, hud.slots.size)
        if (glyph <= 0.0) return null
        val region = RectD(
            v.minX,
            v.minY + v.height * 0.11,
            v.width,
            hud.top - v.minY - v.height * 0.11
        )
        if (region.height <= 0.0) return null

        val step = max(1, (glyph / 26.0).toInt())
        // High-saturation HP-bar red completely excludes brown/orange canyon rock backgrounds.
        val components = PixelComponents.find(frame, region, step) { r, g, b ->
            r > 175.0 && g < 105.0 && b < 105.0 && (r - max(g, b)) > 105.0
        }

        val targets = ArrayList<PointD>()
        val safe = region.insetBy(glyph * 0.6, glyph * 0.4)

        for (component in components) {
            val r = component.rect
            if (component.count < 5) continue

            // Ignore massive VFX/spells, allow slightly wider merged bars.
            if (r.height < glyph * 1.4 && r.width < glyph * 9.5) {
                val aspect = if (r.height > 0.0) r.width / r.height else 0.0
                val isFullBar = aspect > 1.8 &&
                    r.height > glyph * 0.10 &&
                    r.height < glyph * 0.55 &&
                    r.width > glyph * 0.45 &&
                    r.width < glyph * 4.0

                // Damaged HP bar: even a sliver of red fill on the left + dark empty bar track to the right.
                val isDamagedBar = !isFullBar &&
                    r.height > glyph * 0.10 &&
                    r.height < glyph * 0.55 &&
                    r.width > glyph * 0.08 &&
                    r.width < glyph * 2.2 &&
                    aspect >= 0.30 &&
                    hasDarkBarTrack(frame, r, glyph, step)

                val isLevel = !isFullBar && !isDamagedBar &&
                    r.height > glyph * 0.15 &&
                    r.height < glyph * 0.85 &&
                    r.width > glyph * 0.13 &&
                    r.width < glyph * 1.4 &&
                    r.width < r.height * 2.3 &&
                    whiteRatio(frame, r, step) >= 0.15

                if (isFullBar || isDamagedBar || isLevel) {
                    val offset = if (isFullBar || isDamagedBar) glyph * 2.2 else r.height * 2.2
                    val p = PointD(
                        r.midX.coerceIn(safe.minX, safe.maxX),
                        (r.maxY + offset).coerceIn(safe.minY, safe.maxY)
                    )
                    if (targets.none { hypot(it.x - p.x, it.y - p.y) < glyph * 1.4 }) {
                        targets.add(p)
                    }
                }
            }
        }

        if (targets.isNotEmpty()) {
            val radius = glyph * 5.0
            var best = targets[0]
            var bestCount = 0
            for (p in targets) {
                var count = 0
                for (q in targets) {
                    if (hypot(q.x - p.x, q.y - p.y) < radius) count++
                }
                if (count > bestCount || (count == bestCount && p.y < best.y)) {
                    best = p
                    bestCount = count
                }
            }
            return EnemyTarget(best, bestCount, source = "enemy")
        }

        // Fallback: detect red incoming-enemy warning portrait bubbles in the upper third
        // (circle + triangle arrow pointing to an approaching enemy off the top edge).
        val warningZoneBottom = v.minY + v.height * 0.42
        val warning = components.firstOrNull { comp ->
            val r = comp.rect
            val aspect = if (r.height > 0.0) r.width / r.height else 0.0
            r.midY < warningZoneBottom &&
                r.width in (glyph * 1.1)..(glyph * 4.5) &&
                r.height in (glyph * 1.1)..(glyph * 5.2) &&
                aspect in 0.55..1.35 &&
                comp.count >= 40
        }
        if (warning != null) {
            val laneX = warning.rect.midX.coerceIn(safe.minX, safe.maxX)
            val aimY = (warning.rect.maxY + glyph * 1.5).coerceIn(safe.minY, safe.maxY)
            return EnemyTarget(PointD(laneX, aimY), 1, source = "warning")
        }

        return null
    }

    private fun hasDarkBarTrack(frame: Frame, bar: RectD, glyph: Double, step: Int): Boolean {
        val xStart = bar.maxX.toInt()
        val xEnd = min(frame.width - 1, (bar.maxX + glyph * 0.55).toInt())
        val yStart = bar.minY.toInt().coerceAtLeast(0)
        val yEnd = min(frame.height - 1, bar.maxY.toInt())
        if (xEnd - xStart < glyph * 0.20 || yEnd <= yStart) return false

        var dark = 0
        var samples = 0
        val s = max(1, step)
        var y = yStart
        while (y < yEnd) {
            var x = xStart
            while (x < xEnd) {
                val r = frame.red(x, y)
                val g = frame.green(x, y)
                val b = frame.blue(x, y)
                if (max(r, max(g, b)) < 85) dark++
                samples++
                x += s
            }
            y += s
        }
        return samples > 0 && dark.toDouble() / samples.toDouble() >= 0.25
    }

    private fun whiteRatio(frame: Frame, r: RectD, step: Int): Double {
        val s = max(1, step)
        var white = 0
        var samples = 0
        var y = r.minY.toInt().coerceAtLeast(0)
        val yEnd = min(frame.height, r.maxY.toInt())
        val xEnd = min(frame.width, r.maxX.toInt())
        while (y < yEnd) {
            var x = r.minX.toInt().coerceAtLeast(0)
            while (x < xEnd) {
                val red = frame.red(x, y)
                val green = frame.green(x, y)
                val blue = frame.blue(x, y)
                samples++
                val mn = min(red, min(green, blue))
                val mx = max(red, max(green, blue))
                if (mn > 185 && mx - mn < 65) white++
                x += s
            }
            y += s
        }
        return if (samples > 0) white.toDouble() / samples.toDouble() else 0.0
    }
}
