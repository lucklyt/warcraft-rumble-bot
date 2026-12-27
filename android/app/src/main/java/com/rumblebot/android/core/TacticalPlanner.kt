package com.rumblebot.android.core

import kotlin.math.max
import kotlin.math.min

/**
 * Lightweight battlefield feature detectors for tactical card placement:
 * 1) Active gold veins (golden ore chunks on stone pedestals with warm gold rims)
 *    so 1-cost Kobold Miners can be aimed toward safe mines.
 * 2) Advancing friendly units (vivid blue unit HP bars) so ranged/support DPS can
 *    escort behind tanks instead of walking solo into enemies.
 */
object TacticalPlanner {

    fun detectGoldVeins(frame: Frame, region: RectD, glyph: Double): List<PointD> {
        if (region.isEmpty || glyph <= 0.0) return emptyList()
        val xStart = region.minX.toInt().coerceAtLeast(0)
        val yStart = region.minY.toInt().coerceAtLeast(0)
        val xEnd = region.maxX.toInt().coerceAtMost(frame.width)
        val yEnd = region.maxY.toInt().coerceAtMost(frame.height)
        val step = max(2, (glyph / 20.0).toInt())
        val cols = (xEnd - xStart) / step
        val rows = (yEnd - yStart) / step
        if (cols <= 2 || rows <= 2) return emptyList()

        val grid = BooleanArray(cols * rows)
        for (gy in 0 until rows) {
            val y = yStart + gy * step
            val rowOff = gy * cols
            for (gx in 0 until cols) {
                val x = xStart + gx * step
                val r = frame.red(x, y)
                val g = frame.green(x, y)
                val b = frame.blue(x, y)
                // Require warm amber-gold (r - g >= 20) to exclude yellow-green pumpkin base slime rings.
                if (r > 205 && g > 150 && b < 80 && (r - g) >= 20 && (r - b) > 140 && (g - b) > 85) {
                    grid[rowOff + gx] = true
                }
            }
        }

        val visited = BooleanArray(cols * rows)
        val queue = IntArray(cols * rows)
        val veins = ArrayList<PointD>()
        val pad = max(12, (glyph * 0.30).toInt())
        val ringStep = max(2, step)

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

                val ny0 = max(0, cy - 2)
                val ny1 = min(rows - 1, cy + 2)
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

            if (cnt < 4) continue
            val x0 = xStart + minGx * step
            val x1 = xStart + (maxGx + 1) * step
            val y0 = yStart + minGy * step
            val y1 = yStart + (maxGy + 1) * step
            val rw = (x1 - x0).toDouble()
            val rh = (y1 - y0).toDouble()
            if (rw !in (glyph * 0.16)..(glyph * 1.9) || rh !in (glyph * 0.16)..(glyph * 1.9)) continue

            val rx0 = (x0 - pad).coerceAtLeast(xStart)
            val rx1 = (x1 + pad).coerceAtMost(xEnd)
            val ry0 = (y0 - pad).coerceAtLeast(yStart)
            val ry1 = (y1 + pad).coerceAtMost(yEnd)
            val midRingY = (y0 + y1) / 2

            var stone = 0
            var blueNear = 0
            var ringTotal = 0
            var lowerRim = 0
            var lowerTotal = 0

            var yy = ry0
            while (yy < ry1) {
                var xx = rx0
                while (xx < rx1) {
                    if (xx < x0 || xx >= x1 || yy < y0 || yy >= y1) {
                        val r = frame.red(xx, yy)
                        val g = frame.green(xx, yy)
                        val b = frame.blue(xx, yy)
                        ringTotal++
                        val mx = max(r, max(g, b))
                        val mn = min(r, min(g, b))
                        if (r in 50..165 && g in 50..165 && b in 45..165 && mx - mn < 38) {
                            stone++
                        }
                        if (b > 170 && (b - r) > 80) {
                            blueNear++
                        }
                        if (yy >= midRingY) {
                            lowerTotal++
                            if (r > 150 && g > 100 && b < 80 && (r - b) > 80) {
                                lowerRim++
                            }
                        }
                    }
                    xx += ringStep
                }
                yy += ringStep
            }

            if (ringTotal == 0) continue
            val stoneRatio = stone.toDouble() / ringTotal.toDouble()
            val blueRatio = blueNear.toDouble() / ringTotal.toDouble()
            val rimRatio = if (lowerTotal > 0) lowerRim.toDouble() / lowerTotal.toDouble() else 0.0
            if (stoneRatio >= 0.15 && blueRatio < 0.10 && rimRatio >= 0.04) {
                veins.add(PointD((x0 + x1) / 2.0, (y0 + y1) / 2.0))
            }
        }
        return veins
    }

    fun detectFriendlyUnits(frame: Frame, region: RectD, glyph: Double): List<PointD> {
        if (region.isEmpty || glyph <= 0.0) return emptyList()
        val step = max(2, (glyph / 22.0).toInt())
        val components = PixelComponents.find(frame, region, step) { r, g, b ->
            b > 170.0 && r < 80.0 && (b - r) > 105.0 && (b - g) > 40.0
        }
        val allies = ArrayList<PointD>()
        for (comp in components) {
            if (comp.count < 4) continue
            val r = comp.rect
            // Exclude central tower/base HP bar (~2.4 * glyph) and keep unit-sized blue bars.
            if (r.width in (glyph * 0.34)..(glyph * 1.95) &&
                r.height in (glyph * 0.10)..(glyph * 0.48) &&
                r.width > r.height * 1.6
            ) {
                allies.add(PointD(r.midX, r.maxY + glyph * 1.4))
            }
        }
        return allies
    }
}
