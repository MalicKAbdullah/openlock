package dev.abdullah.openlock

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.graphics.drawable.ColorDrawable
import android.os.Build
import android.os.Bundle
import android.os.PowerManager
import android.view.WindowManager
import androidx.biometric.BiometricManager
import androidx.core.content.ContextCompat
import androidx.core.view.WindowCompat
import androidx.fragment.app.FragmentActivity

/**
 * The lock as a full-screen activity, up beneath [LockOverlay] for as long
 * as a locked app is on screen. It does what the overlay cannot:
 *
 * - It stays visible when a window that hides app overlays (Settings, a
 *   permission dialog, a banking app guarding its own screen) hides the
 *   overlay. Being a task, it then covers a locked app that is full screen
 *   beneath it, but not one the system shows beside it in split screen or
 *   above it in a freeform window.
 * - It is a foreground activity, which Android requires for the biometric
 *   prompt and for the camera behind the intruder photo.
 */
class LockActivity : FragmentActivity() {

    /** The app this lock is for. */
    lateinit var lockedPackage: String
        private set
    private var screen: LockScreen? = null

    /**
     * The top resumed activity: the one the user acts in. Several activities
     * can be resumed at once (split screen, pop-up windows), and SystemUI
     * shows the biometric prompt for the top one alone.
     */
    private var onTop = false

    /**
     * The system shows this activity: its entrance is over, its window drawn.
     * That comes after it is resumed and on top, by as long as the phone takes
     * to draw it. Until then the task list still puts the apps on screen
     * before it, and SystemUI closes a prompt whose app is not first there.
     */
    private var inView = false

    /**
     * The prompt is wanted: from when the PIN pad asks for it until it
     * unlocks, the user chooses the PIN pad ("Use PIN"), or biometrics cannot
     * be used. It opens each time the lock comes on top meanwhile.
     */
    private var biometricWanted = false

    /**
     * The system ended the prompt for another app's request
     * ([LockLogic.PromptEnd.TAKEN]). It is still wanted, and opens again once
     * the locked app is out of sight ([lockedAppLeftView]) or the lock next
     * comes on top. Until then the lock keeps occluding the app, which is what
     * takes it out of sight.
     */
    private var promptTaken = false

    /** The prompt last opened, until it reports a result or another replaces it. */
    private var prompt: LockPrompt? = null

    /** This lock's prompt shows above the lock overlay ([syncPromptShown]). */
    private var promptShown = false

    /** This lock occludes the windows beneath it ([hideWindowsBeneath]). */
    private var occluding = false

    private val onUnlocked: (String) -> Unit = { if (it == lockedPackage) finish() }

