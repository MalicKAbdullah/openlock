package dev.abdullah.openlock

import dev.abdullah.openlock.LockLogic.OverlayWindow
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class OverlayWindowTest {

    @Test
    fun accessibilityOverlayWhileTheGuardHostsIt() {
        assertEquals(OverlayWindow.ACCESSIBILITY, LockLogic.overlayWindow(accessibilityHost = true))
    }

    @Test
    fun appOverlayWithoutTheGuard() {
        assertEquals(OverlayWindow.APPLICATION, LockLogic.overlayWindow(accessibilityHost = false))
    }

    @Test
    fun accessibilityOverlayStepsAsideOnlyWhileThePromptIsUp() {
        assertTrue(LockLogic.hiddenForPrompt(OverlayWindow.ACCESSIBILITY, biometricPromptUp = true))
        assertFalse(LockLogic.hiddenForPrompt(OverlayWindow.ACCESSIBILITY, biometricPromptUp = false))
    }

    @Test
    fun appOverlayIsAlreadyBeneathThePrompt() {
        assertFalse(LockLogic.hiddenForPrompt(OverlayWindow.APPLICATION, biometricPromptUp = true))
        assertFalse(LockLogic.hiddenForPrompt(OverlayWindow.APPLICATION, biometricPromptUp = false))
    }
}
