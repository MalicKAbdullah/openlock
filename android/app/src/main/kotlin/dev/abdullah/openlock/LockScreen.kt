package dev.abdullah.openlock

import android.content.Context
import android.content.pm.PackageManager
import android.content.res.ColorStateList
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Path
import android.graphics.RectF
import android.graphics.Typeface
import android.graphics.drawable.AdaptiveIconDrawable
import android.graphics.drawable.Drawable
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.RippleDrawable
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.text.TextUtils
import android.util.TypedValue
import android.view.Gravity
import android.view.KeyEvent
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import android.window.OnBackInvokedCallback
import android.window.OnBackInvokedDispatcher
import androidx.biometric.BiometricManager
import androidx.core.content.ContextCompat
import androidx.core.content.res.ResourcesCompat
import androidx.core.graphics.ColorUtils
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import java.security.SecureRandom

/**
 * The lock screen for one locked app: the decoy cover or the PIN pad, PIN
 * verification against the pushed verifier hash (entirely offline), the
 * escalating cooldown after repeated failures and the fingerprint button.
 * [LockOverlay] and [LockActivity] each host one, over the same
 * [LockAttempts]: a wrong PIN on either counts on both.
 *
 * An unlock is published through [LockSession]. [onLeave] is the user backing
 * out without one; [onBiometric] asks for the biometric prompt, which only
 * an activity can show.
 *
 * The prompt is asked for when the user taps the fingerprint button or
 * reveals the PIN pad from the decoy, and, with [promptOnOpen], when the
 * screen opens on the PIN pad. A screen built [atPinPad] replaces one of the
 * same lock that the user has already seen: it opens on the PIN pad, past
 * the decoy.
 */
