package com.flipos.launcher.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test

class LegacyTileClassifierTest {
    private val size = 100
    private val blue = 0xff172039.toInt()
    private fun sample(p: (Int, Int) -> Int) = IntArray(size * size) { i -> p(i % size, i / size) }

    @Test fun squareWithTransparentPaddingUsesExistingPlate() {
        val img = sample { x, y -> if (x in 10..89 && y in 10..89) blue else 0 }
        val plate = LegacyTileClassifier.classify(img, size, size)!!
        assertEquals(LegacyTileClassifier.Bounds(10, 10, 90, 90), plate.bounds)
        assertEquals(blue, plate.uniformEdgeColor)
    }

    @Test fun roundedSquareWithItsOwnBackgroundStillUsesPlate() {
        val img = sample { x, y ->
            val dx = maxOf(kotlin.math.abs(x - 49.5) - 25.0, 0.0)
            val dy = maxOf(kotlin.math.abs(y - 49.5) - 25.0, 0.0)
            if (dx * dx + dy * dy <= 15.0 * 15.0) blue else 0
        }
        assertNotNull(LegacyTileClassifier.classify(img, size, size))
    }

    @Test fun transparentDiscAndPixelSilhouetteKeepUpstreamScale() {
        val disc = sample { x, y -> if ((x-50)*(x-50)+(y-50)*(y-50) < 40*40) blue else 0 }
        assertNull(LegacyTileClassifier.classify(disc, size, size))
        val glyph = sample { x, y -> if ((x in 10..89 && y in 43..56) ||
            (x in 43..56 && y in 10..89)) blue else 0 }
        assertNull(LegacyTileClassifier.classify(glyph, size, size))
    }

    @Test fun wideAndEmptyArtworkAreNotMistakenForPlate() {
        assertNull(LegacyTileClassifier.classify(sample { x, y -> if (x in 5..94 && y in 30..69) blue else 0 }, size, size))
        assertNull(LegacyTileClassifier.classify(IntArray(size * size), size, size))
    }

    @Test fun differentEdgeColorsAreNotFlattened() {
        val img = sample { x, y -> if (y < 50) blue else 0xffe9ab00.toInt() }
        val plate = LegacyTileClassifier.classify(img, size, size)!!
        assertNull(plate.uniformEdgeColor)
    }
}
