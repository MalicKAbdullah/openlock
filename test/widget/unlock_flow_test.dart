import 'package:core_lock/core_lock.dart' show LockBiometricButton;
import 'package:flutter/material.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:openlock/src/core/di.dart';
import 'package:openlock/src/core/storage_keys.dart';
import 'package:openlock/src/features/auth/providers/auth_providers.dart';

import '../helpers/app_harness.dart';

/// The unlock gate inside the whole app: PIN, fingerprint, the recovery key
/// and the one-time offer to create one.
void main() {
  const pin = AppHarness.pin;
  const newPin = '903174';
  const wrongKey = '2222-2222-2222-2222-2222-2222-2222';
  const home = NavigationBar;

  /// Ends a test whose cool-down ticker is still running.
  Future<void> unmount(WidgetTester tester) =>
      tester.pumpWidget(const SizedBox());

  Future<String> createKey(AppHarness app) async => (await app.tester.runAsync(
        () => app.container.read(pinAuthServiceProvider).createRecoveryKey(),
      ))!;

  Future<AppHarness> locked(
    WidgetTester tester, {
    bool fingerprint = false,
  }) async {
    final app = AppHarness(tester);
    app.biometric.willSucceed = false;
    await app.start(fingerprint: fingerprint);
    expect(app.status, AuthStatus.locked);
    return app;
  }

  Future<void> enterWrongPin(AppHarness app, int attempt) async {
    await app.enterOnKeypad('111222');
    await app.pumpUntil(
      () => find.bySemanticsLabel('0 digits entered').evaluate().isNotEmpty,
    );
    expect(
        await app.storage.read(key: OpenLockKeys.failedAttempts), '$attempt');
  }

  testWidgets('the right PIN opens the app and sends the config again',
      (tester) async {
    final app = await locked(tester);
    await app.enterOnKeypad(pin);
    await app.pumpUntil(() => app.bridge.lastPushedConfig != null);

    expect(app.status, AuthStatus.unlocked);
    expect(find.byType(home), findsOneWidget);
  });

  testWidgets('leaving the app locks it, and the PIN opens it again',
      (tester) async {
    final app = await locked(tester);
    await app.enterOnKeypad(pin);
    await app.pumpUntil(() => app.status == AuthStatus.unlocked);

    app.bridge.leave();
    await app.pumpUntil(() => app.status == AuthStatus.locked);
    await app.pumpUntil(() => find.byType(home).evaluate().isEmpty);

    await app.enterOnKeypad(pin);
    await app.pumpUntil(() => app.status == AuthStatus.unlocked);
  });

  testWidgets('a wrong PIN is announced, clears the dots and stays locked',
      (tester) async {
    final app = await locked(tester);
    await enterWrongPin(app, 1);

    expect(find.text('Wrong PIN'), findsOneWidget);
    expect(app.status, AuthStatus.locked);
    expect(find.byType(home), findsNothing);
  });

  testWidgets('fewer than six digits cannot be submitted, and can be erased',
      (tester) async {
    final app = await locked(tester);
    for (final digit in '25802'.split('')) {
      await tester.tap(find.text(digit).last);
      await tester.pump();
    }
    await tester.tap(find.bySemanticsLabel('Unlock'));
    await tester.pumpAndSettle();
    expect(find.bySemanticsLabel('5 digits entered'), findsOneWidget);
    expect(await app.storage.read(key: OpenLockKeys.failedAttempts), isNull);

    await tester.tap(find.bySemanticsLabel('Delete digit'));
    await tester.pump();
    expect(find.bySemanticsLabel('4 digits entered'), findsOneWidget);

    for (final digit in '25'.split('')) {
      await tester.tap(find.text(digit).last);
      await tester.pump();
    }
    await tester.tap(find.bySemanticsLabel('Unlock'));
    await app.pumpUntil(() => app.status == AuthStatus.unlocked);
  });

  testWidgets(
      'the fifth wrong PIN starts a cool-down, and the keypad works again when '
      'it ends', (tester) async {
    final app = await locked(tester);
    for (var attempt = 1; attempt <= 5; attempt++) {
      await enterWrongPin(app, attempt);
    }
    final countdown = find.textContaining('Too many attempts. Try again in');
    await app.pumpUntilFound(countdown);
    await tester.tap(find.text('2').last);
    await tester.pump();
    expect(find.bySemanticsLabel('0 digits entered'), findsOneWidget);

    app.clock.advance(const Duration(seconds: 30));
    for (var second = 0; second < 31; second++) {
      await tester.pump(const Duration(seconds: 1));
    }
    expect(countdown, findsNothing);
    await app.enterOnKeypad(pin);
    await app.pumpUntil(() => app.status == AuthStatus.unlocked);
  });

  testWidgets(
      'a cool-down that began elsewhere refuses the right PIN and counts down',
      (tester) async {
    final app = await locked(tester);
    await app.storage.write(
      key: OpenLockKeys.lockoutUntil,
      value: app.clock
          .now()
          .add(const Duration(minutes: 1))
          .millisecondsSinceEpoch
          .toString(),
    );
    await app.enterOnKeypad(pin);
    await app.pumpUntilFound(
      find.textContaining('Too many attempts. Try again in'),
    );

    expect(app.status, AuthStatus.locked);
    await unmount(tester);
  });

  testWidgets('an accepted fingerprint opens the app without the PIN',
      (tester) async {
    final app = AppHarness(tester);
    await app.start(fingerprint: true);
    await app.pumpUntil(() => app.status == AuthStatus.unlocked);

    expect(find.byType(home), findsOneWidget);
  });

  testWidgets(
      'a refused fingerprint stays locked, and the button asks once more',
      (tester) async {
    final app = await locked(tester, fingerprint: true);
    expect(app.status, AuthStatus.locked);

    app.biometric.willSucceed = true;
    await tester.tap(find.byType(LockBiometricButton));
    await app.pumpUntil(() => app.status == AuthStatus.unlocked);
    expect(find.byType(home), findsOneWidget);
  });

  group('forgotten PIN', () {
    Future<void> openForm(AppHarness app) async {
      await app.tester.tap(find.text('Forgot PIN?'));
      await app.tester.pumpAndSettle();
    }

    Future<void> reset(
      AppHarness app, {
      required String key,
      String next = newPin,
      String? confirm,
    }) async {
      await app.type('Recovery key', key);
      await app.type('New PIN', next);
      await app.type('Confirm new PIN', confirm ?? next);
      await app.tester.tap(find.text('Reset and unlock'));
      await app.tester.pump();
    }

    testWidgets('without a recovery key there is nothing to fill in',
        (tester) async {
      final app = await locked(tester);
      await openForm(app);

      expect(find.textContaining('No recovery key was set up'), findsOneWidget);
      expect(find.byType(TextField), findsNothing);
      expect(find.text('Reset and unlock'), findsNothing);
    });

    testWidgets('incomplete entries are refused without using an attempt',
        (tester) async {
      final app = await locked(tester);
      final key = await createKey(app);
      await openForm(app);

      await reset(app, key: 'ABCD');
      expect(
        find.text('A recovery key has 28 letters and numbers'),
        findsOneWidget,
      );
      await reset(app, key: key, next: '90317');
      expect(find.text('New PIN must be at least 6 digits'), findsOneWidget);
      await reset(app, key: key, confirm: '903175');
      expect(find.text('New PINs do not match'), findsOneWidget);

      expect(await app.storage.read(key: OpenLockKeys.failedAttempts), isNull);
      expect(await app.pinIs(pin), isTrue);
    });

    testWidgets('a wrong recovery key changes nothing', (tester) async {
      final app = await locked(tester);
      await createKey(app);
      await openForm(app);

      await reset(app, key: wrongKey);
      await app.pumpUntilFound(find.text('That recovery key is not right'));

      expect(app.status, AuthStatus.locked);
      expect(await app.pinIs(pin), isTrue);
      expect(await app.pinIs(newPin), isFalse);
    });

    testWidgets(
        'the recovery key, however it is typed, sets the new PIN, updates the '
        'monitor and opens the app', (tester) async {
      final app = await locked(tester);
      final key = await createKey(app);
      await openForm(app);

      await reset(app, key: key.toLowerCase().replaceAll('-', ' '));
      await app.pumpUntil(() => app.status == AuthStatus.unlocked);

      expect(find.byType(home), findsOneWidget);
      expect(await app.pinIs(newPin), isTrue);
      expect(await app.pinIs(pin), isFalse);
      expect(
        app.bridge.lastPushedConfig!['pinHash'],
        await app.storage.read(key: OpenLockKeys.pinHash),
      );
    });

    testWidgets('five wrong recovery keys start the cool-down', (tester) async {
      final app = await locked(tester);
      final key = await createKey(app);
      await openForm(app);

      for (var attempt = 1; attempt <= 5; attempt++) {
        await reset(app, key: wrongKey);
        await app.pumpUntil(
          () => find.byType(CircularProgressIndicator).evaluate().isEmpty,
        );
        expect(
          await app.storage.read(key: OpenLockKeys.failedAttempts),
          '$attempt',
        );
      }
      await app.pumpUntilFound(
        find.textContaining('Too many attempts. Try again in'),
      );

      // The right key has to wait too.
      await app.type('Recovery key', key);
      await tester.tap(find.text('Reset and unlock'));
      await tester.pumpAndSettle();
      expect(app.status, AuthStatus.locked);
      expect(await app.pinIs(pin), isTrue);
      await unmount(tester);
    });
  });

  group('the one-time recovery key offer', () {
    Future<AppHarness> unlockedWithoutKey(WidgetTester tester) async {
      final app = AppHarness(tester);
      await app.start(pin: null);
      // A PIN from before recovery keys: no key and no offer made yet.
      await tester.runAsync(() async {
        await app.container.read(pinAuthServiceProvider).setupPin(pin);
        await app.container.read(sessionProvider.notifier).lock();
      });
      await tester.pumpAndSettle();
      await app.enterOnKeypad(pin);
      await app.pumpUntilFound(find.text('Set up a recovery key'));
      return app;
    }

    testWidgets('Not now opens the app and it is not offered again',
        (tester) async {
      final app = await unlockedWithoutKey(tester);
      await tester.tap(find.text('Not now — I can do this in Settings'));
      await tester.pumpAndSettle();
      expect(find.byType(home), findsOneWidget);

      await tester.runAsync(
        () => app.container.read(sessionProvider.notifier).lock(),
      );
      await tester.pumpAndSettle();
      await app.enterOnKeypad(pin);
      await app.pumpUntil(() => app.status == AuthStatus.unlocked);
      expect(find.text('Set up a recovery key'), findsNothing);
      expect(find.byType(home), findsOneWidget);
    });

    testWidgets('the key it creates is the one that resets the PIN',
        (tester) async {
      final app = await unlockedWithoutKey(tester);
      await tester.tap(find.text('Create recovery key'));
      await app.pumpUntilFound(find.text('Your recovery key'));
      final key =
          tester.widget<SelectableText>(find.byType(SelectableText)).data!;

      // Done waits for the confirmation that the key is saved.
      await tester.tap(find.text('Done'));
      await tester.pumpAndSettle();
      expect(find.text('Your recovery key'), findsOneWidget);
      await tester.tap(find.byType(Checkbox));
      await tester.pump();
      await tester.tap(find.text('Done'));
      await tester.pumpAndSettle();
      expect(find.byType(home), findsOneWidget);

      await tester.runAsync(
        () => app.container.read(sessionProvider.notifier).recover(
              recoveryKey: key,
              newPin: newPin,
            ),
      );
      expect(await app.pinIs(newPin), isTrue);
    });
  });
}
