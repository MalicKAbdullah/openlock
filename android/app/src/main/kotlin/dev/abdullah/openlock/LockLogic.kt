package dev.abdullah.openlock

import android.hardware.biometrics.BiometricPrompt
import org.json.JSONArray
import java.util.Calendar

/**
 * Kotlin mirror of the Dart LockScheduleEvaluator and LockPolicyEngine. The
 * Dart versions are the exhaustively-tested source of truth; these keep the
 * running service in lockstep with them.
 */
object LockLogic {

    /** Packages locked right now by any enabled schedule. */
    fun scheduledLockedPackages(schedules: JSONArray, now: Calendar): Set<String> {
        val locked = HashSet<String>()
        for (i in 0 until schedules.length()) {
            val s = schedules.optJSONObject(i) ?: continue
            if (!s.optBoolean("enabled", true)) continue
            if (isScheduleActive(s, now)) {
                val pkgs = s.optJSONArray("packages") ?: continue
                for (j in 0 until pkgs.length()) locked.add(pkgs.optString(j))
            }
        }
        return locked
    }

    private fun isScheduleActive(
        schedule: org.json.JSONObject,
        now: Calendar,
    ): Boolean {
        val start = schedule.optInt("startMinutes", 0)
        val end = schedule.optInt("endMinutes", 0)
        val days = HashSet<Int>()
        schedule.optJSONArray("weekdays")?.let { arr ->
            for (i in 0 until arr.length()) days.add(arr.optInt(i))
        }

        val nowMinutes = now.get(Calendar.HOUR_OF_DAY) * 60 + now.get(Calendar.MINUTE)
        val today = dartWeekday(now.get(Calendar.DAY_OF_WEEK))
        val yesterday = if (today == 1) 7 else today - 1

        // All-day window.
        if (start == end) return days.contains(today)

        if (end >= start) {
            // Same-day window: [start, end).
            return days.contains(today) && nowMinutes >= start && nowMinutes < end
        }

        // Overnight window (belongs to the day it starts on).
        val evening = days.contains(today) && nowMinutes >= start
        val morning = days.contains(yesterday) && nowMinutes < end
        return evening || morning
    }

    /** Convert Calendar.DAY_OF_WEEK (1=Sun..7=Sat) to Dart weekday (1=Mon..7=Sun). */
    private fun dartWeekday(calendarDow: Int): Int =
        if (calendarDow == Calendar.SUNDAY) 7 else calendarDow - 1

    /**
     * The relock decision. [unlockedAt]/[leftAppAt]/[screenOffAt] use 0 to mean
     * "not happened". Mirrors the Dart LockPolicyEngine.
     */
    fun isLocked(
        mode: String,
        timeoutMinutes: Int,
        unlockedAt: Long,
        leftAppAt: Long,
        screenOffAt: Long,
        now: Long,
    ): Boolean {
        if (unlockedAt == 0L) return true
        if (screenOffAt > unlockedAt) return true
        val leftAfterUnlock = leftAppAt > unlockedAt
        return when (mode) {
            "onScreenOff" -> false
            "afterTimeout" ->
                if (!leftAfterUnlock) false
                else (now - leftAppAt) >= timeoutMinutes.toLong() * 60_000L
            else -> leftAfterUnlock // "immediately"
        }
    }

    /** Whether the monitor has anything to enforce. */
    fun hasWork(locked: Int, schedules: Int, lockNewApps: Boolean, lending: Boolean): Boolean =
        lending || locked > 0 || schedules > 0 || lockNewApps

    /**
     * Whether [packageName], showing the activities [showing], needs the lock
     * while the phone is lent, whatever the locked set and schedules say: it
     * does unless it is [chosen] or essential.
     */
    fun needsLockWhileLent(
        packageName: String,
        showing: Set<String>,
        chosen: Set<String>,
        essentials: Essentials,
        callInProgress: Boolean,
    ): Boolean {
        if (packageName in chosen || packageName in essentials.apps) return false
        if (callInProgress && packageName in essentials.callApps) return false
        return showing.isEmpty() || showing.any {
            val activity = "$packageName/$it"
            activity !in essentials.permissionScreens && activity !in essentials.emergencyScreens
        }
    }

    /** While lent, an unlocked app locks on leaving, whatever the setting. */
    fun relockMode(lent: Boolean, configured: String): String =
        if (lent) "immediately" else configured

    /**
     * The apps the user has not left, for relocking while lent. A paused app
     * still in view counts, except beside a home screen: there it is in
     * picture-in-picture or on its way out.
     */
    fun inViewWhileLent(resumed: Set<String>, visible: Set<String>, homes: Set<String>): Set<String> =
        if (resumed.any { it in homes }) resumed else visible

    /**
     * The apps the lock has to judge while lent: every one in view, so that
     * picture-in-picture and an unfocused split-screen pane, both paused, are
     * judged too. The lock fills the display, so while a call or emergency
     * screen is in front only resumed apps are judged.
     */
    fun onScreenWhileLent(resumed: Set<String>, visible: Set<String>, urgentScreen: Boolean): Set<String> =
        if (urgentScreen) resumed else visible

