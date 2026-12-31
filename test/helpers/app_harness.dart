import 'package:core_star/core_star.dart';
import 'package:core_theme/core_theme.dart';
import 'package:core_update/core_update.dart';
import 'package:flutter/material.dart';
import 'package:flutter_riverpod/flutter_riverpod.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:openlock/src/app.dart';
import 'package:openlock/src/core/app_info.dart';
import 'package:openlock/src/core/di.dart';
import 'package:openlock/src/core/router/app_router.dart';
import 'package:openlock/src/core/storage_keys.dart';
import 'package:openlock/src/features/auth/providers/auth_providers.dart';
import 'package:openlock/src/features/enforcement/models/lock_config.dart';
import 'package:openlock/src/features/enforcement/services/config_repository.dart';
import 'package:openlock/src/features/lend/providers/lend_providers.dart';
import 'package:shared_preferences/shared_preferences.dart';

import 'fake_lend_bridge.dart';
import 'fakes.dart';

/// The whole app (real router, providers and services) over in-memory fakes.
final class AppHarness {
  AppHarness(this.tester);

  final WidgetTester tester;
  final storage = FakeSecureStorage();
  final files = FakeConfigFileStore();
  final clock = FakeClock(DateTime(2026, 10, 27, 9));
  final bridge = FakeEnforcementBridge();
  final biometric = FakeBiometricAuth();
  final lend = FakeLendBridge();
  late final ProviderContainer container;

  static const pin = '258025';

  /// Starts the app. With [pin] null it is a first run; otherwise the app
  /// opens locked behind [pin].
  Future<void> start({
    String? pin = AppHarness.pin,
    LockConfig? config,
    bool fingerprint = false,
  }) async {
    SharedPreferences.setMockInitialValues({});
    tester.view.devicePixelRatio = 1;
    tester.view.physicalSize = const Size(400, 2400);
    addTearDown(tester.view.reset);
    final appearance = await AppearanceController.load();
    container = ProviderContainer(
      overrides: [
        secureStorageProvider.overrideWithValue(storage),
        configFileStoreProvider.overrideWithValue(files),
        clockProvider.overrideWithValue(clock),
        enforcementBridgeProvider.overrideWithValue(bridge),
        lendBridgeProvider.overrideWithValue(lend),
        biometricAuthProvider.overrideWithValue(biometric),
        keyDerivationProvider.overrideWithValue(const FakeKeyDerivation()),
        appearanceProvider.overrideWithValue(appearance),
        appVersionProvider.overrideWith((ref) async => '1.0.0'),
        updateServiceProvider.overrideWithValue(const _NoUpdates()),
        starPromptProvider.overrideWith(
          (ref) => StarPrompt(
            const StarProject(appName: 'OpenLock', owner: 'o', repo: 'r'),
            store: _StarStore(),
            installTime: () async => clock.now(),
            launch: (_) async => true,
          ),
        ),
      ],
    );
    addTearDown(container.dispose);
    await storage.write(key: OpenLockKeys.onboardingSeen, value: 'true');
    if (fingerprint) {
      await storage.write(key: OpenLockKeys.biometricEnabled, value: 'true');
    }
    await tester.runAsync(() async {
      if (pin != null) {
        await container.read(pinAuthServiceProvider).setupPin(pin);
        // Past the one-time recovery-key offer, which comes before home.
        await container.read(pinAuthServiceProvider).markRecoveryOffered();
      }
      if (config != null) {
        await container.read(configRepositoryProvider).save(config);
      }
      await container.read(sessionProvider.notifier).resolved;
    });
    // As in main, known before the first frame. Read in the test's own zone,
    // so that pumping drives what follows it.
    container.read(lendControllerProvider);
    await tester.pump();
    await tester.pumpWidget(
      UncontrolledProviderScope(
        container: container,
        child: const OpenLockApp(),
      ),
    );
    await tester.pumpAndSettle();
  }

  /// [start], then past the unlock screen as a PIN unlock leaves the app.
  Future<void> startUnlocked({LockConfig? config}) async {
    await start(config: config);
    container
        .read(sessionProvider.notifier)
        .markUnlocked(UnlockMethod.pin, then: AppRoutes.apps);
    await tester.pumpAndSettle();
  }

  Future<void> open(String route) async {
    container.read(appRouterProvider).push(route);
    await tester.pumpAndSettle();
  }

  /// Pumps until [done]. PIN hashing and encryption finish on real time, away
  /// from the test's clock.
  Future<void> pumpUntil(bool Function() done) async {
    for (var i = 0; i < 1000; i++) {
      await tester.pump(const Duration(milliseconds: 50));
      if (done()) {
        await tester.pumpAndSettle();
        return;
      }
      await tester.runAsync(
        () => Future<void>.delayed(const Duration(milliseconds: 5)),
      );
    }
    fail('The expected state was never reached');
  }

  Future<void> pumpUntilFound(Finder finder) =>
      pumpUntil(() => finder.evaluate().isNotEmpty);

  Future<void> type(String label, String text) async {
    await tester.enterText(find.widgetWithText(TextField, label), text);
    await tester.pump();
  }

  /// Taps [pin] into the unlock keypad and the check key.
  Future<void> enterOnKeypad(String pin) async {
    for (final digit in pin.split('')) {
      await tester.tap(find.text(digit).last);
      await tester.pump();
    }
    await tester.tap(find.bySemanticsLabel('Unlock'));
    await tester.pump();
  }

  Future<bool> pinIs(String pin) async => (await tester.runAsync(
        () => container.read(pinAuthServiceProvider).verifyPin(pin),
      ))!;

  /// What is saved on the phone, decrypted.
  Future<LockConfig> storedConfig() async {
    final stored = await tester.runAsync(
      () => container.read(configRepositoryProvider).load(),
    );
    return (stored! as ReadableConfig).config;
  }

  AuthStatus get status => container.read(sessionProvider);
}

final class _NoUpdates implements IUpdateService {
  const _NoUpdates();

  @override
  Future<UpdateCheck> check() async => const UpToDate();

  @override
  Future<bool> openDownload(UpdateInfo info) async => true;
}

final class _StarStore implements StarStore {
  String? _value;

  @override
  Future<String?> read() async => _value;

  @override
  Future<void> write(String value) async => _value = value;
}