class LockScreen(
    private val context: Context,
    private val lockedPackage: String,
    private val attempts: LockAttempts,
    private val onLeave: () -> Unit,
    private val onBiometric: () -> Unit,
    promptOnOpen: Boolean,
    atPinPad: Boolean = false,
) {
    private val store = ConfigStore.get(context)
    private var pin = StringBuilder()
    private val onAttemptsChanged = ::syncCooldown

    private val palette = LockPalette.resolve(context)
    private lateinit var regular: Typeface
    private lateinit var medium: Typeface
    private lateinit var semiBold: Typeface
    private lateinit var dotsRow: LinearLayout
    private lateinit var messageView: TextView
    private lateinit var backspaceKey: View
    private lateinit var checkKey: View
    private lateinit var keypad: View

    /** Every keypad key, for sizing and for dimming during a cooldown. */
    private val keys = mutableListOf<View>()
    private val handler = Handler(Looper.getMainLooper())

    /** The window content. It takes every key and touch, so none reaches the app beneath. */
    val view: View = Root(context)

    init {
        if (atPinPad || !store.fakeCoverEnabled()) {
            buildRealLock()
            if (promptOnOpen) triggerBiometric()
        } else {
            setContent(buildDecoyView())
        }
    }

    /** Stops the cooldown countdown once the lock is taken down. */
    fun dispose() {
        attempts.listeners -= onAttemptsChanged
        handler.removeCallbacksAndMessages(null)
    }

    private fun setContent(content: View) {
        (view as ViewGroup).apply {
            removeAllViews()
            addView(content, ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT)
        }
    }

    /** Swaps in the real PIN screen and asks for the biometric prompt. */
    private fun showRealLock() {
        buildRealLock()
        triggerBiometric()
    }

    private fun buildRealLock() {
        regular = ResourcesCompat.getFont(context, R.font.mona_sans_regular)!!
        medium = ResourcesCompat.getFont(context, R.font.mona_sans_medium)!!
        semiBold = ResourcesCompat.getFont(context, R.font.mona_sans_semibold)!!
        setContent(buildLockView())
        attempts.listeners += onAttemptsChanged
        syncCooldown()
    }

    /**
     * Back leaves the lock. A window outside an activity gets it as a key
     * event, or as a callback where the app runs with predictive back.
     */
    private inner class Root(context: Context) : FrameLayout(context) {
        private var backCallback: Any? = null

        init {
            isClickable = true
            isFocusable = true
            isFocusableInTouchMode = true
            // It holds focus to receive back; the framework's highlight for
            // a focused view would tint the whole lock.
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                defaultFocusHighlightEnabled = false
            }
        }

        override fun onAttachedToWindow() {
            super.onAttachedToWindow()
            requestFocus()
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                val callback = OnBackInvokedCallback { onLeave() }
                findOnBackInvokedDispatcher()!!.registerOnBackInvokedCallback(
                    OnBackInvokedDispatcher.PRIORITY_DEFAULT,
                    callback,
                )
                backCallback = callback
            }
        }

        override fun onDetachedFromWindow() {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                findOnBackInvokedDispatcher()!!
                    .unregisterOnBackInvokedCallback(backCallback as OnBackInvokedCallback)
            }
            super.onDetachedFromWindow()
        }

        override fun dispatchKeyEvent(event: KeyEvent): Boolean {
            if (event.keyCode != KeyEvent.KEYCODE_BACK) return super.dispatchKeyEvent(event)
            if (event.action == KeyEvent.ACTION_UP) onLeave()
            return true
        }
    }

    // --- UI construction ----------------------------------------------------

    /**
     * The suite lock layout, matching the Flutter unlock screen: on the flat
     * background a centred column a little above the middle (2 parts of the
     * free space above, 3 below) with the locked app's icon and name, "Locked
     * by OpenLock", the PIN dots, the error line and the keypad; low on the
     * screen the fingerprint button (when enabled), then "by Offlyne".
     */
    private fun buildLockView(): View {
        val p = palette
        val root = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(p.background)
        }
        ViewCompat.setOnApplyWindowInsetsListener(root) { view, insets ->
            val bars = insets.getInsets(WindowInsetsCompat.Type.systemBars())
            view.setPadding(bars.left, bars.top, bars.right, bars.bottom)
            insets
        }
        // The keys are sized from the real height so the keypad always fits.
        root.addOnLayoutChangeListener { _, left, top, right, bottom, oldLeft, oldTop, oldRight, oldBottom ->
            if (right - left != oldRight - oldLeft || bottom - top != oldBottom - oldTop) {
                val width = right - left - root.paddingLeft - root.paddingRight
                val height = bottom - top - root.paddingTop - root.paddingBottom
                root.post { sizeKeypad(width, height) }
            }
        }

        val column = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_HORIZONTAL
            setPadding(dp(24), dp(24), dp(24), dp(24))
        }
        column.addView(
            ImageView(context).apply { setImageBitmap(appIcon(lockedPackage, dp(MARK_DP))) },
            LinearLayout.LayoutParams(dp(MARK_DP), dp(MARK_DP)),
        )
        column.addView(
            text(appLabel(lockedPackage), TITLE_SP, semiBold, p.textPrimary).apply {
                maxLines = 1
                ellipsize = TextUtils.TruncateAt.END
            },
            wrapWidth(top = 16),
        )
        column.addView(
            text("Locked by OpenLock", SUBTITLE_SP, regular, p.textSecondary),
            wrapWidth(top = 4),
        )

        dotsRow = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER
        }
        column.addView(dotsRow, wrapWidth(top = 32))

        messageView = text("", 12f, medium, p.error).apply {
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
            gravity = Gravity.CENTER
        }
        column.addView(
            messageView,
            LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(ERROR_DP)).apply {
                topMargin = dp(DOT_GAP_DP)
            },
        )
        keypad = buildKeypad()
        column.addView(
            keypad,
            LinearLayout.LayoutParams(dp(KEYPAD_MAX_WIDTH_DP), ViewGroup.LayoutParams.WRAP_CONTENT)
                .apply { topMargin = dp(ERROR_GAP_DP) },
        )

        root.addView(View(context), LinearLayout.LayoutParams(0, 0, 2f))
        root.addView(
            column,
            LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT,
            ),
        )
        root.addView(View(context), LinearLayout.LayoutParams(0, 0, 3f))

        // If the user enabled biometrics, always show the fingerprint button
        // immediately — no async capability probe hiding it. Tapping re-triggers
        // the prompt; the PIN pad above stays available as the fallback.
        if (store.biometricEnabled()) {
            root.addView(
                fingerprintButton(),
                LinearLayout.LayoutParams(dp(FINGERPRINT_DP), dp(FINGERPRINT_DP)).apply {
                    gravity = Gravity.CENTER_HORIZONTAL
                    bottomMargin = dp(32)
                },
            )
        }
        root.addView(
            endorsement(),
            LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT,
                ViewGroup.LayoutParams.WRAP_CONTENT,
            ).apply {
                gravity = Gravity.CENTER_HORIZONTAL
                bottomMargin = dp(20)
            },
        )

        updateDots()
        return root
    }

    private fun buildKeypad(): View {
        // Phone-keypad order: 1-9 across three rows, 0 beside the check key.
        val digits = (1..10).map { (it % 10).toString() }.toMutableList()
        if (store.randomizeKeypad()) digits.shuffle(SecureRandom())

        val grid = LinearLayout(context).apply { orientation = LinearLayout.VERTICAL }
        fun row(cells: List<View>, last: Boolean) {
            val line = LinearLayout(context).apply { orientation = LinearLayout.HORIZONTAL }
            cells.forEachIndexed { i, key ->
                line.addView(
                    key,
                    LinearLayout.LayoutParams(0, dp(KEY_MAX_DP), 1f).apply {
                        if (i > 0) marginStart = dp(12)
                    },
                )
            }
            grid.addView(
                line,
                LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT,
                ).apply { if (!last) bottomMargin = dp(ROW_GAP_DP) },
            )
        }

        keys.clear()
        // Three rows of three digits.
        for (r in 0 until 3) {
            row((0 until 3).map { c -> digitKey(digits[r * 3 + c]) }, last = false)
        }
        // Bottom row: backspace, last digit, check.
        backspaceKey = iconKey(R.drawable.ic_lock_backspace, "Delete digit", emphasized = false) {
            onBackspace()
        }
        checkKey = iconKey(R.drawable.ic_lock_check, "Unlock", emphasized = true) { onSubmit() }
        row(listOf(backspaceKey, digitKey(digits[9]), checkKey), last = true)
        keys += backspaceKey
        keys += checkKey
        return grid
    }

    /** A digit key: the surface with a hairline edge, like the Flutter keypad. */
    private fun digitKey(digit: String): View = TextView(context).apply {
        text = digit
        textSize = 24f
        typeface = medium
        gravity = Gravity.CENTER
        setTextColor(palette.textPrimary)
        background = keyBackground(emphasized = false)
        setOnClickListener { onDigit(digit) }
    }.also { keys += it }

    private fun iconKey(
        icon: Int,
        label: String,
        emphasized: Boolean,
        onTap: () -> Unit,
    ): ImageView = ImageView(context).apply {
        val glyph = ContextCompat.getDrawable(context, icon)!!.mutate()
        glyph.setTint(if (emphasized) palette.onAccent else palette.textPrimary)
        setImageDrawable(glyph)
        scaleType = ImageView.ScaleType.CENTER
        contentDescription = label
        background = keyBackground(emphasized)
        setOnClickListener { onTap() }
    }

    private fun keyBackground(emphasized: Boolean): Drawable {
        val p = palette
        fun shape() = GradientDrawable().apply { cornerRadius = dp(KEY_RADIUS_DP).toFloat() }
        val fill = shape().apply {
            if (emphasized) {
                setColor(p.accent)
            } else {
                setColor(p.surface)
                setStroke(dp(1), p.hairline)
            }
        }
        val ripple = ColorUtils.setAlphaComponent(
            if (emphasized) p.onAccent else p.textPrimary,
            31,
        )
        return RippleDrawable(ColorStateList.valueOf(ripple), fill, shape().apply { setColor(Color.WHITE) })
    }

    /** The round tonal fingerprint button (56 dp), as core_lock's LockBiometricButton. */
    private fun fingerprintButton(): View = ImageView(context).apply {
        val glyph = ContextCompat.getDrawable(context, R.drawable.ic_lock_fingerprint)!!
            .mutate()
        glyph.setTint(palette.accent)
        setImageDrawable(glyph)
        scaleType = ImageView.ScaleType.CENTER
        contentDescription = "Unlock with fingerprint"
        val circle = GradientDrawable().apply {
            shape = GradientDrawable.OVAL
            setColor(palette.accentContainer)
        }
        background = RippleDrawable(
            ColorStateList.valueOf(ColorUtils.setAlphaComponent(palette.accent, 31)),
            circle,
            null,
        )
        setOnClickListener { triggerBiometric() }
    }

    /** The small "by Offlyne" endorsement at the bottom of every suite lock. */
    private fun endorsement(): View = LinearLayout(context).apply {
        orientation = LinearLayout.HORIZONTAL
        addView(text("by ", ENDORSEMENT_SP, regular, palette.textSecondary))
        addView(text("Offlyne", ENDORSEMENT_SP, semiBold, palette.textSecondary))
    }

    private fun text(value: String, sp: Float, face: Typeface, color: Int) = TextView(context).apply {
        text = value
        textSize = sp
        typeface = face
        gravity = Gravity.CENTER
        setTextColor(color)
        includeFontPadding = false
    }

    private fun wrapWidth(top: Int) = LinearLayout.LayoutParams(
        ViewGroup.LayoutParams.MATCH_PARENT,
        ViewGroup.LayoutParams.WRAP_CONTENT,
    ).apply { topMargin = dp(top) }

    /**
     * Fits the keypad into the [availableWidthPx] × [availableHeightPx] the
     * root leaves inside the system bars: at most the suite's 380 dp content
     * width, and keys between the tap target and 64 dp tall next to
     * everything else on the screen — the same rule as the Flutter keypad.
     */
    private fun sizeKeypad(availableWidthPx: Int, availableHeightPx: Int) {
        val width = minOf(availableWidthPx - dp(48), dp(KEYPAD_MAX_WIDTH_DP))
        keypad.layoutParams = keypad.layoutParams.apply { this.width = width }

        val fixedDp = 24 + 24 + MARK_DP + 16 + 4 + 32 + DOT_DP + DOT_GAP_DP + ERROR_DP +
            ERROR_GAP_DP + ROW_GAP_DP * 3 + 20 +
            (if (store.biometricEnabled()) FINGERPRINT_DP + 32 else 0)
        val textLines = sp((TITLE_SP + SUBTITLE_SP + ENDORSEMENT_SP) * LINE_HEIGHT)
        val key = ((availableHeightPx - dp(fixedDp) - textLines) / 4)
            .coerceIn(dp(KEY_MIN_DP), dp(KEY_MAX_DP))
        for (k in keys) {
            k.layoutParams = k.layoutParams.apply { height = key }
        }
    }

    /**
     * The locked app's launcher icon at [sizePx], clipped to the suite tile
     * shape (a rounded rect with corners of 0.3 × size). Adaptive icons are
     * drawn from their layers so the device's own icon mask does not show.
     */
    private fun appIcon(pkg: String, sizePx: Int): Bitmap {
        val icon = try {
            context.packageManager.getApplicationIcon(pkg)
        } catch (e: PackageManager.NameNotFoundException) {
            // The app was uninstalled while its lock was up.
            context.packageManager.defaultActivityIcon
        }
        val bitmap = Bitmap.createBitmap(sizePx, sizePx, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bitmap)
        val radius = sizePx * TILE_CORNER_FRACTION
        canvas.clipPath(
            Path().apply {
                addRoundRect(
                    RectF(0f, 0f, sizePx.toFloat(), sizePx.toFloat()),
                    radius,
                    radius,
                    Path.Direction.CW,
                )
            },
        )
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O && icon is AdaptiveIconDrawable) {
            // Layers are 108 dp with the visible 72 dp in the middle, so they
            // overflow the tile by a quarter of its size on each side.
            val bleed = sizePx / 4
            for (layer in listOfNotNull(icon.background, icon.foreground)) {
                layer.setBounds(-bleed, -bleed, sizePx + bleed, sizePx + bleed)
                layer.draw(canvas)
            }
        } else {
            icon.setBounds(0, 0, sizePx, sizePx)
            icon.draw(canvas)
        }
        return bitmap
    }

    private fun buildDecoyView(): View {
        val root = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER
            setBackgroundColor(Color.parseColor("#B0000000"))
            setPadding(dp(32), dp(32), dp(32), dp(32))
        }
        val card = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(color(R.color.lockSurface))
            setPadding(dp(24), dp(24), dp(24), dp(16))
        }
        card.addView(TextView(context).apply {
            text = "${appLabel(lockedPackage)} keeps stopping"
            setTextColor(color(R.color.lockTextPrimary))
            textSize = 18f
            typeface = Typeface.DEFAULT_BOLD
        })
        card.addView(TextView(context).apply {
            text = "Close app"
            setTextColor(color(R.color.lockAccent))
            textSize = 15f
            gravity = Gravity.END
            setPadding(0, dp(24), 0, 0)
            setOnClickListener { onLeave() }
        })
        // Hidden gesture: long-press the card reveals the real lock screen.
        card.setOnLongClickListener {
            showRealLock()
            true
        }
        root.addView(card)
        return root
    }

    // --- Input handling -----------------------------------------------------

    private fun onDigit(digit: String) {
        if (attempts.coolingDown() || pin.length >= 12) return
        pin.append(digit)
        updateDots()
    }

    private fun onBackspace() {
        if (attempts.coolingDown() || pin.isEmpty()) return
        pin.deleteCharAt(pin.length - 1)
        updateDots()
    }

    private fun onSubmit() {
        if (attempts.coolingDown() || pin.length < MIN_PIN) return
        val hash = store.pinHash()
        val salt = store.pinSalt()
        if (hash == null || salt == null) {
            unlock()
            return
        }
        if (PinVerifier.verify(pin.toString(), salt, hash, store.pinIterations())) {
            unlock()
        } else {
            onWrongPin()
        }
    }

    private fun onWrongPin() {
        pin = StringBuilder()
        messageView.text = "Wrong PIN"
        val failed = attempts.recordFailure()
        updateDots()
        if (store.intruderCaptureEnabled() && failed == store.intruderThreshold()) {
            IntruderCapture.record(context, store, lockedPackage, attemptPhoto = true)
        }
    }

    private val cooldownTicker = object : Runnable {
        override fun run() {
            val remaining = attempts.cooldownSecondsLeft()
            if (remaining == 0) {
                messageView.text = ""
                updateDots()
                return
            }
            messageView.text = "Too many attempts. Try again in ${countdown(remaining)}."
            handler.postDelayed(this, 1000)
        }
    }

    /** Shows a running cooldown, whichever lock screen the wrong PINs were typed on. */
    private fun syncCooldown() {
        if (!attempts.coolingDown()) return
        pin = StringBuilder()
        updateDots()
        handler.removeCallbacks(cooldownTicker)
        handler.post(cooldownTicker)
    }

    private fun unlock() = LockSession.markUnlocked(lockedPackage)

    /** Redraws the PIN dots (filled accent / 1.5 dp outline) and dims the keys that cannot act. */
    private fun updateDots() {
        val coolingDown = attempts.coolingDown()
        val shown = maxOf(pin.length, MIN_PIN)
        dotsRow.removeAllViews()
        for (i in 0 until shown) {
            val dot = View(context).apply {
                background = GradientDrawable().apply {
                    shape = GradientDrawable.OVAL
                    if (i < pin.length) {
                        setColor(palette.accent)
                    } else {
                        setStroke((1.5f * context.resources.displayMetrics.density).toInt(), palette.textSecondary)
                    }
                }
            }
            dotsRow.addView(
                dot,
                LinearLayout.LayoutParams(dp(DOT_DP), dp(DOT_DP)).apply {
                    marginStart = dp(6)
                    marginEnd = dp(6)
                },
            )
        }
        for (key in keys) key.alpha = if (coolingDown) DISABLED_ALPHA else 1f
        if (!coolingDown) {
            backspaceKey.alpha = if (pin.isEmpty()) DISABLED_ALPHA else 1f
            checkKey.alpha = if (pin.length < MIN_PIN) DISABLED_ALPHA else 1f
        }
    }

    // --- Biometric ----------------------------------------------------------

    /**
     * Asks for the biometric prompt when the user has enabled biometrics:
     * when the PIN screen appears, and on tapping the button. If hardware is
     * unavailable, it leaves a note and the PIN pad remains the fallback.
     */
    private fun triggerBiometric() {
        if (!store.biometricEnabled()) return
        val canAuth = BiometricManager.from(context).canAuthenticate(LockActivity.AUTHENTICATORS)
        if (canAuth != BiometricManager.BIOMETRIC_SUCCESS) {
            messageView.text = "Fingerprint unavailable — enter your PIN"
            return
        }
        onBiometric()
    }

    // --- Helpers ------------------------------------------------------------

    private fun appLabel(pkg: String): String {
        return try {
            val info = context.packageManager.getApplicationInfo(pkg, 0)
            context.packageManager.getApplicationLabel(info).toString()
        } catch (e: Exception) {
            "this app"
        }
    }

    private fun color(id: Int): Int = ContextCompat.getColor(context, id)

    private fun sp(value: Float): Int =
        TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_SP, value, context.resources.displayMetrics).toInt()

    private fun dp(value: Int): Int =
        (value * context.resources.displayMetrics.density).toInt()

    private companion object {
        // Layout sizes (dp) shared with the Flutter lock (core_lock LockLayout
        // and OpenLock's PinEntryPanel).
        private const val MARK_DP = 64
        private const val TILE_CORNER_FRACTION = 0.3f
        private const val DOT_DP = 14
        private const val DOT_GAP_DP = 6
        private const val ERROR_DP = 16
        private const val ERROR_GAP_DP = 8
        private const val ROW_GAP_DP = 8
        private const val KEY_MIN_DP = 48
        private const val KEY_MAX_DP = 64
        private const val KEY_RADIUS_DP = 14
        private const val KEYPAD_MAX_WIDTH_DP = 332
        private const val FINGERPRINT_DP = 56
        private const val TITLE_SP = 24f
        private const val SUBTITLE_SP = 14f
        private const val ENDORSEMENT_SP = 13f
        private const val LINE_HEIGHT = 1.25f
        private const val DISABLED_ALPHA = 0.4f

        /** A cooldown as a countdown clock, "0:28" or "4:05", as formatLockCountdown. */
        private fun countdown(seconds: Int): String = "%d:%02d".format(seconds / 60, seconds % 60)
        private const val MIN_PIN = 6
    }
}
