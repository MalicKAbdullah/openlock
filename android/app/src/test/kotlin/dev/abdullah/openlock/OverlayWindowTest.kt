package dev.abdullah.openlock

import dev.abdullah.openlock.LockLogic.OverlayWindow
import org.junit.Assert.assertEquals
import org.junit.Test

class OverlayWindowTest {

    @Test
    fun accessibilityOverlayWhileTheGuardHostsItAndNoPromptIsUp() {
        assertEquals(
            OverlayWindow.ACCESSIBILITY,
            LockLogic.overlayWindow(accessibilityHost = true, biometricPromptUp = false),
        )
    }

    @Test
    fun appOverlayBeneathTheBiometricPrompt() {
        assertEquals(
            OverlayWindow.APPLICATION,
            LockLogic.overlayWindow(accessibilityHost = true, biometricPromptUp = true),
        )
    }

    @Test
    fun appOverlayWithoutTheGuard() {
        assertEquals(
            OverlayWindow.APPLICATION,
            LockLogic.overlayWindow(accessibilityHost = false, biometricPromptUp = false),
        )
        assertEquals(
            OverlayWindow.APPLICATION,
            LockLogic.overlayWindow(accessibilityHost = false, biometricPromptUp = true),
        )
    }
}
