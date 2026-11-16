package dev.grokback.app.ui

import android.view.Display
import org.junit.Assert.assertEquals
import org.junit.Test

class FormFactorTest {
    @Test
    fun innerPhoneIsInner() {
        assertEquals(
            Shell.Inner,
            classifyShell(Display.DEFAULT_DISPLAY, 360, 800, foldingHalfOpen = false, separating = false),
        )
    }

    @Test
    fun flipInnerTallIsInner() {
        assertEquals(
            Shell.Inner,
            classifyShell(Display.DEFAULT_DISPLAY, 360, 880, foldingHalfOpen = false, separating = false),
        )
    }

    @Test
    fun coverDisplayIsCover() {
        assertEquals(
            Shell.Cover,
            classifyShell(displayId = 1, widthDp = 400, heightDp = 400, foldingHalfOpen = false, separating = false),
        )
    }

    @Test
    fun squareShortDefaultDisplayIsCover() {
        assertEquals(
            Shell.Cover,
            classifyShell(Display.DEFAULT_DISPLAY, 390, 400, foldingHalfOpen = false, separating = false),
        )
    }

    @Test
    fun flip8CoverSizeIsCover() {
        assertEquals(
            Shell.Cover,
            classifyShell(Display.DEFAULT_DISPLAY, 412, 500, foldingHalfOpen = false, separating = false),
        )
        assertEquals(
            Shell.Cover,
            classifyShell(Display.DEFAULT_DISPLAY, 430, 450, foldingHalfOpen = false, separating = false),
        )
    }

    @Test
    fun halfOpenSeparatingIsFlex() {
        assertEquals(
            Shell.Flex,
            classifyShell(Display.DEFAULT_DISPLAY, 360, 800, foldingHalfOpen = true, separating = true),
        )
    }

    @Test
    fun flexBeatsCoverDisplay() {
        assertEquals(
            Shell.Flex,
            classifyShell(displayId = 1, widthDp = 400, heightDp = 400, foldingHalfOpen = true, separating = true),
        )
    }
}
