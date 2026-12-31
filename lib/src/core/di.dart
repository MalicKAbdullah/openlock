import 'package:core_crypto/core_crypto.dart';
import 'package:core_star/core_star.dart';
import 'package:core_storage/core_storage.dart';
import 'package:core_theme/core_theme.dart';
import 'package:core_update/core_update.dart';
import 'package:flutter_riverpod/flutter_riverpod.dart';
import 'package:flutter_secure_storage/flutter_secure_storage.dart';
import 'package:openlock/src/core/app_info.dart';
import 'package:openlock/src/core/clock.dart';
import 'package:openlock/src/core/interfaces/biometric_auth.dart';
import 'package:openlock/src/core/interfaces/config_file_store.dart';
import 'package:openlock/src/core/interfaces/enforcement_bridge.dart';
import 'package:openlock/src/core/interfaces/key_derivation.dart';
import 'package:openlock/src/core/interfaces/lend_bridge.dart';
import 'package:openlock/src/core/store_build.dart';
import 'package:openlock/src/core/services/method_channel_enforcement_bridge.dart';
import 'package:openlock/src/core/services/method_channel_lend_bridge.dart';
import 'package:openlock/src/features/auth/services/biometric_service.dart';
import 'package:openlock/src/features/auth/services/pin_auth_service.dart';
import 'package:openlock/src/features/auth/services/pin_hasher.dart';
import 'package:openlock/src/features/backup/services/backup_codec.dart';
import 'package:openlock/src/features/enforcement/services/config_repository.dart';

/// Composition root. Tests override the leaf providers (storage, file store,
/// clock, biometrics, enforcement bridge) with in-memory fakes — no platform
/// channels.
final clockProvider = Provider<Clock>((_) => const SystemClock());

/// The System/Light/Dark choice, loaded before `runApp` so the first frame
/// (the lock screen included) already has the right theme. `main` overrides
/// it with the loaded controller.
final appearanceProvider = Provider<AppearanceController>(
  (_) => throw UnimplementedError('appearanceProvider is overridden in main'),
);

final secureStorageProvider = Provider<ISecureStorage>(
  (_) => const SecureStorageImpl(FlutterSecureStorage()),
);

final cipherServiceProvider = Provider<CipherService>(
  (_) => const CipherService(),
);

final keyDerivationProvider = Provider<IKeyDerivation>(
  (_) => const Argon2KeyDerivation(KeyDerivationService()),
);

final pinHasherProvider = Provider<PinHasher>((_) => const PinHasher());

final configFileStoreProvider = Provider<IConfigFileStore>(
  (_) => const DocumentsConfigFileStore(),
);

final enforcementBridgeProvider = Provider<IEnforcementBridge>(
  (_) => MethodChannelEnforcementBridge(),
);

final lendBridgeProvider = Provider<ILendBridge>(
  (_) => MethodChannelLendBridge(),
);

final biometricAuthProvider = Provider<IBiometricAuth>(
  (_) => LocalAuthBiometric(),
);

final pinAuthServiceProvider = Provider<PinAuthService>(
  (ref) => PinAuthService(
    storage: ref.watch(secureStorageProvider),
    hasher: ref.watch(pinHasherProvider),
    keyDerivation: ref.watch(keyDerivationProvider),
    clock: ref.watch(clockProvider),
  ),
);

final biometricServiceProvider = Provider<BiometricService>(
  (ref) => BiometricService(
    storage: ref.watch(secureStorageProvider),
    biometric: ref.watch(biometricAuthProvider),
  ),
);

final configRepositoryProvider = Provider<ConfigRepository>(
  (ref) => ConfigRepository(
    storage: ref.watch(secureStorageProvider),
    cipher: ref.watch(cipherServiceProvider),
    fileStore: ref.watch(configFileStoreProvider),
  ),
);

final backupCodecProvider = Provider<BackupCodec>(
  (ref) => BackupCodec(
    keyDerivation: ref.watch(keyDerivationProvider),
    cipher: ref.watch(cipherServiceProvider),
    appVersion: () => ref.read(appVersionProvider.future),
    clock: ref.watch(clockProvider),
  ),
);

// -- In-app update (core_update) ------------------------------------------

/// Secure-storage key for the auto-check preference.
const String updateAutoCheckKey = 'openlock_update_autocheck';

final updateServiceProvider = Provider<IUpdateService>(
  (_) => GithubUpdateService(owner: AppInfo.owner, repo: AppInfo.repo),
);

/// Auto-check preference (persisted; on by default). Toggle in Settings.
final updateAutoCheckProvider = FutureProvider<bool>(
  (ref) async =>
      await ref.watch(secureStorageProvider).read(key: updateAutoCheckKey) !=
      'false',
);

/// The newer release found by the background check; null when there is none
/// or the check is off, skipped in store builds, or failed (a failed check
/// stays silent).
final updateCheckProvider = FutureProvider<UpdateInfo?>((ref) async {
  if (kStoreBuild) return null;
  if (!await ref.watch(updateAutoCheckProvider.future)) return null;
  return switch (await ref.watch(updateServiceProvider).check()) {
    UpdateAvailable(:final info) => info,
    UpToDate() || UpdateCheckFailed() => null,
  };
});

/// Session-only dismissal of the update banner.
final updateDismissedProvider = StateProvider<bool>((_) => false);

/// The quiet request for a GitHub star (core_star).
final starPromptProvider = Provider<StarPrompt>((ref) {
  final prompt = StarPrompt(
    const StarProject(
      appName: AppInfo.name,
      owner: AppInfo.owner,
      repo: AppInfo.repo,
    ),
  );
  ref.onDispose(prompt.dispose);
  return prompt;
});
