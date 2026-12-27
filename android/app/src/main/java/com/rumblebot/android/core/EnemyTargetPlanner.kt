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
    fun target(
        frame: Frame,
        hud: CombatHUD,
        topHudBottom: Double? = null,
        cameraAtTop: Boolean = false,
        excludeRect: RectD? = null,
        defenseCenter: PointD? = null
    ): EnemyTarget? {
        val v = frame.contentBounds
        val glyph = hud.slots.sumOf { it.costBounds.height } / max(1, hud.slots.size)
        if (glyph <= 0.0) return null
        // Never scan inside the top HUD bar or the bottom card tray / red card pedestals.
        val scanTop = (topHudBottom ?: (v.minY + v.height * 0.11))
            .coerceIn(v.minY, v.minY + v.height * 0.40)
        val scanBottom = min(hud.top - v.height * 0.02, v.minY + v.height * 0.77)
        val region = RectD(
            v.minX,
            scanTop,
            v.width,
            scanBottom - scanTop
        )
        if (region.height <= 0.0) return null

        val step = max(1, (glyph / 26.0).toInt())
        val components = PixelComponents.find(frame, region, step) { r, g, b ->
            isEnemyBarRed(r, g, b)
        }

        val targets = ArrayList<PointD>()
        val safe = region.insetBy(glyph * 0.6, glyph * 0.4)
        val paddedExclude = excludeRect?.insetBy(-glyph * 0.4, -glyph * 0.4)
        fun isExcluded(rect: RectD? = null, point: PointD? = null): Boolean {
            val ex = paddedExclude ?: return false
            if (rect != null && ex.contains(PointD(rect.midX, rect.midY))) return true
            if (point != null && ex.contains(point)) return true
            return false
        }

        for (component in components) {
            val r = component.rect
            if (component.count < 5) continue

            // Ignore massive VFX/spells, allow slightly wider merged bars.
            if (r.height < glyph * 1.4 && r.width < glyph * 9.5) {
                val aspect = if (r.height > 0.0) r.width / r.height else 0.0
                val cellCols = max(1.0, r.width / step.toDouble())
                val cellRows = max(1.0, r.height / step.toDouble())
                val fillRatio = component.count.toDouble() / (cellCols * cellRows)
                val hasBarFrame = fillRatio >= 0.72 && hasDarkBarBorders(frame, r)

                val isFullBar = hasBarFrame &&
                    aspect > 1.8 &&
                    r.height > glyph * 0.10 &&
                    r.height < glyph * 0.55 &&
                    r.width > glyph * 0.40 &&
                    r.width < glyph * 4.0

                // Damaged HP bar: solid red sliver + dark frame above/below + dark empty track to the right.
                val isDamagedBar = !isFullBar &&
                    hasBarFrame &&
                    r.height > glyph * 0.10 &&
                    r.height < glyph * 0.55 &&
                    r.width > glyph * 0.08 &&
                    r.width < glyph * 2.2 &&
                    aspect >= 0.30 &&
                    hasDarkBarTrack(frame, r, glyph, step)

                // Stretched damaged HP bar: thin top/bottom red fringe pulled bbox across the empty track,
                // lowering fillRatio. Check column-wise solid red fill directly instead.
                val isSolidBar = !isFullBar && !isDamagedBar &&
                    r.height > glyph * 0.10 &&
                    r.height < glyph * 0.55 &&
                    r.width > glyph * 0.45 &&
                    r.width < glyph * 2.5 &&
                    hasSolidBarFill(frame, r, glyph, step)

                val isLevel = !isFullBar && !isDamagedBar && !isSolidBar &&
                    r.height > glyph * 0.15 &&
                    r.height < glyph * 0.85 &&
                    r.width > glyph * 0.13 &&
                    r.width < glyph * 1.4 &&
                    r.width < r.height * 2.3 &&
                    whiteRatio(frame, r, step) >= 0.15

                if (isFullBar || isDamagedBar || isSolidBar || isLevel) {
                    val offset = if (isFullBar || isDamagedBar || isSolidBar) glyph * 2.2 else r.height * 2.2
                    val p = PointD(
                        r.midX.coerceIn(safe.minX, safe.maxX),
                        (r.maxY + offset).coerceIn(safe.minY, safe.maxY)
                    )
                    if (isExcluded(rect = r, point = p)) continue
                    if (targets.none { hypot(it.x - p.x, it.y - p.y) < glyph * 1.4 }) {
                        targets.add(p)
                    }
                }
            }
        }

        // Detect full-HP enemy white level digits framed by a crimson halo + dark border
        // (covers full-HP enemies whose HP bar isn't drawn yet).
        addWhiteEnemyBadges(frame, region, safe, glyph, step, targets, paddedExclude)

        if (targets.isNotEmpty()) {
            val radius = glyph * 5.0
            val defenseLineY = v.minY + v.height * 0.45
            val baseThreats = when {
                cameraAtTop -> emptyList()
                defenseCenter != null -> {
                    val imminent = targets.filter { hypot(it.x - defenseCenter.x, it.y - defenseCenter.y) <= glyph * 6.0 }
                    if (imminent.isNotEmpty()) imminent
                    else targets.filter { hypot(it.x - defenseCenter.x, it.y - defenseCenter.y) <= max(v.width * 0.38, glyph * 8.0) }
                }
                else -> targets.filter { it.y >= defenseLineY }
            }
            val candidates = baseThreats.ifEmpty { targets }
            val defending = baseThreats.isNotEmpty()
            var best = candidates[0]
            var bestCount = 0
            for (p in candidates) {
                var count = 0
                for (q in candidates) {
                    if (hypot(q.x - p.x, q.y - p.y) < radius) count++
                }
                val betterTie = when {
                    defending && defenseCenter != null ->
                        hypot(p.x - defenseCenter.x, p.y - defenseCenter.y) < hypot(best.x - defenseCenter.x, best.y - defenseCenter.y)
                    defending -> p.y > best.y
                    else -> p.y < best.y
                }
                if (count > bestCount || (count == bestCount && betterTie)) {
                    best = p
                    bestCount = count
                }
            }
            return EnemyTarget(best, bestCount, source = if (defending) "base_defense" else "enemy")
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

    /**
     * Real enemy HP bars are solid rectangles framed by crisp dark borders directly above and below.
     * Friendly red costumes (Witch Doctor, Troll, Sappers) and torch flames lack this frame.
     */
    private fun hasDarkBarBorders(frame: Frame, bar: RectD): Boolean {
        val x0 = bar.minX.toInt().coerceAtLeast(0)
        val x1 = min(frame.width, bar.maxX.toInt())
        if (x1 <= x0) return false

        fun darkRatio(y0Raw: Int, y1Raw: Int): Double {
            val y0 = y0Raw.coerceAtLeast(0)
            val y1 = min(frame.height, y1Raw)
            if (y1 <= y0) return 0.0
            var dark = 0
            var samples = 0
            for (y in y0 until y1) {
                for (x in x0 until x1) {
                    val r = frame.red(x, y)
                    val g = frame.green(x, y)
                    val b = frame.blue(x, y)
                    val mx = max(r, max(g, b))
                    if (mx < 90 || (r < 115 && g < 35 && b < 35)) dark++
                    samples++
                }
            }
            return if (samples > 0) dark.toDouble() / samples.toDouble() else 0.0
        }

        val topDark = darkRatio(bar.minY.toInt() - 5, bar.minY.toInt())
        val botDark = darkRatio(bar.maxY.toInt(), bar.maxY.toInt() + 5)
        return topDark >= 0.25 && botDark >= 0.18
    }

    /**
     * High-saturation HP-bar red/damage-orange (allows aura/flash green shift up to 160).
     * Friendly red costumes and flames are still strictly rejected by fillRatio + dark bar borders.
     */
    private fun isEnemyBarRed(r: Double, g: Double, b: Double): Boolean =
        r > 175.0 && g < 160.0 && b < 115.0 && (r - g) > 80.0 && (r - b) > 105.0

    private fun hasSolidBarFill(frame: Frame, bar: RectD, glyph: Double, step: Int): Boolean {
        val x0 = bar.minX.toInt().coerceAtLeast(0)
        val x1 = min(frame.width, bar.maxX.toInt())
        val y0 = bar.minY.toInt().coerceAtLeast(0)
        val y1 = min(frame.height, bar.maxY.toInt())
        if (x1 <= x0 || y1 <= y0) return false
        val s = max(1, step)

        // Still require crisp dark borders directly above and below.
        fun darkRatio(ry0Raw: Int, ry1Raw: Int): Double {
            val ry0 = ry0Raw.coerceAtLeast(0)
            val ry1 = min(frame.height, ry1Raw)
            if (ry1 <= ry0) return 0.0
            var dark = 0
            var samples = 0
            for (y in ry0 until ry1) {
                for (x in x0 until x1) {
                    val r = frame.red(x, y)
                    val g = frame.green(x, y)
                    val b = frame.blue(x, y)
                    val mx = max(r, max(g, b))
                    if (mx < 90 || (r < 115 && g < 35 && b < 35)) dark++
                    samples++
                }
            }
            return if (samples > 0) dark.toDouble() / samples.toDouble() else 0.0
        }
        val topDark = darkRatio(y0 - 5, y0)
        val botDark = darkRatio(y1, y1 + 5)
        if (topDark < 0.18 || botDark < 0.18) return false

        val rowSamples = max(1, (y1 - y0 + s - 1) / s)
        var solidCols = 0
        var x = x0
        while (x < x1) {
            var red = 0
            var y = y0
            while (y < y1) {
                val r = frame.red(x, y).toDouble()
                val g = frame.green(x, y).toDouble()
                val b = frame.blue(x, y).toDouble()
                if (isEnemyBarRed(r, g, b)) red++
                y += s
            }
            if (red >= rowSamples * 0.55) solidCols++
            x += s
        }
        val solidWidth = solidCols * s
        return solidCols >= 6 &&
            solidWidth >= glyph * 0.15 &&
            (hasDarkBarTrack(frame, bar, glyph, step) || solidWidth >= glyph * 0.35)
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
                // Accept neutral dark empty tracks (< 85), dark-maroon depleted tracks e.g. rgb(104,25,21),
                // or bright yellow armor/shield bars directly to the right of the red HP segment.
                val isDark = max(r, max(g, b)) < 85 || (r < 125 && g < 65 && b < 65)
                val isArmorYellow = r > 200 && g > 165 && b < 125 && (r - b) > 95
                if (isDark || isArmorYellow) dark++
                samples++
                x += s
            }
            y += s
        }
        return samples > 0 && dark.toDouble() / samples.toDouble() >= 0.25
    }

    private fun addWhiteEnemyBadges(
        frame: Frame,
        region: RectD,
        safe: RectD,
        glyph: Double,
        step: Int,
        targets: MutableList<PointD>,
        paddedExclude: RectD? = null
    ) {
        val xStart = region.minX.toInt().coerceAtLeast(0)
        val yStart = region.minY.toInt().coerceAtLeast(0)
        val cols = ((region.maxX.toInt().coerceAtMost(frame.width) - xStart) / step).coerceAtLeast(0)
        val rows = ((region.maxY.toInt().coerceAtMost(frame.height) - yStart) / step).coerceAtLeast(0)
        if (cols <= 2 || rows <= 2) return

        val grid = BooleanArray(cols * rows)
        for (gy in 0 until rows) {
            val y = yStart + gy * step
            val rowOff = gy * cols
            for (gx in 0 until cols) {
                val x = xStart + gx * step
                val r = frame.red(x, y)
                val g = frame.green(x, y)
                val b = frame.blue(x, y)
                val mn = min(r, min(g, b))
                val mx = max(r, max(g, b))
                if (mn > 195 && mx - mn < 55) {
                    grid[rowOff + gx] = true
                }
            }
        }

        val visited = BooleanArray(cols * rows)
        val queue = IntArray(cols * rows)
        for (start in grid.indices) {
            if (!grid[start] || visited[start]) continue
            var head = 0
            var tail = 0
            queue[tail++] = start
            visited[start] = true
            var cnt = 0
            var minGx = start % cols
            var maxGx = minGx
            var minGy = start / cols
            var maxGy = minGy

            while (head < tail) {
                val idx = queue[head++]
                cnt++
                val cx = idx % cols
                val cy = idx / cols
                if (cx < minGx) minGx = cx
                if (cx > maxGx) maxGx = cx
                if (cy < minGy) minGy = cy
                if (cy > maxGy) maxGy = cy

                val ny0 = max(0, cy - 1)
                val ny1 = min(rows - 1, cy + 1)
                val nx0 = max(0, cx - 2)
                val nx1 = min(cols - 1, cx + 2)
                for (ny in ny0..ny1) {
                    val rowOff = ny * cols
                    for (nx in nx0..nx1) {
                        val ni = rowOff + nx
                        if (grid[ni] && !visited[ni]) {
                            visited[ni] = true
                            queue[tail++] = ni
                        }
                    }
                }
            }

            if (cnt < 5) continue
            val x0 = xStart + minGx * step
            val x1 = xStart + (maxGx + 1) * step
            val y0 = yStart + minGy * step
            val y1 = yStart + (maxGy + 1) * step
            val rw = (x1 - x0).toDouble()
            val rh = (y1 - y0).toDouble()
            if (rw !in (glyph * 0.14)..(glyph * 0.95) || rh !in (glyph * 0.18)..(glyph * 2.6)) continue
            if (paddedExclude != null && paddedExclude.contains(PointD((x0 + x1) / 2.0, (y0 + y1) / 2.0))) continue

            val rx0 = (x0 - 5).coerceAtLeast(0)
            val rx1 = (x1 + 5).coerceAtMost(frame.width)
            val ry0 = (y0 - 5).coerceAtLeast(0)
            val ry1 = (y1 + 5).coerceAtMost(frame.height)
            var crimson = 0
            var dark = 0
            var blue = 0
            var ringSamples = 0
            var yy = ry0
            while (yy < ry1) {
                var xx = rx0
                while (xx < rx1) {
                    if (xx < x0 || xx >= x1 || yy < y0 || yy >= y1) {
                        val r = frame.red(xx, yy)
                        val g = frame.green(xx, yy)
                        val b = frame.blue(xx, yy)
                        ringSamples++
                        if (r > 135 && (r - g) > 60 && (r - b) > 55 && b < 115) crimson++
                        if (max(r, max(g, b)) < 85) dark++
                        if (b > 140 && (b - r) > 35) blue++
                    }
                    xx += 2
                }
                yy += 2
            }
            if (ringSamples == 0) continue
            val crimsonRatio = crimson.toDouble() / ringSamples.toDouble()
            val darkRatio = dark.toDouble() / ringSamples.toDouble()
            val blueRatio = blue.toDouble() / ringSamples.toDouble()
            if (crimsonRatio >= 0.18 && darkRatio >= 0.06 && blueRatio < 0.03) {
                val p = PointD(
                    ((x0 + x1) / 2.0).coerceIn(safe.minX, safe.maxX),
                    (y1 + min(rh, glyph * 0.45) * 2.2).coerceIn(safe.minY, safe.maxY)
                )
                if (targets.none { hypot(it.x - p.x, it.y - p.y) < glyph * 1.4 }) {
                    targets.add(p)
                }
            }
        }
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