    /**
     * SystemUI turns the screen on to show a biometric prompt, and the lock
     * never turns the screen on: the prompt opens only while the screen is
     * on. SystemUI closes it as the screen goes off; it opens again as the
     * screen comes back on, the lock on top.
     */
    private val screenReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            if (intent.action == Intent.ACTION_SCREEN_OFF) {
                prompt?.cancel()
                prompt = null
                syncPromptShown()
            } else {
                openPromptIfDue()
            }
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.addFlags(WindowManager.LayoutParams.FLAG_SECURE)
        ContextCompat.registerReceiver(
            this,
            screenReceiver,
            IntentFilter().apply {
                addAction(Intent.ACTION_SCREEN_ON)
                addAction(Intent.ACTION_SCREEN_OFF)
            },
            ContextCompat.RECEIVER_NOT_EXPORTED,
        )
        // Shown over the keyguard so a locked app is never visible above it,
        // but never turning the screen on: the lock waits for the user.
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O_MR1) {
            setShowWhenLocked(true)
        } else {
            @Suppress("DEPRECATION")
            window.addFlags(WindowManager.LayoutParams.FLAG_SHOW_WHEN_LOCKED)
        }
        // Only the monitor and the overlay start this lock, naming the app.
        // When the system brings the activity back by itself after the
        // process was replaced, the intent names none and there is nothing
        // here to lock.
        val target = intent.getStringExtra(EXTRA_PACKAGE)
        if (target == null) {
            finish()
            return
        }
        lockedPackage = target
        // Recreated in place, it stays in view and makes no new entrance.
        inView = savedInstanceState != null && savedInstanceState.getBoolean(STATE_IN_VIEW)
        LockSession.lockActivityCreated(this)
        LockSession.unlockListeners += onUnlocked

        // LockTheme's window background follows the device night mode; a
        // forced Light/Dark appearance can differ, so the window takes the
        // resolved palette before any content is set and the first frame
        // never shows the other mode's background.
        applyWindowColors(LockPalette.resolve(this))
        screen = LockScreen(
            this,
            target,
            LockSession.attempts(target),
            onLeave = ::goHome,
            onBiometric = ::promptBiometric,
            promptOnOpen = true,
        ).also { setContentView(it.view) }
        if (intent.getBooleanExtra(EXTRA_PROMPT, false)) promptBiometric()
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        // The overlay asking for the prompt (its fingerprint button, or its
        // PIN pad revealed from the decoy), for this lock's app.
        if (intent.getStringExtra(EXTRA_PACKAGE) == lockedPackage &&
            intent.getBooleanExtra(EXTRA_PROMPT, false)
        ) {
            promptBiometric()
        }
    }

    override fun onResume() {
        super.onResume()
        // Before Q only one activity is resumed at a time: the top one.
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) onTopChanged(true)
    }

    override fun onTopResumedActivityChanged(isTopResumedActivity: Boolean) {
        super.onTopResumedActivityChanged(isTopResumedActivity)
        onTopChanged(isTopResumedActivity)
    }

    override fun onEnterAnimationComplete() {
        super.onEnterAnimationComplete()
        inView = true
        if (prompt == null) openPromptIfDue()
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        outState.putBoolean(STATE_IN_VIEW, inView)
    }

    override fun onPause() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) onTopChanged(false)
        // Paused by the screen going off, the lock leaves at once, as it does
        // whenever it is out of sight. It is shown over the keyguard, and
        // SystemUI turns the screen back on when such an activity goes after
        // the screen has gone dark; the monitor puts the lock back up when
        // the locked app is on screen again.
        if (!getSystemService(PowerManager::class.java).isInteractive) finish()
        super.onPause()
    }

    override fun onStop() {
        // Out of sight it covers nothing, and the monitor starts a new one
        // when the locked app is back on screen. Its prompt ends with it, so
        // the system holds no prompt for a lock that is gone.
        if (!isChangingConfigurations) {
            prompt?.cancel()
            prompt = null
            finish()
        }
        super.onStop()
    }

    override fun onDestroy() {
        prompt?.cancel()
        prompt = null
        // A newer lock may already be up with its own prompt, which stays.
        if (promptShown) LockSession.setBiometricPromptUp(false)
        LockSession.lockActivityDestroyed(this)
        unregisterReceiver(screenReceiver)
        LockSession.unlockListeners -= onUnlocked
        screen?.dispose()
        super.onDestroy()
    }

    /**
     * The prompt is open while the lock is the activity the user acts in and
     * the prompt is wanted: it opens anew each time the lock comes on top,
     * and the lock closes it on leaving the top. SystemUI closes it too
     * whenever another activity is on top as it opens or while it is up (the
     * locked app starting its next screen, a pop-up window), reporting that
     * as the user cancelling, or not at all, and in either order with the
     * lock losing the top. So a dismissed prompt stays wanted, and coming on
     * top is what opens it.
     *
     * Off the top, the lock overlay returns above everything at once
     * ([syncPromptShown]); back on top, it steps aside for the prompt again.
     */
    private fun onTopChanged(top: Boolean) {
        onTop = top
        if (top) {
            openPromptIfDue()
        } else {
            prompt?.cancel()
            prompt = null
        }
        syncPromptShown()
    }

    /**
     * Asks for the biometric prompt for this lock's PIN pad: it opens now if
     * the lock is on top and in view, else as soon as it is.
     */
    fun promptBiometric() {
        biometricWanted = true
        openPromptIfDue()
    }

    /**
     * The locked app is out of sight, where Android refuses an app's
     * fingerprint requests: a prompt it took opens again now. Opened any
     * sooner, the two would take it from each other for as long as the app
     * keeps asking.
     */
    fun lockedAppLeftView() {
        if (promptTaken) openPromptIfDue()
    }

    /** Opens the prompt anew if it is due ([LockLogic.promptDue]). */
    private fun openPromptIfDue() {
        val due = LockLogic.promptDue(
            wanted = biometricWanted,
            onTop = onTop,
            inView = inView,
            screenOn = getSystemService(PowerManager::class.java).isInteractive,
        )
        if (due) openPrompt()
    }

    private fun openPrompt() {
        prompt?.cancel()
        promptTaken = false
        val label = packageManager.getApplicationLabel(
            packageManager.getApplicationInfo(lockedPackage, 0),
        )
        val opened = LockPrompt(
            this,
            "Unlock $label",
            onSucceeded = {
                biometricWanted = false
                prompt = null
                syncPromptShown()
                LockSession.markUnlocked(lockedPackage)
            },
            onEnded = { end ->
                prompt = null
                when (end) {
                    // The PIN pad stays until the user asks for the prompt again.
                    LockLogic.PromptEnd.DECLINED -> biometricWanted = false
                    // Still wanted: it opens again when the lock next comes on
                    // top. A lock still on top shows its PIN pad meanwhile.
                    LockLogic.PromptEnd.DISMISSED -> Unit
                    LockLogic.PromptEnd.TAKEN -> promptTaken = true
                }
                syncPromptShown()
            },
        )
        prompt = opened
        // The overlay steps beneath the prompt before the prompt's window is
        // added, so the prompt is the newer window of any layer they share.
        syncPromptShown()
        opened.open()
    }

    /**
     * The prompt shows above the lock overlay while it is open and the lock
     * is on top; otherwise the overlay covers everything again. The lock
     * activity occludes the windows beneath it while the prompt is open, and
     * while it waits to open: for the lock to be on top and in view, or for
     * the app that took it to be out of sight.
     */
    private fun syncPromptShown() {
        val shown = prompt != null && onTop
        val occlude = prompt != null || promptTaken || (biometricWanted && !(onTop && inView))
        // The lock activity occludes before the overlay steps aside, and the
        // overlay is back before it stops occluding, so the app beneath never
        // shows between the two.
        if (occlude) hideWindowsBeneath(true)
        if (shown != promptShown) {
            promptShown = shown
            LockSession.setBiometricPromptUp(shown)
        }
        if (!occlude) hideWindowsBeneath(false)
    }

    /**
     * While its prompt is open or waits to open, the lock activity occludes
     * the windows beneath it.
     *
     * The overlay then covering the locked app is an app overlay, which any
     * visible window that hides overlays hides (Settings beneath the lock,
     * for one). Occluded, such a window is no longer visible, so the app
     * overlay keeps covering the locked app even when the app is brought
     * above the lock activity in a pop-up window, before the lock hears it
     * has lost the top. Otherwise the lock activity is translucent to the
     * system ([R.style.LockTheme]), so it occludes nothing once the user
     * closes the prompt.
     */
    private fun hideWindowsBeneath(hide: Boolean) {
        if (hide == occluding) return
        occluding = hide
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) setTranslucent(!hide)
    }

    /** Colours the status and navigation bars like the lock background. */
    private fun applyWindowColors(p: LockPalette) {
        window.setBackgroundDrawable(ColorDrawable(p.background))
        WindowCompat.setDecorFitsSystemWindows(window, false)
        @Suppress("DEPRECATION")
        window.statusBarColor = p.background
        @Suppress("DEPRECATION")
        window.navigationBarColor = p.background
        WindowCompat.getInsetsController(window, window.decorView).apply {
            isAppearanceLightStatusBars = !p.isDark
            isAppearanceLightNavigationBars = !p.isDark
        }
    }

    private fun goHome() {
        startActivity(
            Intent(Intent.ACTION_MAIN).apply {
                addCategory(Intent.CATEGORY_HOME)
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            },
        )
        finish()
    }

    companion object {
        private const val EXTRA_PACKAGE = "package"
        private const val EXTRA_PROMPT = "prompt"
        private const val STATE_IN_VIEW = "in_view"

        const val AUTHENTICATORS = BiometricManager.Authenticators.BIOMETRIC_STRONG or
            BiometricManager.Authenticators.BIOMETRIC_WEAK

        /**
         * Starts the lock for [lockedPackage], or brings it on top. With
         * [prompt] it also asks for the biometric prompt, which opens once
         * the lock is on top.
         */
        fun start(context: Context, lockedPackage: String, prompt: Boolean = false) {
            context.startActivity(
                Intent(context, LockActivity::class.java).apply {
                    addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_NO_ANIMATION)
                    putExtra(EXTRA_PACKAGE, lockedPackage)
                    putExtra(EXTRA_PROMPT, prompt)
                },
            )
        }
    }
}
