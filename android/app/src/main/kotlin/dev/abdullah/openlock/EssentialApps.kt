package dev.abdullah.openlock

import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.content.pm.ResolveInfo
import android.media.AudioManager
import android.media.projection.MediaProjectionManager
import android.os.Build
import android.provider.Settings
import android.telecom.TelecomManager

/**
 * What the phone cannot be used without. Activities are "package/class".
 *
 * [apps] are open in whole. [permissionScreens] and [emergencyScreens] are open
 * as single activities: their packages also hold screens that are not
 * essential. [callApps] are open while a call rings or runs.
 */
data class Essentials(
    val homes: Set<String>,
    val apps: Set<String>,
    val permissionScreens: Set<String>,
    val emergencyScreens: Set<String>,
    val callApps: Set<String>,
)

/** [Essentials] as the platform resolves them on this phone. */
object EssentialApps {

    private var cached: Essentials? = null
    private var cachedKeyboard: String? = null

    /** Installed apps or the phone's defaults may have changed. */
    fun invalidate() {
        cached = null
    }

    /** Main thread only. */
    fun of(context: Context): Essentials {
        // The keyboard can be switched at any moment.
        val keyboard = Settings.Secure.getString(
            context.contentResolver,
            Settings.Secure.DEFAULT_INPUT_METHOD,
        )
        cached?.takeIf { keyboard == cachedKeyboard }?.let { return it }
        return resolve(context, keyboard).also {
            cached = it
            cachedKeyboard = keyboard
        }
    }

    /** Telephony's own audio modes, readable without a permission. */
    fun callInProgress(context: Context): Boolean {
        val mode = (context.getSystemService(Context.AUDIO_SERVICE) as AudioManager).mode
        return mode == AudioManager.MODE_RINGTONE ||
            mode == AudioManager.MODE_IN_CALL ||
            mode == MODE_CALL_SCREENING
    }

    fun phoneApp(context: Context): String? =
        (context.getSystemService(Context.TELECOM_SERVICE) as TelecomManager).defaultDialerPackage

    private fun resolve(context: Context, keyboard: String?): Essentials {
        val pm = context.packageManager
        val home = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME)
        val homes = LockLogic.homeScreens(
            declaring = pm.queryIntentActivities(home, 0).mapTo(HashSet()) { it.activityInfo.packageName },
            // Settings declares a home activity for the moment before unlock.
            settings = pm.resolveActivity(Intent(Settings.ACTION_SETTINGS), 0)?.activityInfo?.packageName,
        )
        // The screen-capture consent dialog is SystemUI's, and the intent for
        // it names its component.
        val systemUi = (context.getSystemService(Context.MEDIA_PROJECTION_SERVICE) as MediaProjectionManager)
            .createScreenCaptureIntent().component?.packageName
        val keyboardApp = keyboard?.substringBefore('/')
        return Essentials(
            homes = homes,
            apps = homes + listOfNotNull(systemUi, keyboardApp),
            permissionScreens = systemScreens(pm, PERMISSION_ACTIONS),
            emergencyScreens = systemScreens(pm, EMERGENCY_ACTIONS),
            callApps = callApps(context),
        )
    }

    private fun systemScreens(pm: PackageManager, actions: List<String>): Set<String> =
        actions.flatMap { pm.queryIntentActivities(Intent(it), PackageManager.MATCH_SYSTEM_ONLY) }
            .flatMapTo(HashSet(), ::activityNames)

    /** An alias is reported in usage events by the activity it points at. */
    private fun activityNames(info: ResolveInfo): List<String> {
        val activity = info.activityInfo
        return listOfNotNull(activity.name, activity.targetActivity)
            .map { "${activity.packageName}/$it" }
    }

    /**
     * The default and preinstalled phone apps, and the system packages that
     * declare an in-call screen, which some phones ship apart from the dialer.
     */
    private fun callApps(context: Context): Set<String> {
        val telecom = context.getSystemService(Context.TELECOM_SERVICE) as TelecomManager
        val apps = HashSet<String>()
        telecom.defaultDialerPackage?.let(apps::add)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            telecom.systemDialerPackage?.let(apps::add)
        }
        context.packageManager.queryIntentServices(
            Intent("android.telecom.InCallService"),
            PackageManager.MATCH_SYSTEM_ONLY or PackageManager.GET_META_DATA,
        )
            .filter { it.serviceInfo.metaData?.getBoolean(TelecomManager.METADATA_IN_CALL_SERVICE_UI) == true }
            .mapTo(apps) { it.serviceInfo.packageName }
        return apps
    }

    /** AudioManager.MODE_CALL_SCREENING, Android 11. */
    private const val MODE_CALL_SCREENING = 4

    /** What Activity.requestPermissions starts. */
    private val PERMISSION_ACTIONS = listOf("android.content.pm.action.REQUEST_PERMISSIONS")

    /**
     * The emergency dialer of the lock screen, under its old and current
     * actions; the emergency gesture's screen; and the wireless emergency
     * alert dialog.
     */
    private val EMERGENCY_ACTIONS = listOf(
        "com.android.phone.EmergencyDialer.DIAL",
        "android.intent.action.DIAL_EMERGENCY",
        "com.android.systemui.action.LAUNCH_EMERGENCY",
        "android.provider.Telephony.SMS_CB_RECEIVED",
    )
}
