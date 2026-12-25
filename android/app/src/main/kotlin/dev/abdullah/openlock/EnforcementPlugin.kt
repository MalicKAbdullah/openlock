package dev.abdullah.openlock

import android.app.Activity
import android.app.AppOpsManager
import android.app.admin.DevicePolicyManager
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.PackageInfo
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.drawable.BitmapDrawable
import android.graphics.drawable.Drawable
import android.net.Uri
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.Process
import android.os.SystemClock
import android.provider.Settings
import android.util.Log
import androidx.core.app.ActivityCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.pm.PackageInfoCompat
import io.flutter.plugin.common.BinaryMessenger
import io.flutter.plugin.common.MethodCall
import io.flutter.plugin.common.MethodChannel
import java.io.File
import java.io.FileOutputStream
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors

/**
 * Handles the `openlock/enforcement` MethodChannel: config push, installed-app
 * enumeration, permission checks/requests, service control, and the intruder
 * log. Everything here is local to the device.
 *
 * PackageManager queries, icon rendering and the encrypted store run off the
 * main thread so they never hold up a Flutter frame; replies are posted back
 * to the main thread, where MethodChannel results must be delivered.
 */
class EnforcementPlugin(private val activity: Activity) :
    MethodChannel.MethodCallHandler {

    private var channel: MethodChannel? = null
    private val store: ConfigStore by lazy { ConfigStore.get(activity) }
    private val mainHandler = Handler(Looper.getMainLooper())

    /** Serial, so config pushes and intruder-log edits apply in call order. */
    private val storeExecutor: ExecutorService = Executors.newSingleThreadExecutor()

    private val onNewApps: () -> Unit = { channel?.invokeMethod("newAppsLocked", null) }

    private val onIntruder: () -> Unit = {
        mainHandler.post { channel?.invokeMethod("intrudersChanged", null) }
    }

    /** App list and icon rendering; independent requests, so two workers. */
    private val appsExecutor: ExecutorService = Executors.newFixedThreadPool(2)

    fun register(messenger: BinaryMessenger) {
        channel = MethodChannel(messenger, CHANNEL).also {
            it.setMethodCallHandler(this)
        }
        NewApps.listeners += onNewApps
        storeExecutor.execute { store.intruderListeners += onIntruder }
    }

    fun dispose() {
        NewApps.listeners -= onNewApps
        storeExecutor.execute { store.intruderListeners -= onIntruder }
        channel?.setMethodCallHandler(null)
        channel = null
        storeExecutor.shutdown()
        appsExecutor.shutdown()
    }

    /** Runs [work] on [executor] and delivers its value (or error) on the main thread. */
    private fun <T> replyFrom(
        executor: ExecutorService,
        result: MethodChannel.Result,
        work: () -> T,
    ) {
        executor.execute {
            try {
                val value = work()
                mainHandler.post { result.success(value) }
            } catch (e: Exception) {
                mainHandler.post { result.error("native_error", e.message, null) }
            }
        }
    }

    override fun onMethodCall(call: MethodCall, result: MethodChannel.Result) {
        when (call.method) {
            "pushConfig" -> {
                val config = call.argument<String>("config")
                replyFrom(storeExecutor, result) {
                    if (config != null) store.saveConfig(config)
                    // Turning the new-app lock on takes its first look now.
                    NewApps.reconcile(activity)
                    null
                }
            }
            "storesReadable" -> {
                val appSecretsRead = call.argument<Boolean>("appSecretsRead") == true
                replyFrom(storeExecutor, result) {
                    store.open() && (
                        appSecretsRead ||
                            EncryptedStores.open(activity, EncryptedStores.APP_SECRETS) != null
                        )
                }
            }
            "resetUnreadableStores" -> replyFrom(storeExecutor, result) {
                EncryptedStores.resetUnreadable(activity)
                null
            }
            "newlyLockedApps" -> replyFrom(storeExecutor, result) {
                NewApps.reconcile(activity)
                store.newLocks().toList()
            }
            "acknowledgeNewlyLocked" -> {
                val packages = call.argument<List<String>>("packages").orEmpty()
                replyFrom(storeExecutor, result) {
                    store.removeNewLocks(packages.toSet())
                    null
                }
            }
            "getInstalledApps" -> replyFrom(appsExecutor, result) { installedApps() }
            "getAppsWithoutLauncher" -> replyFrom(appsExecutor, result) { appsWithoutLauncher() }
            "getAppIcons" -> {
                val apps = call.argument<List<Map<String, Any?>>>("apps").orEmpty()
                replyFrom(appsExecutor, result) { appIcons(apps) }
            }
            "getPermissionStates" -> result.success(permissionStates())
            "requestUsageAccess" -> {
                launch(Intent(Settings.ACTION_USAGE_ACCESS_SETTINGS))
                result.success(null)
            }
            "requestOverlayPermission" -> {
                launch(
                    Intent(
                        Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
                        Uri.parse("package:${activity.packageName}"),
                    ),
                )
                result.success(null)
            }
            "requestBatteryExemption" -> {
                requestBatteryExemption()
                result.success(null)
            }
            "requestNotificationPermission" -> {
                requestNotifications()
                result.success(null)
            }
            "requestNotificationAccess" -> {
                launch(Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS))
                result.success(null)
            }
            "requestScreenGuardAccess" -> {
                launch(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS))
                result.success(null)
            }
            "isServiceRunning" -> result.success(OpenLockMonitorService.state.isRunning)
            "startService" -> startService(result)
            "stopService" -> stopService(result)
            "isDeviceAdminActive" -> result.success(isDeviceAdminActive())
            "requestDeviceAdmin" -> {
                requestDeviceAdmin()
                result.success(null)
            }
            "deactivateDeviceAdmin" -> {
                deactivateDeviceAdmin()
                result.success(null)
            }
            "getIntruderRecords" -> replyFrom(storeExecutor, result) {
                store.sealIntruderPhotos(IntruderPhotos.of(activity))
                store.intruderRecords()
            }
            "getIntruderPhoto" -> {
                val id = call.argument<String>("id")!!
                replyFrom(storeExecutor, result) {
                    IntruderPhotos.of(activity).read(store.intruderPhotoPath(id)!!)
                }
            }
            "deleteIntruderRecord" -> {
                val id = call.argument<String>("id")
                replyFrom(storeExecutor, result) {
                    id?.let { store.deleteIntruder(it) }
                    null
                }
            }
            "clearIntruderRecords" -> replyFrom(storeExecutor, result) {
                store.clearIntruders()
                null
            }
            else -> result.notImplemented()
        }
    }

    // --- Installed apps -----------------------------------------------------

    /**
     * Launchable apps as metadata only (no icons), sorted by label. The
     * version code keys each app's icon in the disk cache.
     */
    private fun installedApps(): List<Map<String, Any?>> {
        val started = SystemClock.elapsedRealtime()
        val pm = activity.packageManager
        val intent = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
        val resolveInfos = pm.queryIntentActivities(intent, 0)
        val risks = LockoutRisks.of(activity)
        val seen = HashSet<String>()
        val apps = ArrayList<Map<String, Any?>>()
        for (info in resolveInfos) {
            val pkg = info.activityInfo?.packageName ?: continue
            if (pkg == activity.packageName) continue
            if (!seen.add(pkg)) continue
            // Uninstalled since the launcher query: not an installed app.
            val packageInfo = try {
                pm.getPackageInfo(pkg, 0)
            } catch (e: PackageManager.NameNotFoundException) {
                continue
            }
            val label = info.loadLabel(pm)?.toString() ?: pkg
            apps.add(appEntry(pkg, label, packageInfo, risks))
        }
        apps.sortWith(compareBy { (it["label"] as? String)?.lowercase() ?: "" })
        if (BuildConfig.DEBUG) {
            Log.d(
                TAG,
                "installedApps: ${apps.size} apps in " +
                    "${SystemClock.elapsedRealtime() - started} ms",
            )
        }
        return apps
    }

    /**
     * Apps with a screen but no launcher icon, such as Package Installer or
     * Wallpaper & style. The monitor locks any package in the locked set, so
     * these lock like any other app.
     */
    private fun appsWithoutLauncher(): List<Map<String, Any?>> {
        val started = SystemClock.elapsedRealtime()
        val pm = activity.packageManager
        val launcherIntent = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
        val withIcon = pm.queryIntentActivities(launcherIntent, 0)
            .mapNotNullTo(HashSet()) { it.activityInfo?.packageName }
        val risks = LockoutRisks.of(activity)
        val apps = ArrayList<Map<String, Any?>>()
        for (packageInfo in installedPackagesWithActivities(pm)) {
            val pkg = packageInfo.packageName
            if (pkg == activity.packageName || pkg in withIcon) continue
            val appInfo = packageInfo.applicationInfo ?: continue
            // Only a package that can show a screen can be in the foreground.
            if (!appInfo.enabled || packageInfo.activities.isNullOrEmpty()) continue
            apps.add(appEntry(pkg, pm.getApplicationLabel(appInfo).toString(), packageInfo, risks))
        }
        apps.sortWith(compareBy { (it["label"] as? String)?.lowercase() ?: "" })
        if (BuildConfig.DEBUG) {
            Log.d(
                TAG,
                "appsWithoutLauncher: ${apps.size} apps in " +
                    "${SystemClock.elapsedRealtime() - started} ms",
            )
        }
        return apps
    }

    private fun installedPackagesWithActivities(pm: PackageManager): List<PackageInfo> =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            pm.getInstalledPackages(PackageManager.PackageInfoFlags.of(PackageManager.GET_ACTIVITIES.toLong()))
        } else {
            @Suppress("DEPRECATION")
            pm.getInstalledPackages(PackageManager.GET_ACTIVITIES)
        }

    private fun appEntry(
        pkg: String,
        label: String,
        packageInfo: PackageInfo,
        risks: Map<String, String>,
    ): Map<String, Any?> = mapOf(
        "packageName" to pkg,
        "label" to label,
        "versionCode" to PackageInfoCompat.getLongVersionCode(packageInfo),
        "lockoutRisk" to risks[pkg],
    )

    /**
     * Icon PNG paths for [apps] (`packageName`, `versionCode`), rendering any
     * not yet in the disk cache. A package without a loadable icon maps to
     * null. Older cached versions of a re-rendered package are deleted.
     */
    private fun appIcons(apps: List<Map<String, Any?>>): Map<String, String?> {
        val started = SystemClock.elapsedRealtime()
        val dir = File(activity.cacheDir, ICON_DIR).apply { mkdirs() }
        val cached = dir.list()?.toHashSet() ?: HashSet()
        val pm = activity.packageManager
        val paths = HashMap<String, String?>(apps.size)
        var misses = 0
        for (app in apps) {
            val pkg = app["packageName"] as String
            val version = (app["versionCode"] as Number).toLong()
            val name = "$pkg@$version.png"
            val file = File(dir, name)
            if (name in cached) {
                paths[pkg] = file.path
                continue
            }
            misses++
            paths[pkg] = runCatching {
                renderIcon(pm.getApplicationIcon(pkg), file)
                // Package names never contain '@', so the prefix matches only
                // this package's earlier versions.
                cached.filter { it.startsWith("$pkg@") }
                    .forEach { File(dir, it).delete() }
                file.path
            }.getOrNull()
        }
        if (BuildConfig.DEBUG) {
            Log.d(
                TAG,
                "appIcons: ${apps.size} requested, ${apps.size - misses} cached, " +
                    "$misses rendered in ${SystemClock.elapsedRealtime() - started} ms",
            )
        }
        return paths
    }

    /** Draws [drawable] at [ICON_SIZE_PX] and writes it to [target] atomically. */
    private fun renderIcon(drawable: Drawable, target: File) {
        val size = ICON_SIZE_PX
        val bitmap = if (drawable is BitmapDrawable && drawable.bitmap != null) {
            Bitmap.createScaledBitmap(drawable.bitmap, size, size, true)
        } else {
            val bmp = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888)
            val canvas = Canvas(bmp)
            drawable.setBounds(0, 0, size, size)
            drawable.draw(canvas)
            bmp
        }
        // A reader must never see a half-written PNG under the final name.
        val partial = File(target.parentFile, "${target.name}.part")
        FileOutputStream(partial).use { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }
        if (!partial.renameTo(target)) {
            partial.delete()
            error("could not move icon into place for ${target.name}")
        }
    }

    // --- Permissions --------------------------------------------------------

    private fun permissionStates(): Map<String, Any?> = mapOf(
        "usageAccess" to hasUsageAccess(),
        "overlay" to hasOverlay(),
        "notifications" to hasNotifications(),
        "notificationAccess" to hasNotificationAccess(),
        "screenGuardAccess" to hasScreenGuardAccess(),
        "batteryExempt" to isBatteryExempt(),
        "serviceRunning" to OpenLockMonitorService.state.isRunning,
    )

    /** Whether OpenLock holds notification-listener access (required to hide
     *  locked apps' notification content). */
    private fun hasNotificationAccess(): Boolean {
        val flat = Settings.Secure.getString(
            activity.contentResolver,
            "enabled_notification_listeners",
        ) ?: return false
        val me = activity.packageName
        return flat.split(':').any { it.startsWith("$me/") }
    }

    /** Whether OpenLock's uninstall-guard accessibility service is enabled
     *  (required for the guard to recognise OpenLock's own screens). */
    private fun hasScreenGuardAccess(): Boolean {
        val flat = Settings.Secure.getString(
            activity.contentResolver,
            Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES,
        ) ?: return false
        val me = ComponentName(activity, OpenLockGuardAccessibilityService::class.java)
        return flat.split(':').any { ComponentName.unflattenFromString(it) == me }
    }

    private fun hasUsageAccess(): Boolean {
        return try {
            val appOps = activity.getSystemService(Context.APP_OPS_SERVICE) as AppOpsManager
            val mode = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                appOps.unsafeCheckOpNoThrow(
                    AppOpsManager.OPSTR_GET_USAGE_STATS,
                    Process.myUid(),
                    activity.packageName,
                )
            } else {
                @Suppress("DEPRECATION")
                appOps.checkOpNoThrow(
                    AppOpsManager.OPSTR_GET_USAGE_STATS,
                    Process.myUid(),
                    activity.packageName,
                )
            }
            mode == AppOpsManager.MODE_ALLOWED
        } catch (e: Exception) {
            false
        }
    }

    private fun hasOverlay(): Boolean = Settings.canDrawOverlays(activity)

    private fun hasNotifications(): Boolean =
        NotificationManagerCompat.from(activity).areNotificationsEnabled()

    private fun isBatteryExempt(): Boolean {
        return try {
            val pm = activity.getSystemService(Context.POWER_SERVICE) as android.os.PowerManager
            pm.isIgnoringBatteryOptimizations(activity.packageName)
        } catch (e: Exception) {
            false
        }
    }

    private fun requestBatteryExemption() {
        val intent = Intent(
            Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS,
            Uri.parse("package:${activity.packageName}"),
        )
        launch(intent)
    }

    private fun requestNotifications() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            ActivityCompat.requestPermissions(
                activity,
                arrayOf(android.Manifest.permission.POST_NOTIFICATIONS),
                REQ_NOTIFICATIONS,
            )
        } else {
            val intent = Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS)
                .putExtra(Settings.EXTRA_APP_PACKAGE, activity.packageName)
            launch(intent)
        }
    }

    // --- Service control ----------------------------------------------------

    /** Replies once the service runs, so the state read next is true. */
    private fun startService(result: MethodChannel.Result) {
        val intent = Intent(activity, OpenLockMonitorService::class.java)
        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                activity.startForegroundService(intent)
            } else {
                activity.startService(intent)
            }
        } catch (e: Exception) {
            result.error("native_error", e.message, null)
            return
        }
        OpenLockMonitorService.state.whenRunning(true) { result.success(null) }
    }

    private fun stopService(result: MethodChannel.Result) {
        activity.stopService(Intent(activity, OpenLockMonitorService::class.java))
        LockSession.relock.forgetUnlocks()
        OpenLockMonitorService.state.whenRunning(false) { result.success(null) }
    }

    // --- Device admin (uninstall protection) --------------------------------

    private fun adminComponent(): ComponentName =
        ComponentName(activity, OpenLockDeviceAdminReceiver::class.java)

    private fun devicePolicyManager(): DevicePolicyManager =
        activity.getSystemService(Context.DEVICE_POLICY_SERVICE) as DevicePolicyManager

    private fun isDeviceAdminActive(): Boolean =
        runCatching { devicePolicyManager().isAdminActive(adminComponent()) }
            .getOrDefault(false)

    private fun requestDeviceAdmin() {
        val intent = Intent(DevicePolicyManager.ACTION_ADD_DEVICE_ADMIN).apply {
            putExtra(DevicePolicyManager.EXTRA_DEVICE_ADMIN, adminComponent())
            putExtra(
                DevicePolicyManager.EXTRA_ADD_EXPLANATION,
                "OpenLock uses device administrator access only to block itself " +
                    "from being uninstalled while protection is on. It never " +
                    "manages, locks, or wipes your device.",
            )
        }
        // Settings' DeviceAdminAdd closes at once when started as a new task
        // ("Cannot start ADD_DEVICE_ADMIN as a new task"), so it is started
        // from this activity; the Settings screen re-reads the admin state on
        // resume.
        runCatching { activity.startActivityForResult(intent, REQ_DEVICE_ADMIN) }
            .onSuccess { admitOwnerToSettings() }
    }

    private fun deactivateDeviceAdmin() {
        runCatching { devicePolicyManager().removeActiveAdmin(adminComponent()) }
    }

    private fun launch(intent: Intent) {
        intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        runCatching { activity.startActivity(intent) }.onSuccess { admitOwnerToSettings() }
    }

    /**
     * Only the unlocked app asks for these screens, so the owner is not asked
     * for the PIN again on the Settings page it sent them to.
     */
    private fun admitOwnerToSettings() {
        LockSession.relock.unlocked(UninstallGuard.SETTINGS_PACKAGE)
    }

    companion object {
        private const val CHANNEL = "openlock/enforcement"
        private const val TAG = "OpenLockPerf"
        private const val ICON_DIR = "app_icons"

        /** 40 dp at up to ~3.6x density, the largest the app list draws. */
        private const val ICON_SIZE_PX = 144
        private const val REQ_NOTIFICATIONS = 9021
        private const val REQ_DEVICE_ADMIN = 9022
    }
}
