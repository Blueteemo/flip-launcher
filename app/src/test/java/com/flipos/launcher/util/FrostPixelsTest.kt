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
        assertArrayEquals(constant, FrostPixels.blur(constant, 11, 9, 3))
        val w = 40; val h = 20
        val input = IntArray(w * h) { if (it % w < w / 2) 0xff000000.toInt() else -1 }
        val blurred = FrostPixels.blur(input, w, h, 4)
        val row = blurred.sliceArray(10 * w until 11 * w).map { it and 255 }
        assertEquals(0, row.first())
        assertEquals(255, row.last())
        assertTrue(row[19] in 1..254)
        assertTrue(row[20] in 1..254)
        assertTrue(row.zipWithNext().all { (a, b) -> a <= b })
        assertTrue(blurred.all { it ushr 24 == 255 })
    }

    @Test fun tinyAndZeroRadiusCasesAreSafe() {
        val tiny = intArrayOf(0xff123456.toInt())
        assertArrayEquals(tiny, FrostPixels.blur(tiny, 1, 1, 32))
        assertArrayEquals(tiny, FrostPixels.blur(tiny, 1, 1, 0))
    }
}
