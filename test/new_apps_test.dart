import 'dart:typed_data';

import 'package:flutter_riverpod/flutter_riverpod.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:openlock/src/core/di.dart';
import 'package:openlock/src/core/storage_keys.dart';
import 'package:openlock/src/features/enforcement/models/lock_config.dart';
import 'package:openlock/src/features/enforcement/providers/config_providers.dart';
import 'package:openlock/src/features/enforcement/services/config_repository.dart';

import 'helpers/fakes.dart';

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

  Future<void> settle() => Future<void>.delayed(
        const Duration(milliseconds: 100),
      );

  Future<LockConfig> stored(ProviderContainer from) async =>
      (await from.read(configRepositoryProvider).load() as ReadableConfig)
          .config;

  test('apps locked while OpenLock was not running join the config', () async {
    bridge.pendingNewLocks.add('com.new');
    final container = start();
    await container.read(configControllerProvider.notifier).syncWithPlatform();

    expect(
      container.read(configControllerProvider).requireValue.lockedPackages,
      {'com.new'},
    );
    expect(bridge.lastPushedConfig!['lockedPackages'], ['com.new']);
    expect(bridge.pendingNewLocks, isEmpty);
    expect((await stored(container)).lockedPackages, {'com.new'});
  });

  test('one installed while the app is open joins beside its other locks',
      () async {
    final container = start();
    final controller = container.read(configControllerProvider.notifier);
    await container.read(configControllerProvider.future);
    await controller.setLockNewApps(true);
    await controller.toggleApp('com.old');
    expect(bridge.lastPushedConfig!['lockNewApps'], isTrue);

    bridge.lockNewApp('com.new');
    await controller.toggleApp('com.other');
    await settle();

    expect(
      container.read(configControllerProvider).requireValue.lockedPackages,
      {'com.old', 'com.new', 'com.other'},
    );
    expect((await stored(container)).lockedPackages, hasLength(3));
    expect(bridge.pendingNewLocks, isEmpty);
  });

  test('unreadable settings leave the platform holding the lock', () async {
    await files.write(Uint8List.fromList([1, 2, 3]));
    bridge.pendingNewLocks.add('com.new');
    final container = start();
    await container.read(configControllerProvider.notifier).syncWithPlatform();

    expect(bridge.pendingNewLocks, {'com.new'});
    expect(bridge.lastPushedConfig, isNull);
  });
}
