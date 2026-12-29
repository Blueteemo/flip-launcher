package com.flipos.launcher.util

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class FrostPixelsTest {
    @Test fun f21CacheIsQuarterScaleAndCropsMatchScreenAspect() {
        assertEquals(FrostPixels.Size(120, 160), FrostPixels.thumbnail(480, 640))
        assertEquals(FrostPixels.Crop(0, 0, 480, 640), FrostPixels.centerCrop(480, 640, 480, 640))
        assertEquals(FrostPixels.Crop(120, 0, 600, 640), FrostPixels.centerCrop(720, 640, 480, 640))
        assertEquals(FrostPixels.Size(128, 256), FrostPixels.thumbnail(1440, 2880))
    }

    @Test fun onlyMatchingPositiveWallpaperIdAndDisplayCanUseCache() {
        val a = FrostPixels.Key(42, 480, 640, 208)
        assertTrue(a.matches(a))
        assertFalse(a.matches(a.copy(wallpaperId = 43)))
        assertFalse(a.matches(a.copy(height = 639)))
        assertFalse(a.matches(a.copy(densityDpi = 160)))
        assertFalse(a.copy(wallpaperId = -1).matches(a.copy(wallpaperId = -1)))
    }

    @Test fun filterPreservesUniformColorAndSmoothsEdge() {
        val constant = IntArray(11 * 9) { 0xff7e263a.toInt() }
        assertArrayEquals(constant, FrostPixels.blur(constant, 11, 9, 3.0))
        val w = 40; val h = 20
        val input = IntArray(w * h) { if (it % w < w / 2) 0xff000000.toInt() else -1 }
        val blurred = FrostPixels.blur(input, w, h, 4.0)
        val row = blurred.sliceArray(10 * w until 11 * w).map { it and 255 }
        assertEquals(0, row.first())
        assertEquals(255, row.last())
        assertTrue(row[19] in 1..254)
        assertTrue(row[20] in 1..254)
        assertTrue(row.zipWithNext().all { (a, b) -> a <= b })
        assertTrue(blurred.all { it ushr 24 == 255 })
    }

    @Test fun tinyAndZeroSigmaCasesAreSafe() {
        val tiny = intArrayOf(0xff123456.toInt())
        assertArrayEquals(tiny, FrostPixels.blur(tiny, 1, 1, 32.0))
        assertArrayEquals(tiny, FrostPixels.blur(tiny, 1, 1, 0.0))
    }

    @Test fun f21SigmaMatchesApproved18Dp() {
        val key = FrostPixels.Key(42, 480, 640, 208)
        assertEquals(5.85, FrostPixels.cacheSigma(key, FrostPixels.thumbnail(key.width, key.height)), 0.00001)
    }

    @Test fun gaussianImpulseIsSymmetricAndMatchesDirectKernel() {
        val side = 31
        val center = side / 2
        val sigma = 2.0
        val radius = 6
        val pixels = IntArray(side * side) { 0xff000000.toInt() }
        pixels[center * side + center] = -1
        val result = FrostPixels.blur(pixels, side, side, sigma)
        val weights = (-radius..radius).map { kotlin.math.exp(-0.5 * it * it / (sigma * sigma)) }
        val sum = weights.sum()
        for (dy in -radius..radius) for (dx in -radius..radius) {
            val expected = kotlin.math.round(255.0 * weights[dy + radius] * weights[dx + radius] / (sum * sum)).toInt()
            val actual = result[(center + dy) * side + center + dx] and 255
            assertEquals(expected, actual)
            assertEquals(actual, result[(center - dy) * side + center - dx] and 255)
        }
        assertTrue(result.all { it ushr 24 == 255 })
        assertEquals(0, result.first() and 255)
    }
}