    /** Whether Lend mode hides the notifications of [packageName]. */
    fun hidesNotificationsWhileLent(packageName: String, chosen: Set<String>, essentials: Essentials): Boolean =
        packageName !in chosen && packageName !in essentials.apps

    /** The home screens among the packages [declaring] one. */
    fun homeScreens(declaring: Set<String>, settings: String?): Set<String> =
        declaring.filterTo(HashSet()) { it != settings }

    /**
     * The app the lock must be up for, or null for no lock.
     *
     * The lock stays where it is ([shownFor]) while it is still needed there,
     * while the lock activity is in front ([held]: the app beneath is then
     * paused), and while nothing is known to be on screen (between two
     * activities, behind the keyguard, with the display off): taking it down
     * then would uncover the app the moment it returns.
     * Otherwise it goes to an app on screen that needs it.
     */
    fun lockTarget(
        shownFor: String?,
        onScreen: Set<String>,
        held: Boolean,
        needsLock: (String) -> Boolean,
    ): String? {
        if (shownFor != null) {
            if (held || onScreen.isEmpty()) return shownFor
            if (shownFor in onScreen && needsLock(shownFor)) return shownFor
        }
        return onScreen.firstOrNull(needsLock)
    }

    /** The window types the lock overlay can take. */
    enum class OverlayWindow { ACCESSIBILITY, APPLICATION }

    /**
     * The window type of the lock overlay: an accessibility overlay while the
     * guard can host one, else an app overlay while OpenLock may draw over
     * apps. Null when Android lets it add no window at all.
     */
    fun overlayWindow(accessibilityHost: Boolean, overlayAllowed: Boolean): OverlayWindow? =
        when {
            accessibilityHost -> OverlayWindow.ACCESSIBILITY
            overlayAllowed -> OverlayWindow.APPLICATION
            else -> null
        }

    /**
     * Whether the lock activity can be put over a locked app when no lock
     * window can be added. From Android 10 an app with no window and no
     * overlay permission cannot start an activity from the background, and
     * turning the screen off instead would repeat on every wake, with the
     * locked app still in front.
     */
    fun activityStartsWithoutAWindow(sdk: Int): Boolean = sdk < 29

    /**
     * Whether the lock window steps aside for the biometric prompt: kept
     * added but transparent and untouchable, with an app overlay beneath the
     * prompt showing the lock.
     *
     * The accessibility overlay stays above windows that hide app overlays,
     * but window layers are fixed by type, and it is above every window
     * SystemUI can show the biometric prompt in (an app overlay, a status
     * bar sub-panel or a keyguard dialog, all lower layers in
     * WindowManagerPolicy.getWindowLayerFromTypeLw). An app overlay is
     * already beneath the prompt. The prompt counts as up only while the lock
     * activity is the top resumed activity, and the lock activity is full
     * screen and opaque while its prompt is open, so it covers the locked app
     * meanwhile even when a window that hides app overlays hides the app
     * overlay. The moment it loses the top, the lock window shows again: a
     * change of an existing window's alpha, with no new window to add and
     * draw.
     */
    fun hiddenForPrompt(window: OverlayWindow, biometricPromptUp: Boolean): Boolean =
        window == OverlayWindow.ACCESSIBILITY && biometricPromptUp

    /**
     * Whether the lock opens its biometric prompt now. It is due only once
     * the lock is all of these at once: SystemUI closes a prompt whose
     * activity is not on top or not yet in view, and turns the screen on for
     * one opened while it is off.
     */
    fun promptDue(wanted: Boolean, onTop: Boolean, inView: Boolean, screenOn: Boolean): Boolean =
        wanted && onTop && inView && screenOn

    /** How a biometric prompt ended without unlocking. */
    enum class PromptEnd {
        /** The user chose the PIN pad ("Use PIN"), or biometrics cannot be used now (a lockout, no sensor). */
        DECLINED,

        /**
         * The user dismissed it, or SystemUI did because another activity or
         * a system panel came over it. The two report the same error.
         */
        DISMISSED,

        /**
         * The system ended it for another app's request, as when the locked
         * app asks for a fingerprint of its own beneath the lock. The user
         * never causes this one.
         */
        TAKEN,
    }

    /**
     * How a prompt that reported [errorCode] ended. The platform and
     * androidx.biometric share these values; "Use PIN" reports through the
     * negative button on the platform and as ERROR_NEGATIVE_BUTTON on
     * androidx, which is a decline.
     */
    fun promptEnd(errorCode: Int): PromptEnd = when (errorCode) {
        BiometricPrompt.BIOMETRIC_ERROR_CANCELED -> PromptEnd.TAKEN
        BiometricPrompt.BIOMETRIC_ERROR_USER_CANCELED -> PromptEnd.DISMISSED
        else -> PromptEnd.DECLINED
    }
}
