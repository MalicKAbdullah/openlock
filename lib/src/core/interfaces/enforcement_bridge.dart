import 'dart:typed_data';

/// What locking an app could cost the user, read from the platform: the
/// kinds of app the phone cannot be used without.
enum LockoutRisk {
  /// An installed home screen: the lock would cover it on every visit.
  homeScreen,

  /// The default phone app, which shows incoming calls.
  phone,

  /// The Settings app, the way to undo OpenLock's own permissions.
  settings;

  /// What makes the app one the phone cannot do without.
  String get description => switch (this) {
        homeScreen => 'It is your home screen.',
        phone => 'It is your phone app, which shows incoming calls.',
        settings => 'It is the Settings app, where you manage this phone.',
      };
}

/// An app installed on the device, as reported by the native PackageManager
/// query. Metadata only: the icon is fetched separately, per visible row,
/// through [IEnforcementBridge.getAppIcons].
final class InstalledApp {
  InstalledApp({
    required this.packageName,
    required this.label,
    required this.versionCode,
    this.lockoutRisk,
  })  : labelKey = label.toLowerCase(),
        packageKey = packageName.toLowerCase();

  final String packageName;
  final String label;

  /// Set when locking this app could leave the user unable to use the phone.
  final LockoutRisk? lockoutRisk;

  /// The installed build; it keys the cached icon, so an update re-renders it.
  final int versionCode;

  /// [label] and [packageName] lower-cased once, for case-insensitive sorting
  /// and search without lower-casing inside every comparison.
  final String labelKey;
  final String packageKey;
}

/// Snapshot of the special-access permissions the enforcement service needs.
final class PermissionStates {
  const PermissionStates({
    required this.usageAccess,
    required this.overlay,
    required this.notifications,
    required this.notificationAccess,
    required this.screenGuardAccess,
    required this.batteryExempt,
    required this.serviceRunning,
    this.lending = false,
  });

  const PermissionStates.unknown()
      : usageAccess = false,
        overlay = false,
        notifications = false,
        notificationAccess = false,
        screenGuardAccess = false,
        batteryExempt = false,
        serviceRunning = false,
        lending = false;

  final bool usageAccess;
  final bool overlay;
  final bool notifications;

  /// Notification-listener access, required to hide locked apps' notification
  /// content. Separate from [notifications] (the POST_NOTIFICATIONS runtime
  /// grant for OpenLock's own notices).
  final bool notificationAccess;

  /// OpenLock's uninstall-guard accessibility service is enabled, letting the
  /// "Prevent uninstall" guard recognise OpenLock's own App info, uninstall,
  /// and device-admin screens.
  final bool screenGuardAccess;
  final bool batteryExempt;
  final bool serviceRunning;

  /// Lend mode is on, which the monitor enforces with nothing else locked.
  final bool lending;

  /// The two permissions without which cross-app locking cannot work at all.
  bool get canEnforce => usageAccess && overlay;

  /// Everything granted and the monitor actually running.
  bool get protectionActive => canEnforce && serviceRunning;

  PermissionStates copyWith({
    bool? usageAccess,
    bool? overlay,
    bool? notifications,
    bool? notificationAccess,
    bool? screenGuardAccess,
    bool? batteryExempt,
    bool? serviceRunning,
    bool? lending,
  }) =>
      PermissionStates(
        usageAccess: usageAccess ?? this.usageAccess,
        overlay: overlay ?? this.overlay,
        notifications: notifications ?? this.notifications,
        notificationAccess: notificationAccess ?? this.notificationAccess,
        screenGuardAccess: screenGuardAccess ?? this.screenGuardAccess,
        batteryExempt: batteryExempt ?? this.batteryExempt,
        serviceRunning: serviceRunning ?? this.serviceRunning,
        lending: lending ?? this.lending,
      );
}

/// A recorded intruder event: a failed-unlock burst against a locked app,
/// optionally with a silently captured front-camera photo.
final class IntruderRecord {
  const IntruderRecord({
    required this.id,
    required this.packageName,
    required this.timestamp,
    this.hasPhoto = false,
  });

