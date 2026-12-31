import 'dart:convert';

import 'package:flutter/services.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:openlock/src/core/interfaces/enforcement_bridge.dart';
import 'package:openlock/src/core/services/method_channel_enforcement_bridge.dart';
import 'package:openlock/src/features/enforcement/models/lock_config.dart';
import 'package:openlock/src/features/enforcement/models/relock_policy.dart';
import 'package:openlock/src/features/schedules/models/lock_schedule.dart';

/// The Dart half of the contract with `EnforcementPlugin.kt`: method names,
/// argument keys and the shape of each reply.
void main() {
  TestWidgetsFlutterBinding.ensureInitialized();
  const channel = MethodChannel('openlock/enforcement');
  final messenger =
      TestDefaultBinaryMessengerBinding.instance.defaultBinaryMessenger;

  late List<MethodCall> calls;
  late Object? reply;
  late MethodChannelEnforcementBridge bridge;

  setUp(() {
    calls = [];
    reply = null;
    messenger.setMockMethodCallHandler(channel, (call) async {
      calls.add(call);
      return reply;
    });
    bridge = MethodChannelEnforcementBridge();
  });

  tearDown(() => messenger.setMockMethodCallHandler(channel, null));

  void expectCall(String method, [Object? arguments]) {
    expect(calls.single.method, method);
    expect(calls.single.arguments, arguments);
  }

  /// A call from the plugin into Dart.
  Future<ByteData?> fromNative(String method) async {
    ByteData? response;
    await messenger.handlePlatformMessage(
      channel.name,
      channel.codec.encodeMethodCall(MethodCall(method)),
      (data) => response = data,
    );
    return response;
  }

  test('pushConfig sends a JSON string holding every key the monitor reads',
      () async {
    final config = LockConfig(
      lockedPackages: {'com.b', 'com.a'},
      lockNewApps: true,
      relock: const RelockPolicy(
        mode: RelockMode.afterTimeout,
        timeout: Duration(minutes: 15),
      ),
      randomizeKeypad: true,
      intruderCaptureEnabled: true,
      intruderThreshold: 5,
      fakeCoverEnabled: true,
      preventUninstall: true,
      hideNotifications: true,
      notificationOverrides: {'com.a': false},
      schedules: [
        LockSchedule(
          id: 's1',
          name: 'Night',
          packages: {'com.c'},
          weekdays: {7, 1},
          startMinutes: 1320,
          endMinutes: 360,
          enabled: false,
        ),
      ],
    );

    await bridge.pushConfig(
      config.toNativeMap(
        pinHash: 'hash',
        pinSalt: 'salt',
        biometricEnabled: true,
      ),
    );

    expect(calls.single.method, 'pushConfig');
    final arguments = calls.single.arguments as Map;
    expect(arguments.keys, ['config']);
    expect(jsonDecode(arguments['config'] as String), {
      'lockedPackages': ['com.a', 'com.b'],
      'lockNewApps': true,
      'relockMode': 'afterTimeout',
      'relockTimeoutMinutes': 15,
      'randomizeKeypad': true,
      'intruderCaptureEnabled': true,
      'intruderThreshold': 5,
      'fakeCoverEnabled': true,
      'preventUninstall': true,
      'hideNotifications': true,
      'notificationOverrides': {'com.a': false},
      'biometricEnabled': true,
      'schedules': [
        {
          'id': 's1',
          'name': 'Night',
          'packages': ['com.c'],
          'weekdays': [1, 7],
          'startMinutes': 1320,
          'endMinutes': 360,
          'enabled': false,
        },
      ],
      'pinHash': 'hash',
      'pinSalt': 'salt',
      'pinIterations': 120000,
    });
  });

  test('the relock modes are sent under the names the monitor matches', () {
    expect(
      [for (final mode in RelockMode.values) mode.storageValue],
      ['immediately', 'afterTimeout', 'onScreenOff'],
    );
  });

  for (final (method, call) in [
    ('getInstalledApps', (IEnforcementBridge b) => b.getInstalledApps()),
    (
      'getAppsWithoutLauncher',
      (IEnforcementBridge b) => b.getAppsWithoutLauncher(),
    ),
  ]) {
    test('$method decodes each app and its lockout risk', () async {
      Map<String, Object?> app(String name, int version, String? risk) => {
            'packageName': 'com.$name',
            'label': name,
            'versionCode': version,
            'lockoutRisk': risk,
          };
      reply = [
        app('Home', 1, 'home'),
        app('Phone', 2, 'phone'),
        app('Settings', 3, 'settings'),
        app('Chat', 5000000000, null),
      ];

      final apps = await call(bridge);

      expectCall(method);
      expect([
        for (final a in apps)
          (a.packageName, a.label, a.versionCode, a.lockoutRisk),
      ], [
        ('com.Home', 'Home', 1, LockoutRisk.homeScreen),
        ('com.Phone', 'Phone', 2, LockoutRisk.phone),
        ('com.Settings', 'Settings', 3, LockoutRisk.settings),
        ('com.Chat', 'Chat', 5000000000, null),
      ]);
    });
  }

  test('getAppIcons sends package and version, and returns paths or null',
      () async {
    reply = {'com.a': '/cache/com.a@4.png', 'com.b': null};

    final paths = await bridge.getAppIcons([
      InstalledApp(packageName: 'com.a', label: 'A', versionCode: 4),
      InstalledApp(packageName: 'com.b', label: 'B', versionCode: 9),
    ]);

    expectCall('getAppIcons', {
      'apps': [
        {'packageName': 'com.a', 'versionCode': 4},
        {'packageName': 'com.b', 'versionCode': 9},
      ],
    });
    expect(paths, {'com.a': '/cache/com.a@4.png', 'com.b': null});
  });

  test('getPermissionStates decodes each grant into its own field', () async {
    const keys = [
      'usageAccess',
      'overlay',
      'notifications',
      'notificationAccess',
      'screenGuardAccess',
      'batteryExempt',
      'serviceRunning',
    ];
    for (final granted in keys) {
      reply = {for (final key in keys) key: key == granted};

      final s = await bridge.getPermissionStates();

      expect(
        [
          s.usageAccess,
          s.overlay,
          s.notifications,
          s.notificationAccess,
          s.screenGuardAccess,
          s.batteryExempt,
          s.serviceRunning,
        ],
        [for (final key in keys) key == granted],
        reason: granted,
      );
    }
    expect(calls.map((c) => c.method).toSet(), {'getPermissionStates'});
  });

  for (final (method, call) in [
    ('requestUsageAccess', (IEnforcementBridge b) => b.requestUsageAccess()),
    (
      'requestOverlayPermission',
      (IEnforcementBridge b) => b.requestOverlayPermission(),
    ),
    (
      'requestBatteryExemption',
      (IEnforcementBridge b) => b.requestBatteryExemption(),
    ),
    (
      'requestNotificationPermission',
      (IEnforcementBridge b) => b.requestNotificationPermission(),
    ),
    (
      'requestNotificationAccess',
      (IEnforcementBridge b) => b.requestNotificationAccess(),
    ),
    (
      'requestScreenGuardAccess',
      (IEnforcementBridge b) => b.requestScreenGuardAccess(),
    ),
    ('startService', (IEnforcementBridge b) => b.startService()),
    ('stopService', (IEnforcementBridge b) => b.stopService()),
    ('requestDeviceAdmin', (IEnforcementBridge b) => b.requestDeviceAdmin()),
    (
      'deactivateDeviceAdmin',
      (IEnforcementBridge b) => b.deactivateDeviceAdmin(),
    ),
    (
      'clearIntruderRecords',
      (IEnforcementBridge b) => b.clearIntruderRecords(),
    ),
    (
      'resetUnreadableStores',
      (IEnforcementBridge b) => b.resetUnreadableStores(),
    ),
  ]) {
    test('$method calls the plugin method of that name', () async {
      await call(bridge);
      expectCall(method);
    });
  }

  for (final (method, call) in [
    ('isServiceRunning', (IEnforcementBridge b) => b.isServiceRunning()),
    ('isDeviceAdminActive', (IEnforcementBridge b) => b.isDeviceAdminActive()),
  ]) {
    test('$method returns what the plugin answers', () async {
      for (final answer in [true, false]) {
        reply = answer;
        expect(await call(bridge), answer);
      }
      expect(calls.map((c) => c.method).toSet(), {method});
    });
  }

  test('storesReadable says whether the app secrets were already read',
      () async {
    reply = false;
    expect(await bridge.storesReadable(appSecretsRead: true), isFalse);
    expectCall('storesReadable', {'appSecretsRead': true});
  });

  test('newlyLockedApps returns the packages the plugin lists', () async {
    reply = ['com.a', 'com.b'];
    expect(await bridge.newlyLockedApps(), ['com.a', 'com.b']);
    expectCall('newlyLockedApps');
  });

  test('acknowledgeNewlyLocked sends the packages', () async {
    await bridge.acknowledgeNewlyLocked(['com.a']);
    expectCall('acknowledgeNewlyLocked', {
      'packages': ['com.a'],
    });
  });

  test('getIntruderRecords decodes the log, newest first', () async {
    reply = [
      {'id': 'old', 'package': 'com.a', 'timestamp': 1000, 'hasPhoto': false},
      {'id': 'new', 'package': 'com.b', 'timestamp': 2000, 'hasPhoto': true},
    ];

    final records = await bridge.getIntruderRecords();

    expectCall('getIntruderRecords');
    expect([
      for (final r in records)
        (r.id, r.packageName, r.timestamp.millisecondsSinceEpoch, r.hasPhoto),
    ], [
      ('new', 'com.b', 2000, true),
      ('old', 'com.a', 1000, false),
    ]);
  });

  test('getIntruderPhoto sends the entry id and returns the bytes', () async {
    reply = Uint8List.fromList([255, 216, 255]);
    expect(await bridge.getIntruderPhoto('e1'), [255, 216, 255]);
    expectCall('getIntruderPhoto', {'id': 'e1'});
  });

  test('deleteIntruderRecord sends the entry id', () async {
    await bridge.deleteIntruderRecord('e1');
    expectCall('deleteIntruderRecord', {'id': 'e1'});
  });

  test('a native failure reaches the caller', () async {
    messenger.setMockMethodCallHandler(
      channel,
      (_) async => throw PlatformException(code: 'native_error'),
    );
    await expectLater(
      bridge.pushConfig(const {}),
      throwsA(isA<PlatformException>()),
    );
  });

  test('the plugin reporting new locks fires newAppLocks only', () async {
    var locks = 0;
    var intruders = 0;
    bridge.newAppLocks.listen((_) => locks++);
    bridge.intruderChanges.listen((_) => intruders++);

    await fromNative('newAppsLocked');
    await pumpEventQueue();

    expect((locks, intruders), (1, 0));
  });

  test('the plugin reporting an intruder fires intruderChanges only', () async {
    var locks = 0;
    var intruders = 0;
    bridge.newAppLocks.listen((_) => locks++);
    bridge.intruderChanges.listen((_) => intruders++);

    await fromNative('intrudersChanged');
    await pumpEventQueue();

    expect((locks, intruders), (0, 1));
  });
}
