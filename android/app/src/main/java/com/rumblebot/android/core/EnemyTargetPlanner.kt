package com.rumblebot.android.core

import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min

data class EnemyTarget(val point: PointD, val neighbors: Int)

/**
 * Finds enemy health bars / level badges on the held-card frame and picks the densest cluster.
 * Mirrors `EnemyTargetPlanner` from `native/Core/EnemyTargetPlanner.swift`.
 */
class EnemyTargetPlanner {
    fun target(frame: Frame, hud: CombatHUD): EnemyTarget? {
        val v = frame.contentBounds
        val glyph = hud.slots.sumOf { it.costBounds.height } / max(1, hud.slots.size)
        if (glyph <= 0.0) return null
        val region = RectD(
            v.minX,
            v.minY + v.height * 0.18,
            v.width,
            hud.top - v.minY - v.height * 0.18
        )
        if (region.height <= 0.0) return null

        val step = max(1, (glyph / 18.0).toInt())
        val components = PixelComponents.find(frame, region, step) { r, g, b ->
            r > 140.0 && r > g * 1.65 && r > b * 1.7 && g < 130.0 && b < 120.0
        }

        val targets = ArrayList<PointD>()
        val safe = region.insetBy(glyph, glyph)
        for (component in components) {
            val r = component.rect
            if (component.count <= 8 || r.width >= glyph * 8.0 || r.height >= glyph * 1.3) continue
            val isBar = r.width > r.height * 2.8 &&
                r.height > glyph * 0.12 &&
                r.height < glyph * 0.65 &&
                r.width > glyph * 1.1

            var white = 0
            var samples = 0
            if (!isBar && r.height > glyph * 0.3 && r.width > glyph * 0.35 && r.width < r.height * 3.0) {
                var y = r.minY.toInt()
                while (y < r.maxY.toInt()) {
                    var x = r.minX.toInt()
                    while (x < r.maxX.toInt()) {
                        val red = frame.red(x, y)
                        val green = frame.green(x, y)
                        val blue = frame.blue(x, y)
                        samples++
                        val minC = min(red, min(green, blue))
                        val maxC = max(red, max(green, blue))
                        if (minC > 185 && maxC - minC < 65) white++
                        x += step
                    }
                    y += step
                }
            }
            val isLevel = samples > 0 && white.toDouble() / samples.toDouble() > 0.06
            if (!isBar && !isLevel) continue

            val p = PointD(r.midX, r.maxY + (if (isBar) glyph * 2.4 else r.height * 2.4))
            if (!safe.contains(p)) continue
            if (targets.any { hypot(it.x - p.x, it.y - p.y) < glyph * 1.5 }) continue
            targets.add(p)
        }

        if (targets.isEmpty()) return null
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
        return EnemyTarget(best, bestCount)
    }
}
