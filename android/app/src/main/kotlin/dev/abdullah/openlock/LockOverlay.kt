package dev.abdullah.openlock

import android.content.Context
import android.content.Intent
import android.graphics.PixelFormat
import android.os.Build
import android.provider.Settings
import android.view.ViewTreeObserver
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
 * With neither that service nor the permission to draw over apps there is no
 * window ([LockLogic.overlayWindow]).
 * A window that hides app overlays (Settings, a permission dialog, a banking
 * app guarding its own screen) hides the app overlay but not the
 * accessibility one; [LockActivity] is always up beneath either. While the
 * biometric prompt is up the accessibility overlay stays added but steps
 * aside, and an app overlay beneath the prompt shows the lock
 * ([LockLogic.hiddenForPrompt]).
 *
 * Main thread only.
 */
class LockOverlay(private val context: Context) {
    /** The lock window. */
    private var screen: LockScreen? = null

    /** The type of [screen]'s window. */
    private var window: LockLogic.OverlayWindow? = null

    /** The app overlay showing the lock beneath the prompt while [screen] steps aside. */
    private var beneathPrompt: LockScreen? = null

    /** App overlays that were beneath the prompt, up until [screen] shows again. */
    private val leaving = mutableListOf<LockScreen>()

    // The windows follow the accessibility service, whose windows go when it
    // does and which can host the lock from the moment it connects, and the
    // biometric prompt, which must show above them.
    private val onWindowChanged: () -> Unit = { shownFor?.let(::sync) }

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

    /** Puts the lock up for [packageName] in the window now wanted, if there can be one. */
    fun show(packageName: String) {
        if (shownFor == packageName) {
            sync(packageName)
            return
        }
        hide()
        val type = wantedWindow() ?: return
        LockSession.resetAttempts(packageName)
        screen = add(packageName, type, atPinPad = false, hidden = hiddenForPrompt(type))
        window = type
        shownFor = packageName
        sync(packageName)
    }

    fun hide() {
        if (shownFor == null) return
        beneathPrompt?.let(::remove)
        beneathPrompt = null
        leaving.forEach(::remove)
        leaving.clear()
        remove(screen!!)
        screen = null
        window = null
        shownFor = null
    }

    /**
     * Brings the windows to the state now wanted. A window is always added
     * before the one it replaces goes, so the app beneath is never uncovered,
     * and an app overlay is added on top of every window of its layer,
     * beneath any prompt shown after it.
     */
    private fun sync(packageName: String) {
        val type = wantedWindow()
        if (type == null) {
            hide()
            return
        }
        if (type != window) {
            val old = screen!!
            val oldBeneath = beneathPrompt
            if (oldBeneath != null && type == LockLogic.OverlayWindow.APPLICATION) {
                // Already an app overlay beneath the prompt.
                screen = oldBeneath
                beneathPrompt = null
                remove(old)
            } else {
                screen = add(packageName, type, atPinPad = true, hidden = hiddenForPrompt(type))
                if (hiddenForPrompt(type)) {
                    // The app overlay already beneath the prompt stays there.
                    beneathPrompt = old
                } else {
                    remove(old)
                }
            }
            window = type
        }
        val hidden = hiddenForPrompt(type)
        val lock = screen!!
        val isHidden = (lock.view.layoutParams as WindowManager.LayoutParams).alpha == 0f
        val beneath = beneathPrompt
        if (hidden) {
            // Without the permission there is no app overlay to put beneath;
            // the lock activity is full screen while its prompt is open.
            if (beneath == null && Settings.canDrawOverlays(context)) {
                beneathPrompt = add(packageName, LockLogic.OverlayWindow.APPLICATION, atPinPad = true, hidden = false)
            }
            if (!isHidden) setHidden(lock, true)
        } else if (isHidden || beneath != null) {
            beneathPrompt = null
            if (isHidden) setHidden(lock, false)
            if (beneath == null) return
            // The window manager applies the alpha in the relayout that runs
            // before the lock window's next draw; until then the app overlay
            // still covers wherever it is not hidden.
            lock.view.viewTreeObserver.addOnPreDrawListener(
                object : ViewTreeObserver.OnPreDrawListener {
                    override fun onPreDraw(): Boolean {
                        lock.view.viewTreeObserver.removeOnPreDrawListener(this)
                        if (beneath in leaving) {
                            leaving -= beneath
                            remove(beneath)
                        }
                        return true
                    }
                },
            )
            lock.view.invalidate()
            leaving += beneath
        }
    }

    private fun wantedWindow() = LockLogic.overlayWindow(
        accessibilityHost = OpenLockGuardAccessibilityService.connected != null,
        overlayAllowed = Settings.canDrawOverlays(context),
    )

    private fun hiddenForPrompt(type: LockLogic.OverlayWindow) =
        LockLogic.hiddenForPrompt(type, LockSession.biometricPromptUp)

    private fun add(
        packageName: String,
        type: LockLogic.OverlayWindow,
        atPinPad: Boolean,
        hidden: Boolean,
    ): LockScreen {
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
        windowManagerOf(lock).addView(lock.view, layoutParams(type).also { applyHidden(it, hidden) })
        return lock
    }

    /**
     * Shows or hides a lock window that stays added. Its surface stays
     * allocated and drawn, so showing it again is a change of the alpha the
     * window manager composes it with, not a new frame to draw.
     */
    private fun setHidden(lock: LockScreen, hidden: Boolean) {
        val params = lock.view.layoutParams as WindowManager.LayoutParams
        applyHidden(params, hidden)
        windowManagerOf(lock).updateViewLayout(lock.view, params)
    }

    // Untouchable and unfocusable while hidden, so touches and keys reach
    // the prompt beneath it.
    private fun applyHidden(params: WindowManager.LayoutParams, hidden: Boolean) {
        val flags = WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE or
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE
        params.alpha = if (hidden) 0f else 1f
        params.flags = if (hidden) params.flags or flags else params.flags and flags.inv()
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
