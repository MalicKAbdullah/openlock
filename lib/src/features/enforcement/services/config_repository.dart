import 'dart:convert';
import 'dart:typed_data';

import 'package:core_crypto/core_crypto.dart';
import 'package:core_storage/core_storage.dart';
import 'package:openlock/src/core/interfaces/config_file_store.dart';
import 'package:openlock/src/core/storage_keys.dart';
import 'package:openlock/src/features/enforcement/models/lock_config.dart';

/// What [ConfigRepository.load] found on the phone.
sealed class StoredConfig {
  const StoredConfig();
}

/// Nothing has been saved yet.
final class NoStoredConfig extends StoredConfig {
  const NoStoredConfig();
}

final class ReadableConfig extends StoredConfig {
  const ReadableConfig(this.config);

  final LockConfig config;
}

/// A config is stored but cannot be read. It stays untouched until the user
/// chooses what replaces it.
final class UnreadableConfig extends StoredConfig implements Exception {
  const UnreadableConfig(this.cause);

  final Object cause;

  @override
  String toString() => 'UnreadableConfig($cause)';
}

/// The stored config has no key to open it.
final class ConfigKeyMissing implements Exception {
  const ConfigKeyMissing();

  @override
  String toString() => 'ConfigKeyMissing';
}

/// Loads and persists the [LockConfig] encrypted at rest.
///
/// The config JSON is encrypted with AES-256-GCM under a random 256-bit key
/// held in platform secure storage (EncryptedSharedPreferences / Keychain).
/// The key never derives from the PIN, so config survives a PIN change and
/// stays readable while the app runs. A key is created only when no config is
/// stored: a stored config whose key is missing may still be opened by that
/// key later, so nothing may take its place.
final class ConfigRepository {
  ConfigRepository({
    required ISecureStorage storage,
    required CipherService cipher,
    required IConfigFileStore fileStore,
  })  : _storage = storage,
        _cipher = cipher,
        _fileStore = fileStore;

  final ISecureStorage _storage;
  final CipherService _cipher;
  final IConfigFileStore _fileStore;

  /// Writes run one at a time, so two cannot each create a key.
  Future<void> _lastWrite = Future.value();

  Future<StoredConfig> load() async {
    try {
      final bytes = await _fileStore.read();
      if (bytes == null) return const NoStoredConfig();
      final key = await _storedKey();
      if (key == null) return const UnreadableConfig(ConfigKeyMissing());
      final plaintext = await _cipher.decrypt(
        payload: EncryptedPayload.fromBytes(bytes),
        keyBytes: key,
      );
      return ReadableConfig(
        LockConfig.fromJson(jsonDecode(plaintext) as Map<String, dynamic>),
      );
    } catch (cause) {
      // Whatever stopped the read (I/O, key store, tag, format), the answer is
      // the same: the stored config is there and must be left alone.
      return UnreadableConfig(cause);
    }
  }

  Future<void> save(LockConfig config) => _inTurn(() async {
        var key = await _storedKey();
        if (key != null) return _write(config, key);
        if (await _fileStore.read() != null) throw const ConfigKeyMissing();
        key = await _cipher.generateSalt(); // 32 secure-random bytes
        await _storeKey(key);
        await _write(config, key);
      });

  /// Overwrites an [UnreadableConfig], on the user's explicit choice, under a
  /// new key. The file is written first: if this is interrupted the config is
  /// still unreadable, never absent.
  Future<void> replaceUnreadable(LockConfig config) => _inTurn(() async {
        final key = await _cipher.generateSalt();
        await _write(config, key);
        await _storeKey(key);
      });

  Future<void> _inTurn(Future<void> Function() write) {
    final done = _lastWrite.then((_) => write());
    // The caller gets the failure; the next write still runs.
    _lastWrite = done.catchError((_) {});
    return done;
  }

  Future<Uint8List?> _storedKey() async {
    final stored = await _storage.read(key: OpenLockKeys.configKey);
    return stored == null ? null : base64Decode(stored);
  }

  Future<void> _storeKey(Uint8List key) => _storage.write(
        key: OpenLockKeys.configKey,
        value: base64Encode(key),
      );

  Future<void> _write(LockConfig config, Uint8List key) async {
    final payload = await _cipher.encrypt(
      plaintext: jsonEncode(config.toJson()),
      keyBytes: key,
      salt: await _cipher.generateSalt(),
    );
    await _fileStore.write(payload.toBytes());
  }
}
