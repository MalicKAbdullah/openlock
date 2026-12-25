import 'dart:typed_data';

import 'package:core_theme/core_theme.dart';
import 'package:flutter/material.dart';
import 'package:flutter_riverpod/flutter_riverpod.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:openlock/src/app.dart';
import 'package:openlock/src/core/di.dart';
import 'package:openlock/src/core/storage_keys.dart';
import 'package:openlock/src/features/auth/providers/auth_providers.dart';
import 'package:openlock/src/features/auth/services/pin_auth_service.dart';
import 'package:openlock/src/features/auth/services/pin_hasher.dart';
import 'package:shared_preferences/shared_preferences.dart';

import '../helpers/fakes.dart';

/// The whole app, from the unlock gate, over a config that cannot be read.
void main() {
  testWidgets('unlocking reaches the notice and leaves the monitor alone',
      (tester) async {
    SharedPreferences.setMockInitialValues({});
    tester.view.devicePixelRatio = 1;
    tester.view.physicalSize = const Size(400, 1000);
    addTearDown(tester.view.reset);
    final storage = FakeSecureStorage();
    final files = FakeConfigFileStore();
    final bridge = FakeEnforcementBridge();
    await files.write(Uint8List.fromList([1, 2, 3]));
    await tester.runAsync(
      () => PinAuthService(
        storage: storage,
        hasher: const PinHasher(),
        keyDerivation: const FakeKeyDerivation(),
        clock: FakeClock(DateTime(2026)),
      ).setupPin('258025'),
    );
    // Past the one-time recovery-key offer, which comes before home.
    await storage.write(key: OpenLockKeys.recoveryOffered, value: 'true');
    final appearance = await AppearanceController.load();
    final container = ProviderContainer(
      overrides: [
        secureStorageProvider.overrideWithValue(storage),
        configFileStoreProvider.overrideWithValue(files),
        enforcementBridgeProvider.overrideWithValue(bridge),
        biometricAuthProvider.overrideWithValue(FakeBiometricAuth()),
        appearanceProvider.overrideWithValue(appearance),
      ],
    );
    addTearDown(container.dispose);

    await tester.runAsync(
      () => container.read(sessionProvider.notifier).resolved,
    );
    await tester.pumpWidget(
      UncontrolledProviderScope(
        container: container,
        child: const OpenLockApp(),
      ),
    );
    await tester.pumpAndSettle();
    expect(tester.takeException(), isNull);

    for (final digit in '258025'.split('')) {
      await tester.tap(find.text(digit).last);
      await tester.pump();
    }
    await tester.tap(find.bySemanticsLabel('Unlock'));
    // The PIN is hashed on real time, away from the test's clock.
    for (var i = 0;
        i < 200 && container.read(sessionProvider) != AuthStatus.unlocked;
        i++) {
      await tester.runAsync(
        () => Future<void>.delayed(const Duration(milliseconds: 20)),
      );
      await tester.pump();
    }
    await tester.pumpAndSettle();

    expect(find.text("Your lock settings can't be read"), findsOneWidget);
    expect(find.byType(NavigationBar), findsNothing);
    expect(bridge.lastPushedConfig, isNull);
    expect(await files.read(), [1, 2, 3]);
  });
}
