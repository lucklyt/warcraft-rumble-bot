package com.rumblebot.android.core

import android.graphics.Bitmap
import kotlin.math.max

/**
 * RGBA pixel buffer with automatic dark-edge cropping (letterbox removal).
 * Mirrors `Frame` from `native/Core/Perception.swift`.
 */
class Frame(
    val width: Int,
    val height: Int,
    private val pixels: ByteArray,
    private val rowStride: Int = width * 4
) {
    val bounds: RectD = RectD(0.0, 0.0, width.toDouble(), height.toDouble())
    val originalSize: SizeD = SizeD(width.toDouble(), height.toDouble())
    val contentBounds: RectD by lazy { visibleContent() }
    val combatHUD: CombatHUD? by lazy { HUDLocator().locate(this) }

    fun rgb(x: Int, y: Int): IntArray {
        val cx = x.coerceIn(0, width - 1)
        val cy = y.coerceIn(0, height - 1)
        val i = cy * rowStride + cx * 4
        return intArrayOf(
            pixels[i].toInt() and 0xFF,
            pixels[i + 1].toInt() and 0xFF,
            pixels[i + 2].toInt() and 0xFF
        )
    }

    fun red(x: Int, y: Int): Int {
        val cx = x.coerceIn(0, width - 1)
        val cy = y.coerceIn(0, height - 1)
        return pixels[cy * rowStride + cx * 4].toInt() and 0xFF
    }

    fun green(x: Int, y: Int): Int {
        val cx = x.coerceIn(0, width - 1)
        val cy = y.coerceIn(0, height - 1)
        return pixels[cy * rowStride + cx * 4 + 1].toInt() and 0xFF
    }

    fun blue(x: Int, y: Int): Int {
        val cx = x.coerceIn(0, width - 1)
        val cy = y.coerceIn(0, height - 1)
        return pixels[cy * rowStride + cx * 4 + 2].toInt() and 0xFF
    }

    fun cropBitmap(rect: RectD): Bitmap? {
        val r = rect.intersection(bounds).integral()
        if (r.isEmpty) return null
        val x0 = r.minX.toInt().coerceIn(0, width - 1)
        val y0 = r.minY.toInt().coerceIn(0, height - 1)
        val cw = r.width.toInt().coerceAtMost(width - x0)
        val ch = r.height.toInt().coerceAtMost(height - y0)
        if (cw <= 0 || ch <= 0) return null
        val argb = IntArray(cw * ch)
        for (y in 0 until ch) {
            val rowOffset = (y0 + y) * rowStride
            val dstOffset = y * cw
            for (x in 0 until cw) {
                val i = rowOffset + (x0 + x) * 4
                val red = pixels[i].toInt() and 0xFF
                val green = pixels[i + 1].toInt() and 0xFF
                val blue = pixels[i + 2].toInt() and 0xFF
                argb[dstOffset + x] = (0xFF shl 24) or (red shl 16) or (green shl 8) or blue
            }
        }
        return Bitmap.createBitmap(argb, cw, ch, Bitmap.Config.ARGB_8888)
    }

    private fun visibleContent(): RectD {
        fun darkRow(y: Int): Boolean {
            val step = max(1, width / 160)
            var count = 0
            var dark = 0
            var x = 0
            while (x < width) {
                val r = red(x, y)
                val g = green(x, y)
                val b = blue(x, y)
                if (max(r, max(g, b)) < 12) dark++
                count++
                x += step
            }
            return dark > (count * 0.985).toInt()
        }

        fun darkColumn(x: Int): Boolean {
            val step = max(1, height / 160)
            var count = 0
            var dark = 0
            var y = 0
            while (y < height) {
                val r = red(x, y)
                val g = green(x, y)
                val b = blue(x, y)
                if (max(r, max(g, b)) < 12) dark++
                count++
                y += step
            }
            return dark > (count * 0.985).toInt()
        }

        var top = 0
        var bottom = height
        var left = 0
        var right = width
        while (top < height / 4 && darkRow(top)) top++
        while (bottom > height * 3 / 4 && darkRow(bottom - 1)) bottom--
        while (left < width / 4 && darkColumn(left)) left++
        while (right > width * 3 / 4 && darkColumn(right - 1)) right--
        if (top == height / 4 || left == width / 4) return bounds
        return RectD(left.toDouble(), top.toDouble(), (right - left).toDouble(), (bottom - top).toDouble())
    }

    companion object {
        fun fromBitmap(bitmap: Bitmap): Frame {
            val w = bitmap.width
            val h = bitmap.height
            val argb = IntArray(w * h)
            bitmap.getPixels(argb, 0, w, 0, 0, w, h)
            val rgba = ByteArray(w * h * 4)
            for (i in argb.indices) {
                val px = argb[i]
                val o = i * 4
                rgba[o] = ((px shr 16) and 0xFF).toByte()
                rgba[o + 1] = ((px shr 8) and 0xFF).toByte()
                rgba[o + 2] = (px and 0xFF).toByte()
                rgba[o + 3] = ((px shr 24) and 0xFF).toByte()
            }
            return Frame(w, h, rgba)
        }
    }
}
