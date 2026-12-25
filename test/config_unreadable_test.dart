import 'dart:convert';
import 'dart:typed_data';

import 'package:flutter_riverpod/flutter_riverpod.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:openlock/src/core/di.dart';
import 'package:openlock/src/core/storage_keys.dart';
import 'package:openlock/src/features/enforcement/models/relock_policy.dart';
import 'package:openlock/src/features/enforcement/providers/config_providers.dart';

import 'helpers/fakes.dart';
import 'helpers/v1_15_0_config.dart';

void main() {
  late FakeSecureStorage storage;
  late FakeConfigFileStore files;
  late FakeEnforcementBridge bridge;

  setUp(() async {
    storage = FakeSecureStorage();
    files = FakeConfigFileStore();
    bridge = FakeEnforcementBridge();
    await storage.write(key: OpenLockKeys.pinHash, value: 'hash');
    await storage.write(key: OpenLockKeys.pinSalt, value: 'salt');
  });

  ProviderContainer start() {
    final container = ProviderContainer(
      overrides: [
        secureStorageProvider.overrideWithValue(storage),
        configFileStoreProvider.overrideWithValue(files),
        enforcementBridgeProvider.overrideWithValue(bridge),
        biometricAuthProvider.overrideWithValue(FakeBiometricAuth()),
      ],
    );
    addTearDown(container.dispose);
    return container;
  }

  /// What the app does on a launch and unlock, then an edit.
  Future<void> expectLeftAlone(Uint8List stored) async {
    final container = start();
    final controller = container.read(configControllerProvider.notifier);
    await container
        .read(configControllerProvider.future)
        .then<void>((_) {}, onError: (_) {});
    await controller.pushToNative();
    await expectLater(controller.toggleApp('com.new'), throwsA(anything));
    await expectLater(controller.setPreventUninstall(true), throwsA(anything));

    expect(container.read(configControllerProvider).hasError, isTrue);
    expect(bridge.lastPushedConfig, isNull);
    expect(await files.read(), stored);
  }

  Future<Uint8List> store(List<int> bytes, {String? key}) async {
    final stored = Uint8List.fromList(bytes);
    await files.write(stored);
    if (key != null) {
      await storage.write(key: OpenLockKeys.configKey, value: key);
    }
    return stored;
  }

  test('a missing key leaves the file alone and creates no key', () async {
    final stored = await store(base64Decode(v1150File));
    await expectLeftAlone(stored);
    expect(await storage.read(key: OpenLockKeys.configKey), isNull);
  });

  test('a corrupt file is left alone', () async {
    final bytes = base64Decode(v1150File);
    bytes[bytes.length - 1] ^= 1;
    await expectLeftAlone(await store(bytes, key: v1150Key));
  });

  test('a truncated file is left alone', () async {
    final bytes = base64Decode(v1150File);
    await expectLeftAlone(await store(bytes.sublist(0, 20), key: v1150Key));
  });

  test('an empty file is left alone', () async {
    await expectLeftAlone(await store(const [], key: v1150Key));
  });

  test('a file written by v1.15.0 loads and reaches the monitor', () async {
    await store(base64Decode(v1150File), key: v1150Key);
    final container = start();
    final config = await container.read(configControllerProvider.future);
    expect(config.lockedPackages, {'com.social', 'com.bank'});
    expect(config.relock.mode, RelockMode.afterTimeout);
    expect(config.hideNotifications, isTrue);
    expect(config.schedules.single.name, 'Work hours');
    await container.read(configControllerProvider.notifier).pushToNative();
    expect(bridge.lastPushedConfig!['lockedPackages'], [
      'com.bank',
      'com.social',
    ]);
  });
}
