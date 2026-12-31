package dev.abdullah.openlock

import android.app.AppOpsManager
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.os.Process
import android.provider.Settings

/** [LendEngine] on this phone. Main thread only. */
object LendMode {

    /** Told when the stored state changes. */
    val listeners = LinkedHashSet<() -> Unit>()

    /**
     * Null while the enforcement store cannot be read. [proof] is that of the
     * screen acting; a caller with none cannot end Lend mode.
     */
    fun engine(context: Context, proof: OwnerProof = OwnerProof()): LendEngine? {
        val app = context.applicationContext
        val store = ConfigStore.get(app)
        if (!store.open()) return null
        return LendEngine(checkNotNull(store.lend), Phone(app, store), proof)
    }

    /** The apps that open while the phone is lent; null while it is not. */
    fun lentApps(store: ConfigStore): Set<String>? = store.lend?.state?.lentApps

    fun hasUsageAccess(context: Context): Boolean {
        return try {
            val appOps = context.getSystemService(Context.APP_OPS_SERVICE) as AppOpsManager
            val mode = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                appOps.unsafeCheckOpNoThrow(
                    AppOpsManager.OPSTR_GET_USAGE_STATS,
                    Process.myUid(),
                    context.packageName,
                )
            } else {
                @Suppress("DEPRECATION")
                appOps.checkOpNoThrow(
                    AppOpsManager.OPSTR_GET_USAGE_STATS,
                    Process.myUid(),
                    context.packageName,
                )
            }
            mode == AppOpsManager.MODE_ALLOWED
        } catch (e: Exception) {
            false
        }
    }

    private class Phone(private val context: Context, private val store: ConfigStore) : LendDevice {

        override fun missing(): Set<LendRequirement> = buildSet {
            if (store.pinHash() == null) add(LendRequirement.PIN)
            if (!hasUsageAccess(context)) add(LendRequirement.USAGE_ACCESS)
            if (!Settings.canDrawOverlays(context)) add(LendRequirement.OVERLAY)
        }

        override fun installedAt(packageName: String): Long? = try {
            context.packageManager.getPackageInfo(packageName, 0).firstInstallTime
        } catch (e: PackageManager.NameNotFoundException) {
            null
        }

        override fun runMonitor() {
            val intent = Intent(context, OpenLockMonitorService::class.java)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                context.startForegroundService(intent)
            } else {
                context.startService(intent)
            }
        }

        override fun forgetUnlocks() = LockSession.relock.forgetUnlocks()

        override fun verifyPin(pin: String): Boolean {
            val hash = store.pinHash() ?: return false
            val salt = store.pinSalt() ?: return false
            return PinVerifier.verify(pin, salt, hash, store.pinIterations())
        }

        override fun changed() {
            EssentialApps.invalidate()
            for (listener in listeners.toList()) listener()
        }
    }
}
