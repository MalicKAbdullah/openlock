import 'package:flutter/material.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:openlock/src/core/router/app_router.dart';
import 'package:openlock/src/core/storage_keys.dart';
import 'package:openlock/src/features/auth/providers/auth_providers.dart';

import '../helpers/app_harness.dart';

void main() {
  const oldPin = AppHarness.pin;
  const newPin = '903174';

  Future<void> openChangePin(AppHarness app) async {
    await app.open(AppRoutes.changePin);
    expect(find.widgetWithText(AppBar, 'Change PIN'), findsOneWidget);
  }

  Future<AppHarness> openFromPinSession(WidgetTester tester) async {
    final app = AppHarness(tester);
    await app.startUnlocked();
    await openChangePin(app);
    return app;
  }

  /// A session opened through the unlock screen's fingerprint prompt.
  Future<AppHarness> openFromFingerprintSession(WidgetTester tester) async {
    final app = AppHarness(tester);
    await app.start(fingerprint: true);
    await app.pumpUntil(() => app.status == AuthStatus.unlocked);
    await openChangePin(app);
    return app;
  }

  Future<void> submit(
    AppHarness app, {
    String? current,
    String next = newPin,
    String? confirm,
  }) async {
    if (current != null) await app.type('Current PIN', current);
    await app.type('New PIN', next);
    await app.type('Confirm new PIN', confirm ?? next);
    await app.tester.tap(find.widgetWithText(FilledButton, 'Change PIN'));
    await app.tester.pump();
  }

  Future<void> expectOnlyNewPinUnlocks(AppHarness app) async {
    app.biometric.willSucceed = false;
    await app.tester.runAsync(
      () => app.container.read(sessionProvider.notifier).lock(),
    );
    await app.tester.pumpAndSettle();

    await app.enterOnKeypad(oldPin);
    await app.pumpUntilFound(find.text('Wrong PIN'));
    expect(app.status, AuthStatus.locked);

    await app.enterOnKeypad(newPin);
    await app.pumpUntil(() => app.status == AuthStatus.unlocked);
  }

  testWidgets('a new PIN under six digits is refused', (tester) async {
    final app = await openFromPinSession(tester);
    await submit(app, current: oldPin, next: '90317');

    expect(find.text('New PIN must be at least 6 digits'), findsOneWidget);
    expect(await app.pinIs(oldPin), isTrue);
  });

  testWidgets('new PINs that differ are refused', (tester) async {
    final app = await openFromPinSession(tester);
    await submit(app, current: oldPin, confirm: '903175');

    expect(find.text('New PINs do not match'), findsOneWidget);
    expect(await app.pinIs(oldPin), isTrue);
  });

  testWidgets('a wrong current PIN changes nothing', (tester) async {
    final app = await openFromPinSession(tester);
    await submit(app, current: '111222');
    await app.pumpUntilFound(find.text('Current PIN is incorrect'));

    expect(await app.pinIs(oldPin), isTrue);
    expect(await app.pinIs(newPin), isFalse);
    expect(app.bridge.lastPushedConfig, isNull);
  });

  testWidgets(
      'after five wrong current PINs even the right one has to wait out the '
      'cool-down', (tester) async {
    final app = await openFromPinSession(tester);
    for (var attempt = 1; attempt <= 5; attempt++) {
      await submit(app, current: '111222');
      await app
          .pumpUntil(() => find.byType(FilledButton).evaluate().isNotEmpty);
      await app.pumpUntil(
        () => find.byType(CircularProgressIndicator).evaluate().isEmpty,
      );
      expect(
        await app.storage.read(key: OpenLockKeys.failedAttempts),
        '$attempt',
      );
    }

    await submit(app, current: oldPin);
    await app.pumpUntilFound(find.text('Too many attempts. Wait 30s'));
    expect(await app.pinIs(oldPin), isTrue);

    app.clock.advance(const Duration(seconds: 30));
    await submit(app, current: oldPin);
    await app.pumpUntilFound(find.text('PIN changed'));
    expect(await app.pinIs(newPin), isTrue);
  });

  testWidgets(
      'changing with the current PIN closes the screen, updates the monitor, '
      'and only the new PIN unlocks', (tester) async {
    final app = await openFromPinSession(tester);
    await submit(app, current: oldPin);
    await app.pumpUntilFound(find.text('PIN changed'));

    expect(find.widgetWithText(AppBar, 'Change PIN'), findsNothing);
    expect(
      app.bridge.lastPushedConfig!['pinHash'],
      await app.storage.read(key: OpenLockKeys.pinHash),
    );
    await expectOnlyNewPinUnlocks(app);
  });

  testWidgets(
      'in a fingerprint session a fresh fingerprint replaces the current PIN',
      (tester) async {
    final app = await openFromFingerprintSession(tester);
    expect(find.widgetWithText(TextField, 'Current PIN'), findsNothing);

    await submit(app);
    await app.pumpUntilFound(find.text('PIN changed'));
    expect(
      app.bridge.lastPushedConfig!['pinHash'],
      await app.storage.read(key: OpenLockKeys.pinHash),
    );
    await expectOnlyNewPinUnlocks(app);
  });

  testWidgets('a refused fingerprint leaves the PIN as it was', (tester) async {
    final app = await openFromFingerprintSession(tester);
    app.biometric.willSucceed = false;

    await submit(app);
    await app.pumpUntilFound(find.text('Fingerprint not confirmed'));

    expect(await app.pinIs(oldPin), isTrue);
    expect(await app.pinIs(newPin), isFalse);
  });

  testWidgets(
      'turning fingerprint unlock off ends the fingerprint shortcut for the '
      'session', (tester) async {
    final app = await openFromFingerprintSession(tester);
    await app.storage.delete(key: OpenLockKeys.biometricEnabled);

    await submit(app);
    await app.pumpUntilFound(find.text('Fingerprint not confirmed'));

    expect(await app.pinIs(oldPin), isTrue);
  });
}
