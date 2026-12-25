import 'dart:io';
import 'dart:typed_data';

import 'package:core_crypto/core_crypto.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:openlock/src/core/interfaces/config_file_store.dart';
import 'package:openlock/src/core/storage_keys.dart';
import 'package:openlock/src/features/enforcement/models/lock_config.dart';
import 'package:openlock/src/features/enforcement/models/relock_policy.dart';
import 'package:openlock/src/features/enforcement/services/config_repository.dart';

import 'helpers/fakes.dart';

void main() {
  late ConfigRepository repo;
  late FakeSecureStorage storage;
  late FakeConfigFileStore fileStore;

  setUp(() {
    storage = FakeSecureStorage();
    fileStore = FakeConfigFileStore();
    repo = ConfigRepository(
      storage: storage,
      cipher: const CipherService(),
      fileStore: fileStore,
    );
  });

  Future<LockConfig> read(ConfigRepository from) async =>
      (await from.load() as ReadableConfig).config;

  test('before any save there is no config yet', () async {
    expect(await repo.load(), isA<NoStoredConfig>());
  });

  test('save then load round-trips through encryption at rest', () async {
    const original = LockConfig(
      lockedPackages: {'com.social'},
      relock: RelockPolicy(mode: RelockMode.afterTimeout),
      intruderThreshold: 7,
    );
    await repo.save(original);

    // A fresh repository (same fakes) proves it reads from the encrypted blob.
    final reopened = ConfigRepository(
      storage: storage,
      cipher: const CipherService(),
      fileStore: fileStore,
    );
    final restored = await read(reopened);
    expect(restored.lockedPackages, {'com.social'});
    expect(restored.relock.mode, RelockMode.afterTimeout);
    expect(restored.intruderThreshold, 7);
  });

  test('persisted bytes are not plaintext', () async {
    await repo.save(const LockConfig(lockedPackages: {'com.secret.app'}));
    final bytes = await fileStore.read();
    final asString = String.fromCharCodes(bytes!);
    expect(asString.contains('com.secret.app'), isFalse);
  });

  test('saving never creates a key for a config that has lost its own',
      () async {
    await repo.save(const LockConfig(lockedPackages: {'com.social'}));
    final stored = await fileStore.read();
    await storage.delete(key: OpenLockKeys.configKey);

    await expectLater(
      repo.save(LockConfig.empty),
      throwsA(isA<ConfigKeyMissing>()),
    );
    expect(await storage.read(key: OpenLockKeys.configKey), isNull);
    expect(await fileStore.read(), stored);
  });

  test('saves made together share one key, and the last one wins', () async {
    await Future.wait([
      repo.save(const LockConfig(lockedPackages: {'com.a'})),
      repo.save(const LockConfig(lockedPackages: {'com.b'})),
    ]);
    expect((await read(repo)).lockedPackages, {'com.b'});
  });

  test('an unreadable config is replaced only on request', () async {
    await fileStore.write(Uint8List.fromList([1, 2, 3]));
    expect(await repo.load(), isA<UnreadableConfig>());

    await repo.replaceUnreadable(
      const LockConfig(lockedPackages: {'com.restored'}),
    );
    expect((await read(repo)).lockedPackages, {'com.restored'});
  });

  group('the file on disk', () {
    late Directory dir;
    late DocumentsConfigFileStore disk;

    setUp(() {
      dir = Directory.systemTemp.createTempSync('openlock');
      disk = DocumentsConfigFileStore(directory: () async => dir);
    });
    tearDown(() => dir.deleteSync(recursive: true));

    File file(String name) => File('${dir.path}/$name');

    test('is replaced as a whole', () async {
      await disk.write(Uint8List.fromList([1]));
      // What a write cut off part way leaves behind.
      file('openlock_config.bin.part').writeAsBytesSync([9, 9]);
      expect(await disk.read(), [1]);

      await disk.write(Uint8List.fromList([2, 3]));
      expect(await disk.read(), [2, 3]);
      expect(dir.listSync(), hasLength(1));
    });
  });
}
