package dev.abdullah.openlock

import android.content.Context
import android.content.Intent
import android.provider.Settings
import android.telecom.TelecomManager

/**
 * The packages whose lock could leave the user unable to use the phone,
 * read from the platform: every installed home screen (the lock would
 * cover it on each visit and send Back to it again), the default phone
 * app (it shows incoming calls) and the Settings app (the way to undo
 * OpenLock's own permissions). Keyed by package, valued by the kind.
 */
object LockoutRisks {
    fun of(context: Context): Map<String, String> {
        val pm = context.packageManager
        val risks = HashMap<String, String>()
        val home = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME)
        for (info in pm.queryIntentActivities(home, 0)) {
            info.activityInfo?.packageName?.let { risks[it] = HOME }
        }
        val telecom = context.getSystemService(Context.TELECOM_SERVICE) as TelecomManager
        telecom.defaultDialerPackage?.let { risks[it] = PHONE }
        pm.resolveActivity(Intent(Settings.ACTION_SETTINGS), 0)?.activityInfo?.packageName
            ?.let { risks[it] = SETTINGS }
        return risks
    }

    private const val HOME = "home"
    private const val PHONE = "phone"
    private const val SETTINGS = "settings"
}
