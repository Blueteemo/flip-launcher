package com.flipos.launcher.util

import kotlin.math.ceil
import kotlin.math.exp
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/** Pure, bounded pixel geometry and separable Gaussian filtering. */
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

    /** Convert a display-space 18dp sigma to the bounded cache's pixel scale. */
    fun cacheSigma(key: Key, size: Size): Double =
        18.0 * key.densityDpi / 160.0 * size.height / key.height

    /** Normalized Gaussian kernel, truncated at three sigma, with clamped edges.
     * Keep intermediate samples in floating point and round only at the end.
     * Work is bounded and performed once per wallpaper, not during drawing.
     */
    fun blur(pixels: IntArray, width: Int, height: Int, sigma: Double): IntArray {
        require(width > 0 && height > 0 && pixels.size == width * height)
        require(sigma.isFinite())
        if (sigma <= 0.0) return pixels.copyOf()
        val s = sigma.coerceAtMost(32.0)
        val radius = ceil(3.0 * s).toInt().coerceAtLeast(1)
        val weights = DoubleArray(2 * radius + 1) { i ->
            val distance = (i - radius) / s
            exp(-0.5 * distance * distance)
        }
        val total = weights.sum()
        for (i in weights.indices) weights[i] /= total

        val horizontal = FloatArray(pixels.size * 4)
        for (y in 0 until height) for (x in 0 until width) {
            var alpha = 0.0; var red = 0.0; var green = 0.0; var blue = 0.0
            for (i in weights.indices) {
                val c = pixels[y * width + (x + i - radius).coerceIn(0, width - 1)]
                val weight = weights[i]
                alpha += (c ushr 24) * weight
                red += ((c ushr 16) and 255) * weight
                green += ((c ushr 8) and 255) * weight
                blue += (c and 255) * weight
            }
            val p = (y * width + x) * 4
            horizontal[p] = alpha.toFloat()
            horizontal[p + 1] = red.toFloat()
            horizontal[p + 2] = green.toFloat()
            horizontal[p + 3] = blue.toFloat()
        }
        val output = IntArray(pixels.size)
        fun channel(value: Double) = value.roundToInt().coerceIn(0, 255)
        for (y in 0 until height) for (x in 0 until width) {
            var alpha = 0.0; var red = 0.0; var green = 0.0; var blue = 0.0
            for (i in weights.indices) {
                val p = (((y + i - radius).coerceIn(0, height - 1) * width) + x) * 4
                val weight = weights[i]
                alpha += horizontal[p] * weight
                red += horizontal[p + 1] * weight
                green += horizontal[p + 2] * weight
                blue += horizontal[p + 3] * weight
            }
            output[y * width + x] = (channel(alpha) shl 24) or (channel(red) shl 16) or
                (channel(green) shl 8) or channel(blue)
        }
        return output
    }
}
