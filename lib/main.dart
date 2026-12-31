import 'dart:async';

import 'package:core_storage/core_storage.dart';
import 'package:core_theme/core_theme.dart';
import 'package:flutter/material.dart';
import 'package:flutter_riverpod/flutter_riverpod.dart';
import 'package:flutter_secure_storage/flutter_secure_storage.dart';
import 'package:openlock/src/app.dart';
import 'package:openlock/src/core/di.dart';
import 'package:openlock/src/core/interfaces/biometric_auth.dart';
import 'package:openlock/src/core/interfaces/config_file_store.dart';
import 'package:openlock/src/core/interfaces/enforcement_bridge.dart';
import 'package:openlock/src/core/perf_log.dart';
import 'package:openlock/src/core/services/method_channel_enforcement_bridge.dart';
import 'package:openlock/src/features/apps/providers/apps_providers.dart';
import 'package:openlock/src/features/auth/providers/auth_providers.dart';
import 'package:openlock/src/features/enforcement/providers/config_providers.dart';
import 'package:openlock/src/features/intruder/providers/intruder_providers.dart';
import 'package:openlock/src/features/lend/providers/lend_providers.dart';
import 'package:openlock/src/features/stores/open_secure_storage.dart';
import 'package:openlock/src/features/stores/stores_unreadable_app.dart';

Future<void> main() async {
  PerfLog.mark('main');
  WidgetsFlutterBinding.ensureInitialized();
  await _start(MethodChannelEnforcementBridge());
}

Future<void> _start(IEnforcementBridge bridge) async {
  // One bulk secure-storage read serves every later read (PIN verifier,
  // flags, cooldown, config key). OpenLock is the only writer of its
  // flutter_secure_storage keys (the native ConfigStore keeps its own prefs
  // file), and no value waits for a user gesture: the fingerprint only gates
  // entry, and the config key is random, not derived from the PIN.
  // The appearance choice is a tiny plain-prefs read, made alongside it so
  // the first frame has the right theme.
  final appearanceLoad = AppearanceController.load();
  final storage = await openSecureStorage(
    bridge,
    const SecureStorageImpl(FlutterSecureStorage()),
  );
  final appearance = await appearanceLoad;
  if (storage == null) {
    runApp(
      StoresUnreadableApp(
        bridge: bridge,
        configFile: const DocumentsConfigFileStore(),
        deviceOwner: LocalAuthBiometric(),
        appearance: appearance,
        restart: () => _start(bridge),
      ),
    );
    return;
  }
  final container = ProviderContainer(
    overrides: [
      secureStorageProvider.overrideWithValue(storage),
      appearanceProvider.overrideWithValue(appearance),
      enforcementBridgeProvider.overrideWithValue(bridge),
    ],
  );
  // The first frame is already the right gate (unlock, setup or intro), and
  // the unlock screen knows whether to prompt for a fingerprint, with which
  // prompt while the phone is lent, and whether to shuffle the keypad. Reading
  // Lend mode here also listens from launch for it starting from quick
  // settings.
  await (
    container.read(sessionProvider.notifier).resolved,
    container.read(lendControllerProvider.notifier).settled,
  ).wait;
  PerfLog.mark('secure storage ready');

  runApp(
    UncontrolledProviderScope(
      container: container,
      child: const OpenLockApp(),
    ),
  );
  WidgetsBinding.instance.addPostFrameCallback(
    (_) => PerfLog.mark('first frame'),
  );

  unawaited(
    container.read(configControllerProvider.notifier).syncWithPlatform(),
  );

  // Home's data loads while the unlock prompt is up, so it is ready the
  // moment the user is in.
  container
    ..read(installedAppsProvider)
    ..read(intruderControllerProvider);
}
