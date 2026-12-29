package com.flipos.launcher.util

import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/** Pure, bounded pixel geometry and three-pass box approximation to a Gaussian. */
internal object FrostPixels {
    data class Size(val width: Int, val height: Int)
    data class Crop(val left: Int, val top: Int, val right: Int, val bottom: Int)
    data class Key(val wallpaperId: Int, val width: Int, val height: Int, val densityDpi: Int) {
        fun matches(other: Key) = wallpaperId > 0 && this == other
    }

    fun fit(width: Int, height: Int, maxSide: Int): Size {
        require(width > 0 && height > 0 && maxSide > 0)
        val scale = min(1.0, maxSide.toDouble() / max(width, height))
        return Size((width * scale).roundToInt().coerceAtLeast(1),
            (height * scale).roundToInt().coerceAtLeast(1))
    }

    /** Full-display crop, no upscaling of the cached image beyond 256px longest side. */
    fun thumbnail(width: Int, height: Int): Size =
        fit(width, height, (max(width, height) / 4).coerceIn(1, 256))

    fun centerCrop(width: Int, height: Int, outWidth: Int, outHeight: Int): Crop {
        require(width > 0 && height > 0 && outWidth > 0 && outHeight > 0)
        val aspect = outWidth.toDouble() / outHeight
        val cropWidth = min(width, (height * aspect).roundToInt()).coerceAtLeast(1)
        val cropHeight = min(height, (width / aspect).roundToInt()).coerceAtLeast(1)
        val left = (width - cropWidth) / 2
        val top = (height - cropHeight) / 2
        return Crop(left, top, left + cropWidth, top + cropHeight)
    }

    fun blur(pixels: IntArray, width: Int, height: Int, radius: Int): IntArray {
        require(width > 0 && height > 0 && pixels.size == width * height)
        if (radius <= 0) return pixels.copyOf()
        val r = radius.coerceAtMost(32)
        var source = pixels.copyOf()
        var target = IntArray(pixels.size)
        repeat(3) {
            pass(source, target, width, height, r, true)
            val first = source
            source = target
            target = first
            pass(source, target, width, height, r, false)
            val second = source
            source = target
            target = second
        }
        return source
    }

    private fun pass(src: IntArray, dst: IntArray, w: Int, h: Int, r: Int, horizontal: Boolean) {
        val lines = if (horizontal) h else w
        val length = if (horizontal) w else h
        val count = 2 * r + 1
        for (line in 0 until lines) {
            fun index(pos: Int): Int = if (horizontal) line * w + pos else pos * w + line
            var a = 0; var red = 0; var green = 0; var blue = 0
            fun accumulate(pos: Int, sign: Int) {
                val c = src[index(pos.coerceIn(0, length - 1))]
                a += sign * (c ushr 24)
                red += sign * ((c ushr 16) and 255)
                green += sign * ((c ushr 8) and 255)
                blue += sign * (c and 255)
            }
            for (k in -r..r) accumulate(k, 1)
            for (pos in 0 until length) {
                dst[index(pos)] = ((a / count) shl 24) or ((red / count) shl 16) or
                    ((green / count) shl 8) or (blue / count)
                if (pos + 1 < length) {
                    accumulate(pos - r, -1)
                    accumulate(pos + r + 1, 1)
                }
            }
        }
    }
}
