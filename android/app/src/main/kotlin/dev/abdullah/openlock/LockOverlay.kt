package dev.abdullah.openlock

import android.content.Context
import android.content.Intent
import android.graphics.PixelFormat
import android.os.Build
import android.view.WindowManager

/**
 * The lock, as a window above every app.
 *
 * An activity cannot hold the lock on its own: it is a task like the app it
 * guards, so the system can place it in one split-screen pane beside that
 * app, or under a freeform or pop-up window showing it. An overlay window
 * belongs to no task. It fills the display whatever windowing mode the apps
 * are in, and only [OpenLockMonitorService] puts it up or takes it down.
 *
 * The window is an accessibility overlay while the optional
 * [OpenLockGuardAccessibilityService] is on, and an app overlay otherwise.
 * A window that hides app overlays (Settings, a permission dialog, a banking
 * app guarding its own screen) hides the app overlay but not the
 * accessibility one; [LockActivity] is always up beneath either. While the
 * biometric prompt is up the window is an app overlay, so that the prompt
 * shows above it ([LockLogic.overlayWindow]).
 *
 * Main thread only.
 */
class LockOverlay(private val context: Context) {
    private var screen: LockScreen? = null

    /** The type of the window [screen] is in. */
    private var window: LockLogic.OverlayWindow? = null

    // The window follows the accessibility service, whose windows go when it
    // does and which can host the lock from the moment it connects, and the
    // biometric prompt, which must show above it.
    private val onWindowChanged: () -> Unit = {
        shownFor?.let { if (wantedWindow() != window) replace(it) }
    }

    init {
        OpenLockGuardAccessibilityService.hostListeners += onWindowChanged
        LockSession.biometricPromptListeners += onWindowChanged
    }

    /** Takes the lock down for good, with the service that owns it. */
    fun destroy() {
        OpenLockGuardAccessibilityService.hostListeners -= onWindowChanged
        LockSession.biometricPromptListeners -= onWindowChanged
        hide()
    }

    /** The app the lock is up for, or null when it is down. */
    var shownFor: String? = null
        private set

    fun show(packageName: String) {
        if (shownFor == packageName) return
        hide()
        LockSession.resetAttempts(packageName)
        screen = add(packageName, atPinPad = false)
        shownFor = packageName
    }

    fun hide() {
        if (shownFor == null) return
        remove(screen!!)
        screen = null
        shownFor = null
    }

    /**
     * Moves the lock to a window of the type now wanted. The new window is
     * added before the old one goes, so the app beneath is never uncovered,
     * and it is added on top of every window of its layer, beneath any
     * prompt shown after it.
     */
    private fun replace(packageName: String) {
        val old = screen!!
        screen = add(packageName, atPinPad = true)
        remove(old)
    }

    private fun wantedWindow() = LockLogic.overlayWindow(
        accessibilityHost = OpenLockGuardAccessibilityService.connected != null,
        biometricPromptUp = LockSession.biometricPromptUp,
    )

    private fun add(packageName: String, atPinPad: Boolean): LockScreen {
        val type = wantedWindow()
        // An accessibility overlay can only be added through its service.
        val host = if (type == LockLogic.OverlayWindow.ACCESSIBILITY) {
            OpenLockGuardAccessibilityService.connected!!
        } else {
            context
        }
        val lock = LockScreen(
            host,
            packageName,
            LockSession.attempts(packageName),
            onLeave = ::goHome,
            // Only an activity can show the prompt; the lock activity opens it
            // once it is on top, wherever the user tapped from. The lock
            // activity's own PIN pad asks for it as the lock opens: a second
            // start of the activity then would take it off the top for a
            // moment, which ends the prompt.
            onBiometric = { LockActivity.start(context, packageName, prompt = true) },
            promptOnOpen = false,
            atPinPad = atPinPad,
        )
        windowManagerOf(lock).addView(lock.view, layoutParams(type))
        window = type
        return lock
    }

    private fun remove(lock: LockScreen) {
        lock.dispose()
        windowManagerOf(lock).removeViewImmediate(lock.view)
    }

    private fun windowManagerOf(lock: LockScreen) =
        lock.view.context.getSystemService(Context.WINDOW_SERVICE) as WindowManager

    private fun layoutParams(window: LockLogic.OverlayWindow): WindowManager.LayoutParams {
        val type = if (window == LockLogic.OverlayWindow.ACCESSIBILITY) {
            WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY
        } else if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY
        } else {
            @Suppress("DEPRECATION")
            WindowManager.LayoutParams.TYPE_PHONE
        }
        // Secure, so screenshots and screen recordings never show the PIN pad.
        // Shown over the keyguard like the app beneath it, so an app that
        // opens above the keyguard is still covered.
        @Suppress("DEPRECATION")
        val flags = WindowManager.LayoutParams.FLAG_SECURE or
            WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or
            WindowManager.LayoutParams.FLAG_LAYOUT_INSET_DECOR or
            WindowManager.LayoutParams.FLAG_SHOW_WHEN_LOCKED
        return WindowManager.LayoutParams(
            WindowManager.LayoutParams.MATCH_PARENT,
            WindowManager.LayoutParams.MATCH_PARENT,
            type,
            flags,
            // The decoy cover dims the app instead of hiding it.
            PixelFormat.TRANSLUCENT,
        ).apply {
            // The window spans the whole display, under the system bars and
            // around any cutout; the lock pads its own content by the insets.
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                fitInsetsTypes = 0
                layoutInDisplayCutoutMode =
                    WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_ALWAYS
            } else if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                layoutInDisplayCutoutMode =
                    WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES
            }
        }
    }

    /**
     * Sends the user home. The lock stays up until the monitor sees the
     * locked app leave the screen.
     */
    private fun goHome() {
        context.startActivity(
            Intent(Intent.ACTION_MAIN).apply {
                addCategory(Intent.CATEGORY_HOME)
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            },
        )
    }
}
