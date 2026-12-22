package com.rumblebot.android.core

import kotlin.math.ceil
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.min

data class PointD(val x: Double, val y: Double) {
    companion object {
        val ZERO = PointD(0.0, 0.0)
    }
}

data class SizeD(val width: Double, val height: Double) {
    companion object {
        val ZERO = SizeD(0.0, 0.0)
    }
}

data class RectD(
    val x: Double,
    val y: Double,
    val width: Double,
    val height: Double
) {
    val minX: Double get() = x
    val minY: Double get() = y
    val maxX: Double get() = x + width
    val maxY: Double get() = y + height
    val midX: Double get() = x + width / 2.0
    val midY: Double get() = y + height / 2.0
    val isEmpty: Boolean get() = width <= 0.0 || height <= 0.0

    fun insetBy(dx: Double, dy: Double): RectD =
        RectD(x + dx, y + dy, width - dx * 2.0, height - dy * 2.0)

    fun union(other: RectD): RectD {
        if (isEmpty) return other
        if (other.isEmpty) return this
        val nx = min(minX, other.minX)
        val ny = min(minY, other.minY)
        val rx = max(maxX, other.maxX)
        val ry = max(maxY, other.maxY)
        return RectD(nx, ny, rx - nx, ry - ny)
    }

    fun intersection(other: RectD): RectD {
        val nx = max(minX, other.minX)
        val ny = max(minY, other.minY)
        val rx = min(maxX, other.maxX)
        val ry = min(maxY, other.maxY)
        return if (rx <= nx || ry <= ny) EMPTY else RectD(nx, ny, rx - nx, ry - ny)
    }

    fun integral(): RectD {
        if (isEmpty) return EMPTY
        val nx = floor(minX)
        val ny = floor(minY)
        val rx = ceil(maxX)
        val ry = ceil(maxY)
        return RectD(nx, ny, max(0.0, rx - nx), max(0.0, ry - ny))
    }

    fun contains(point: PointD): Boolean =
        !isEmpty && point.x >= minX && point.x < maxX && point.y >= minY && point.y < maxY

    companion object {
        val EMPTY = RectD(0.0, 0.0, 0.0, 0.0)
    }
}
