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
 * accessibility one; [LockActivity] is always up beneath either.
 *
 * Main thread only.
 */
class LockOverlay(private val context: Context) {
    private var screen: LockScreen? = null

    /** The window manager [screen] was added through. */
    private var windowManager: WindowManager? = null

    // The window moves with the accessibility service: its windows go when
    // it does, and it can host the lock from the moment it connects.
    private val onHostChanged: () -> Unit = {
        shownFor?.let {
            remove()
            add(it)
        }
    }

    init {
        OpenLockGuardAccessibilityService.hostListeners += onHostChanged
    }

    /** Takes the lock down for good, with the service that owns it. */
    fun destroy() {
        OpenLockGuardAccessibilityService.hostListeners -= onHostChanged
        hide()
    }

    /** The app the lock is up for, or null when it is down. */
    var shownFor: String? = null
        private set

    fun show(packageName: String) {
        if (shownFor == packageName) return
        hide()
        LockSession.resetAttempts(packageName)
        add(packageName)
        shownFor = packageName
    }

    fun hide() {
        if (shownFor == null) return
        remove()
        shownFor = null
    }

    private fun add(packageName: String) {
        // An accessibility overlay can only be added through its service.
        val accessibility = OpenLockGuardAccessibilityService.connected
        val host = accessibility ?: context
        val lock = LockScreen(
            host,
            packageName,
            LockSession.attempts(packageName),
            onLeave = ::goHome,
            onBiometric = { LockSession.lockActivity?.promptBiometric() },
        )
        val manager = host.getSystemService(Context.WINDOW_SERVICE) as WindowManager
        manager.addView(lock.view, layoutParams(accessibilityOverlay = accessibility != null))
        screen = lock
        windowManager = manager
    }

    private fun remove() {
        screen!!.dispose()
        windowManager!!.removeViewImmediate(screen!!.view)
        screen = null
        windowManager = null
    }

    private fun layoutParams(accessibilityOverlay: Boolean): WindowManager.LayoutParams {
        val type = if (accessibilityOverlay) {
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