  factory IntruderRecord.fromMap(Map<Object?, Object?> map) => IntruderRecord(
        id: map['id'] as String? ?? '',
        packageName: map['package'] as String? ?? '',
        timestamp: DateTime.fromMillisecondsSinceEpoch(
          (map['timestamp'] as num?)?.toInt() ?? 0,
        ),
        hasPhoto: map['hasPhoto']! as bool,
      );

  final String id;
  final String packageName;
  final DateTime timestamp;
  final bool hasPhoto;
}

/// The bridge to the native enforcement layer (`openlock/enforcement`
/// MethodChannel). Every platform interaction goes through this interface so
/// the whole Flutter app is testable with an in-memory fake — no platform
/// channels in tests.
abstract interface class IEnforcementBridge {
  /// Fires when OpenLock has been left. A system screen it opened itself does
  /// not count, unless the phone's screen turns off there.
  Stream<void> get left;

  /// Fires when the platform has locked newly installed apps.
  Stream<void> get newAppLocks;

  /// Looks for new installs, then returns those locked by the platform and not
  /// yet acknowledged.
  Future<List<String>> newlyLockedApps();

  /// [packages] are now part of the pushed config.
  Future<void> acknowledgeNewlyLocked(List<String> packages);

  /// Whether both encrypted stores open. [appSecretsRead] says the app's own
  /// one already has, so only the enforcement store needs checking.
  Future<bool> storesReadable({required bool appSecretsRead});

  /// Deletes the stores that cannot be opened.
  Future<void> resetUnreadableStores();

  /// Writes the enforcement subset of the config into the native
  /// EncryptedSharedPreferences the monitor service reads.
  Future<void> pushConfig(Map<String, dynamic> config);

  /// The apps with a launcher icon (excluding OpenLock) for the app picker,
  /// without icons.
  Future<List<InstalledApp>> getInstalledApps();

  /// The apps that have a screen but no launcher icon, such as Package
  /// Installer or Wallpaper & style (excluding OpenLock), without icons.
  Future<List<InstalledApp>> getAppsWithoutLauncher();

  /// Paths of launcher-icon PNGs for [apps], keyed by package name; null for
  /// a package that has no loadable icon. Native renders an icon into its
  /// disk cache the first time a version is requested.
  Future<Map<String, String?>> getAppIcons(List<InstalledApp> apps);

  Future<PermissionStates> getPermissionStates();

  Future<void> requestUsageAccess();
  Future<void> requestOverlayPermission();
  Future<void> requestBatteryExemption();
  Future<void> requestNotificationPermission();

  /// Opens the system "Notification access" screen so the user can grant
  /// OpenLock's NotificationListenerService (needed to hide locked apps'
  /// notification content). The grant is read back via [getPermissionStates].
  Future<void> requestNotificationAccess();

  /// Opens the system Accessibility settings so the user can enable OpenLock's
  /// uninstall-guard service. The grant is read back via
  /// [getPermissionStates].
  Future<void> requestScreenGuardAccess();

  Future<bool> isServiceRunning();

  /// Completes once the monitor is running.
  Future<void> startService();

  /// Completes once the monitor has stopped.
  Future<void> stopService();

  /// Whether OpenLock is currently an active device administrator. While it is,
  /// Android blocks the app from being uninstalled until admin is deactivated.
  Future<bool> isDeviceAdminActive();

  /// Launches the system "activate device admin" dialog. The user must confirm;
  /// the resulting state is read back via [isDeviceAdminActive].
  Future<void> requestDeviceAdmin();

  /// Programmatically deactivates device admin (lifting uninstall protection).
  /// Callers MUST have re-authenticated the user in-app first.
  Future<void> deactivateDeviceAdmin();

  /// Fires when the platform has written an intruder log entry.
  Stream<void> get intruderChanges;

  Future<List<IntruderRecord>> getIntruderRecords();

  /// The decrypted JPEG of the entry [id], which has a photo.
  Future<Uint8List> getIntruderPhoto(String id);
  Future<void> deleteIntruderRecord(String id);
  Future<void> clearIntruderRecords();
}
