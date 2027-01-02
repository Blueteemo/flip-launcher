package com.flipos.launcher.data

import com.flipos.launcher.data.LauncherPrefs.IconShape
import org.junit.Assert.assertEquals
import org.junit.Test

class IconShapeGeometryTest {
    @Test fun wrappedIconsRetainExactMaskForFocus() {
        for (shape in listOf(IconShape.SQUARE, IconShape.CIRCLE, IconShape.ROUNDED_SQUARE, IconShape.SQUIRCLE)) {
            assertEquals(shape, IconShapeGeometry.renderedMask(shape, true, true, false))
            assertEquals(shape, IconShapeGeometry.renderedMask(shape, true, false, true))
            assertEquals(shape, IconShapeGeometry.focusShape(shape))
        }
    }

    @Test fun unmaskedIconsUseNeutralFocusWithoutChangingArtwork() {
        for (shape in IconShape.values()) {
            assertEquals(IconShape.NONE, IconShapeGeometry.renderedMask(shape, false, true, true))
            assertEquals(IconShape.NONE, IconShapeGeometry.renderedMask(shape, true, false, false))
        }
        assertEquals(IconShape.NONE, IconShapeGeometry.renderedMask(IconShape.NONE, true, true, true))
        assertEquals(IconShape.ROUNDED_SQUARE, IconShapeGeometry.focusShape(IconShape.NONE))
    }
}
