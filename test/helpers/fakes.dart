import 'dart:async';
import 'dart:typed_data';

import 'package:core_storage/core_storage.dart';
import 'package:openlock/src/core/clock.dart';
import 'package:openlock/src/core/interfaces/biometric_auth.dart';
import 'package:openlock/src/core/interfaces/config_file_store.dart';
import 'package:openlock/src/core/interfaces/enforcement_bridge.dart';
import 'package:openlock/src/core/interfaces/key_derivation.dart';

/// In-memory secure storage.
final class FakeSecureStorage implements ISecureStorage {
  final Map<String, String> _data = {};

  @override
  Future<void> write({required String key, required String value}) async =>
      _data[key] = value;

  @override
  Future<String?> read({required String key}) async => _data[key];

  @override
  Future<void> delete({required String key}) async => _data.remove(key);

  @override
  Future<void> deleteAll() async => _data.clear();

  @override
  Future<Map<String, String>> readAll() async => Map.of(_data);
}

/// A controllable clock.
final class FakeClock implements Clock {
  FakeClock(this._now);

  DateTime _now;

  void setTime(DateTime value) => _now = value;

  void advance(Duration by) => _now = _now.add(by);

  @override
  DateTime now() => _now;
}

/// Deterministic, passphrase-sensitive key derivation — fast enough for tests
/// (no Argon2id) while still failing loudly on the wrong passphrase.
final class FakeKeyDerivation implements IKeyDerivation {
  const FakeKeyDerivation();

  @override
  Future<Uint8List> deriveKey({
    required String passphrase,
    required Uint8List salt,
  }) async {
    final combined = <int>[...passphrase.codeUnits, ...salt];
    final key = Uint8List(32);
    for (var i = 0; i < 32; i++) {
      key[i] = (combined[i % combined.length] ^ (i * 7)) & 0xff;
    }
    return key;
  }
}

/// In-memory config file store.
final class FakeConfigFileStore implements IConfigFileStore {
  Uint8List? _bytes;

  @override
  Future<Uint8List?> read() async => _bytes;

  @override
  Future<void> write(Uint8List bytes) async => _bytes = bytes;

  @override
  Future<void> delete() async => _bytes = null;
}

/// Configurable biometric authenticator.
final class FakeBiometricAuth implements IBiometricAuth {
  FakeBiometricAuth({this.available = true, this.willSucceed = true});

  bool available;
  bool willSucceed;

  /// How often [authenticate] was asked.
  int prompts = 0;

  @override
  Future<bool> isAvailable() async => available;

  @override
  Future<bool> authenticate({required String reason}) async {
    prompts++;
    return willSucceed;
  }

  @override
  Future<bool> confirmDeviceOwner({required String reason}) async =>
      willSucceed;
}

/// In-memory enforcement bridge capturing pushed configs.
final class FakeEnforcementBridge implements IEnforcementBridge {
  FakeEnforcementBridge({this.apps = const [], PermissionStates? permissions})
      : permissions = permissions ??
            const PermissionStates(
              usageAccess: true,
              overlay: true,
              notifications: true,
              notificationAccess: true,
              screenGuardAccess: true,
              batteryExempt: true,
              serviceRunning: true,
            );

  List<InstalledApp> apps;

  /// What [getAppsWithoutLauncher] returns.
  List<InstalledApp> appsWithoutLauncher = [];

  /// Icon file paths by package name; packages missing here have no icon.
  Map<String, String> iconPaths = {};

  /// The packages of each [getAppIcons] call, in order.
  final List<List<String>> iconRequests = [];
  PermissionStates permissions;
  Map<String, dynamic>? lastPushedConfig;
  final List<IntruderRecord> records = [];
  bool serviceRunning = false;
  bool deviceAdminActive = false;
  bool deviceAdminRequested = false;
  bool deviceAdminDeactivated = false;

  final StreamController<void> _left = StreamController.broadcast();

  /// The owner leaving OpenLock.
  void leave() => _left.add(null);

  @override
  Stream<void> get left => _left.stream;

