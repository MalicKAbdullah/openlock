import 'package:core_ui/core_ui.dart';
import 'package:flutter/material.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:openlock/src/core/storage_keys.dart';
import 'package:openlock/src/features/auth/providers/auth_providers.dart';

import '../helpers/app_harness.dart';

void main() {
  Future<AppHarness> firstRun(WidgetTester tester) async {
    final app = AppHarness(tester);
    await app.start(pin: null);
    expect(find.text('Create your PIN'), findsOneWidget);
    return app;
  }

  Future<void> submit(AppHarness app, String pin, String confirm) async {
    await app.type('PIN', pin);
    await app.type('Confirm PIN', confirm);
    await app.tester.tap(find.text('Continue'));
    await app.tester.pump();
  }

  testWidgets('a PIN under six digits is refused and nothing is stored',
      (tester) async {
    final app = await firstRun(tester);
    await submit(app, '25802', '25802');

    expect(find.text('Use at least 6 digits'), findsOneWidget);
    expect(await app.storage.read(key: OpenLockKeys.pinHash), isNull);
    expect(app.status, AuthStatus.needsSetup);
  });

  testWidgets('two different PINs are refused and nothing is stored',
      (tester) async {
    final app = await firstRun(tester);
    await submit(app, '258025', '258026');

    expect(find.text('PINs do not match'), findsOneWidget);
    expect(await app.storage.read(key: OpenLockKeys.pinHash), isNull);
    expect(app.status, AuthStatus.needsSetup);
  });

  testWidgets(
      'a matching PIN is saved, pushed to the monitor, and the recovery key '
      'comes before the permissions', (tester) async {
    final app = await firstRun(tester);
    await submit(app, '258025', '258025');
    await app.pumpUntilFound(find.text('Your recovery key'));

    expect(await app.pinIs('258025'), isTrue);
    expect(await app.pinIs('258026'), isFalse);
    expect(
      app.bridge.lastPushedConfig!['pinHash'],
      await app.storage.read(key: OpenLockKeys.pinHash),
    );
    expect(
      app.bridge.lastPushedConfig!['pinSalt'],
      await app.storage.read(key: OpenLockKeys.pinSalt),
    );

    await tester.tap(find.byType(Checkbox));
    await tester.pump();
    await tester.tap(find.text('Done'));
    await tester.pumpAndSettle();
    expect(find.text('Create your PIN'), findsNothing);
    expect(find.text('Your recovery key'), findsNothing);
    expect(find.textContaining('Usage access'), findsWidgets);
  });

  testWidgets('the new PIN unlocks the app after it locks', (tester) async {
    final app = await firstRun(tester);
    await submit(app, '903174', '903174');
    await app.pumpUntilFound(find.text('Your recovery key'));
    await tester.tap(find.byType(Checkbox));
    await tester.pump();
    await tester.tap(find.text('Done'));
    await tester.pumpAndSettle();

    await tester.runAsync(
      () => app.container.read(sessionProvider.notifier).lock(),
    );
    await tester.pumpAndSettle();
    await app.enterOnKeypad('903174');
    await app.pumpUntil(() => app.status == AuthStatus.unlocked);
  });

  testWidgets('the strength hint follows what is typed', (tester) async {
    final app = await firstRun(tester);
    final hints = {
      '2580': 'Too short',
      '111111': 'Weak',
      '123456': 'Weak',
      '987654': 'Weak',
      '121212': 'Weak',
      '258025': 'Good',
      '11223344': 'Good',
      '25802580': 'Good',
      '80395172': 'Strong',
    };
    for (final MapEntry(key: pin, value: hint) in hints.entries) {
      await app.type('PIN', pin);
      expect(find.text(hint), findsOneWidget, reason: pin);
    }
    expect(
      tester.widget<AppProgressBar>(find.byType(AppProgressBar)).value,
      1,
    );
  });

  testWidgets('a PIN keeps to what the keypad can enter', (tester) async {
    final app = await firstRun(tester);
    await submit(app, '2580.25802580258', '2580.25802580258');
    await app.pumpUntilFound(find.text('Your recovery key'));

    expect(await app.pinIs('258025802580'), isTrue);
  });
}
