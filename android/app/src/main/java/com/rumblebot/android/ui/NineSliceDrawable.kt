package com.rumblebot.android.ui

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.ColorFilter
import android.graphics.Paint
import android.graphics.PixelFormat
import android.graphics.Rect
import android.graphics.RectF
import android.graphics.drawable.Drawable
import androidx.annotation.DrawableRes
import kotlin.math.min

/**
 * Runtime 9-slice drawable matching macOS `NineSlice` from `WarcraftTheme.swift`.
 * Keeps source corners crisp while stretching edges and center cleanly to any size.
 */
class NineSliceDrawable(
    private val bitmap: Bitmap,
    private val sliceTop: Int,
    private val sliceLeft: Int,
    private val sliceBottom: Int,
    private val sliceRight: Int,
    private val edgeTopPx: Float,
    private val edgeLeftPx: Float,
    private val edgeBottomPx: Float,
    private val edgeRightPx: Float
) : Drawable() {

    private val paint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
    private val src = Rect()
    private val dst = RectF()

    override fun draw(canvas: Canvas) {
        val b = bounds
        if (b.isEmpty || bitmap.isRecycled) return

        val sw = bitmap.width
        val sh = bitmap.height
        val sl = sliceLeft.coerceIn(0, sw / 2)
        val sr = sliceRight.coerceIn(0, sw / 2)
        val st = sliceTop.coerceIn(0, sh / 2)
        val sb = sliceBottom.coerceIn(0, sh / 2)

        val dw = b.width().toFloat()
        val dh = b.height().toFloat()
        val hScale = min(1f, dw / (edgeLeftPx + edgeRightPx).coerceAtLeast(1f))
        val vScale = min(1f, dh / (edgeTopPx + edgeBottomPx).coerceAtLeast(1f))
        val el = edgeLeftPx * hScale
        val er = edgeRightPx * hScale
        val et = edgeTopPx * vScale
        val eb = edgeBottomPx * vScale

        val sx = intArrayOf(0, sl, sw - sr, sw)
        val sy = intArrayOf(0, st, sh - sb, sh)
        val dx = floatArrayOf(b.left.toFloat(), b.left + el, b.right - er, b.right.toFloat())
        val dy = floatArrayOf(b.top.toFloat(), b.top + et, b.bottom - eb, b.bottom.toFloat())

        for (row in 0 until 3) {
            if (sy[row + 1] <= sy[row] || dy[row + 1] <= dy[row]) continue
            for (col in 0 until 3) {
                if (sx[col + 1] <= sx[col] || dx[col + 1] <= dx[col]) continue
                src.set(sx[col], sy[row], sx[col + 1], sy[row + 1])
                dst.set(dx[col], dy[row], dx[col + 1], dy[row + 1])
                canvas.drawBitmap(bitmap, src, dst, paint)
            }
        }
    }

    override fun setAlpha(alpha: Int) {
        paint.alpha = alpha
        invalidateSelf()
    }

    override fun setColorFilter(colorFilter: ColorFilter?) {
        paint.colorFilter = colorFilter
        invalidateSelf()
    }

    @Deprecated("Deprecated in Java")
    override fun getOpacity(): Int = PixelFormat.TRANSLUCENT

    companion object {
        private val cache = HashMap<Int, Bitmap>()

        private fun bitmapOf(context: Context, @DrawableRes resId: Int): Bitmap {
            return cache.getOrPut(resId) {
                val opts = BitmapFactory.Options().apply { inScaled = false }
                BitmapFactory.decodeResource(context.resources, resId, opts)
            }
        }

        fun create(
            context: Context,
            @DrawableRes resId: Int,
            slice: Int,
            edgeDp: Float
        ): NineSliceDrawable = create(context, resId, slice, slice, slice, slice, edgeDp, edgeDp, edgeDp, edgeDp)

        fun create(
            context: Context,
            @DrawableRes resId: Int,
            sliceTop: Int,
            sliceLeft: Int,
            sliceBottom: Int,
            sliceRight: Int,
            edgeTopDp: Float,
            edgeLeftDp: Float,
            edgeBottomDp: Float,
            edgeRightDp: Float
        ): NineSliceDrawable {
            val d = context.resources.displayMetrics.density
            return NineSliceDrawable(
                bitmap = bitmapOf(context, resId),
                sliceTop = sliceTop,
                sliceLeft = sliceLeft,
                sliceBottom = sliceBottom,
                sliceRight = sliceRight,
                edgeTopPx = edgeTopDp * d,
                edgeLeftPx = edgeLeftDp * d,
                edgeBottomPx = edgeBottomDp * d,
                edgeRightPx = edgeRightDp * d
            )
        }
    }
}