  final StreamController<void> _newAppLocks = StreamController.broadcast();

  /// What the platform has locked on install and not had acknowledged.
  final Set<String> pendingNewLocks = {};

  /// The platform locking [package] as it is installed.
  void lockNewApp(String package) {
    pendingNewLocks.add(package);
    _newAppLocks.add(null);
  }

  @override
  Stream<void> get newAppLocks => _newAppLocks.stream;

  @override
  Future<List<String>> newlyLockedApps() async => pendingNewLocks.toList();

  @override
  Future<void> acknowledgeNewlyLocked(List<String> packages) async =>
      pendingNewLocks.removeAll(packages);

  /// Whether the encrypted stores open.
  bool storesOpen = true;
  final List<bool> storeChecks = [];
  int storeResets = 0;

  @override
  Future<bool> storesReadable({required bool appSecretsRead}) async {
    storeChecks.add(appSecretsRead);
    return storesOpen;
  }

  @override
  Future<void> resetUnreadableStores() async {
    storeResets++;
    storesOpen = true;
  }

  @override
  Future<void> pushConfig(Map<String, dynamic> config) async =>
      lastPushedConfig = config;

  /// When set, [getInstalledApps] waits for it, like a slow native query.
  Completer<void>? holdApps;

  @override
  Future<List<InstalledApp>> getInstalledApps() async {
    await holdApps?.future;
    return apps;
  }

  @override
  Future<List<InstalledApp>> getAppsWithoutLauncher() async =>
      appsWithoutLauncher;

  @override
  Future<Map<String, String?>> getAppIcons(List<InstalledApp> apps) async {
    iconRequests.add([for (final app in apps) app.packageName]);
    return {
      for (final app in apps) app.packageName: iconPaths[app.packageName]
    };
  }

  @override
  Future<PermissionStates> getPermissionStates() async => permissions;

  /// The system permission screens asked for, in order.
  final List<String> systemScreens = [];

  @override
  Future<void> requestUsageAccess() async => systemScreens.add('UsageAccess');

  @override
  Future<void> requestOverlayPermission() async =>
      systemScreens.add('OverlayPermission');

  @override
  Future<void> requestBatteryExemption() async =>
      systemScreens.add('BatteryExemption');

  @override
  Future<void> requestNotificationPermission() async =>
      systemScreens.add('NotificationPermission');

  @override
  Future<void> requestNotificationAccess() async =>
      systemScreens.add('NotificationAccess');

  @override
  Future<void> requestScreenGuardAccess() async =>
      systemScreens.add('ScreenGuardAccess');

  @override
  Future<bool> isServiceRunning() async => serviceRunning;

  /// When set, [startService] waits for it, like a service still starting.
  Completer<void>? holdStart;

  @override
  Future<void> startService() async {
    await holdStart?.future;
    serviceRunning = true;
    permissions = permissions.copyWith(serviceRunning: true);
  }

  @override
  Future<void> stopService() async => serviceRunning = false;

  @override
  Future<bool> isDeviceAdminActive() async => deviceAdminActive;

  @override
  Future<void> requestDeviceAdmin() async => deviceAdminRequested = true;

  @override
  Future<void> deactivateDeviceAdmin() async {
    deviceAdminDeactivated = true;
    deviceAdminActive = false;
  }

  final StreamController<void> _intruders = StreamController.broadcast();

  @override
  Stream<void> get intruderChanges => _intruders.stream;

  /// The platform writes a log entry.
  void recordIntruder(IntruderRecord record) {
    records.add(record);
    _intruders.add(null);
  }

  @override
  Future<Uint8List> getIntruderPhoto(String id) async => photos[id]!;

  final Map<String, Uint8List> photos = {};

  @override
  Future<List<IntruderRecord>> getIntruderRecords() async => [...records];

  @override
  Future<void> deleteIntruderRecord(String id) async =>
      records.removeWhere((r) => r.id == id);

  @override
  Future<void> clearIntruderRecords() async => records.clear();
}
