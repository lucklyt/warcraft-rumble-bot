package com.rumblebot.android.core

import android.content.res.AssetManager
import android.graphics.BitmapFactory
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sqrt

data class TemplateMatch(
    val score: Double,
    val center: PointD,
    val rect: RectD = RectD.EMPTY
)

/**
 * Multi-scale normalized cross-correlation (NCC) template matcher.
 * Mirrors `TemplateLibrary` from `native/Core/Perception.swift`.
 */
class TemplateLibrary(private val assets: AssetManager?) {
    private data class GrayImage(val width: Int, val height: Int, val data: DoubleArray)

    private val cache = HashMap<String, GrayImage?>()

    private fun loadTemplate(name: String): GrayImage? {
        if (cache.containsKey(name)) return cache[name]
        val img = try {
            assets?.open(name)?.use { stream ->
                val bmp = BitmapFactory.decodeStream(stream) ?: return@use null
                val w = bmp.width
                val h = bmp.height
                val argb = IntArray(w * h)
                bmp.getPixels(argb, 0, w, 0, 0, w, h)
                bmp.recycle()
                val gray = DoubleArray(w * h) { i ->
                    val px = argb[i]
                    val r = (px shr 16) and 0xFF
                    val g = (px shr 8) and 0xFF
                    val b = px and 0xFF
                    0.299 * r + 0.587 * g + 0.114 * b
                }
                GrayImage(w, h, gray)
            }
        } catch (_: Exception) {
            null
        }
        cache[name] = img
        return img
    }

    fun match(
        name: String,
        frame: Frame,
        region: RectD? = null,
        threshold: Double = 0.82,
        objectWidth: ClosedFloatingPointRange<Double>? = null
    ): TemplateMatch? {
        val tpl = loadTemplate(name) ?: return null
        val r = (region ?: frame.contentBounds).intersection(frame.bounds).integral()
        if (r.isEmpty || r.width < 8 || r.height < 8) return null

        val scales = if (objectWidth != null) {
            val sMin = max(0.25, objectWidth.start / tpl.width.toDouble())
            val sMax = min(2.2, objectWidth.endInclusive / tpl.width.toDouble())
            if (sMin > sMax) return null
            val list = ArrayList<Double>()
            var s = sMin
            while (s <= sMax + 1e-6) {
                list.add(s)
                s += max(0.06, (sMax - sMin) / 6.0)
            }
            list
        } else {
            val referenceWidth = frame.contentBounds.width / 720.0
            listOf(0.85, 0.95, 1.0, 1.08, 1.18).map { it * referenceWidth }
        }

        val maxDim = 22.0
        var bestScore = Double.NEGATIVE_INFINITY
        var bestCenter = PointD.ZERO
        var bestRect = RectD.EMPTY

        val rMinX = r.minX.toInt()
        val rMinY = r.minY.toInt()
        val rMaxX = r.maxX.toInt()
        val rMaxY = r.maxY.toInt()

        for (scale in scales) {
            val tw = (tpl.width * scale).roundToInt()
            val th = (tpl.height * scale).roundToInt()
            if (tw < 8 || th < 8 || tw > r.width.toInt() || th > r.height.toInt()) continue

            val sampleStep = max(1, (max(tw, th) / maxDim).roundToInt())
            val cols = max(2, tw / sampleStep)
            val rows = max(2, th / sampleStep)
            val n = cols * rows
            val tVec = DoubleArray(n)
            var tMean = 0.0
            for (sy in 0 until rows) {
                val ty = min(tpl.height - 1, (sy * sampleStep / scale).toInt())
                for (sx in 0 until cols) {
                    val tx = min(tpl.width - 1, (sx * sampleStep / scale).toInt())
                    val v = tpl.data[ty * tpl.width + tx]
                    tVec[sy * cols + sx] = v
                    tMean += v
                }
            }
            tMean /= n
            var tNormSq = 0.0
            for (i in 0 until n) {
                val d = tVec[i] - tMean
                tVec[i] = d
                tNormSq += d * d
            }
            if (tNormSq < 1e-3) continue
            val tNorm = sqrt(tNormSq)

            val stride = max(2, sampleStep * 2)
            var anchorX = rMinX
            var anchorY = rMinY
            var coarseBest = Double.NEGATIVE_INFINITY

            var y = rMinY
            while (y <= rMaxY - th) {
                var x = rMinX
                while (x <= rMaxX - tw) {
                    val score = ncc(frame, x, y, cols, rows, sampleStep, tVec, tNorm)
                    if (score > coarseBest) {
                        coarseBest = score
                        anchorX = x
                        anchorY = y
                    }
                    x += stride
                }
                y += stride
            }

            if (coarseBest < threshold - 0.2) continue

            // Fine refinement around coarse anchor.
            val fineStep = max(1, stride / 3)
            val fyStart = max(rMinY, anchorY - stride)
            val fyEnd = min(rMaxY - th, anchorY + stride)
            val fxStart = max(rMinX, anchorX - stride)
            val fxEnd = min(rMaxX - tw, anchorX + stride)

            var fy = fyStart
            while (fy <= fyEnd) {
                var fx = fxStart
                while (fx <= fxEnd) {
                    val score = ncc(frame, fx, fy, cols, rows, sampleStep, tVec, tNorm)
                    if (score > bestScore) {
                        bestScore = score
                        bestCenter = PointD(fx + tw / 2.0, fy + th / 2.0)
                        bestRect = RectD(fx.toDouble(), fy.toDouble(), tw.toDouble(), th.toDouble())
                    }
                    fx += fineStep
                }
                fy += fineStep
            }
        }

        return if (bestScore >= threshold) TemplateMatch(bestScore, bestCenter, bestRect) else null
    }

    private fun ncc(
        frame: Frame,
        ox: Int,
        oy: Int,
        cols: Int,
        rows: Int,
        step: Int,
        tVec: DoubleArray,
        tNorm: Double
    ): Double {
        val n = cols * rows
        var sum = 0.0
        var sumSq = 0.0
        var dot = 0.0
        for (sy in 0 until rows) {
            val py = oy + sy * step
            val rowOff = sy * cols
            for (sx in 0 until cols) {
                val px = ox + sx * step
                val g = 0.299 * frame.red(px, py) + 0.587 * frame.green(px, py) + 0.114 * frame.blue(px, py)
                sum += g
                sumSq += g * g
                dot += g * tVec[rowOff + sx]
            }
        }
        val mean = sum / n
        val fVar = max(0.0, sumSq - n * mean * mean)
        if (fVar < 1e-3) return 0.0
        val score = dot / (tNorm * sqrt(fVar))
        return if (score.isFinite() && abs(score) <= 1.001) score else 0.0
    }
}
