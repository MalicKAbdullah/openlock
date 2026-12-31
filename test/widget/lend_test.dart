import 'package:core_lock/core_lock.dart' show LockBiometricButton;
import 'package:core_ui/core_ui.dart';
import 'package:flutter/material.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:openlock/src/core/interfaces/enforcement_bridge.dart';
import 'package:openlock/src/features/apps/widgets/app_icon.dart';
import 'package:openlock/src/features/auth/providers/auth_providers.dart';
import 'package:openlock/src/features/lend/models/lend_state.dart';
import 'package:openlock/src/features/lend/providers/lend_providers.dart';

import '../helpers/app_harness.dart';

/// Lend mode's screens inside the whole app.
void main() {
  InstalledApp installed(String label) => InstalledApp(
        packageName: 'com.${label.toLowerCase()}',
        label: label,
        versionCode: 1,
      );

  Future<AppHarness> started(
    WidgetTester tester, {
    List<String> apps = const ['Camera', 'Maps', 'Phone', 'Video'],
    bool fingerprint = false,
    bool notificationAccess = true,
    Set<String>? lentWith,
  }) async {
    final app = AppHarness(tester);
    app.bridge.apps = [for (final label in apps) installed(label)];
    app.bridge.permissions = app.bridge.permissions.copyWith(
      notificationAccess: notificationAccess,
    );
    if (lentWith != null) {
      app.lend
        ..active = true
        ..chosen = lentWith;
    }
    await app.start(fingerprint: fingerprint);
    return app;
  }

  Future<void> unlockWithPin(AppHarness app) async {
    await app.enterOnKeypad(AppHarness.pin);
    await app.pumpUntil(() => app.status == AuthStatus.unlocked);
  }

  Future<void> tap(AppHarness app, String text) async {
    await app.tester.tap(find.text(text));
    await app.tester.pumpAndSettle();
  }

  Future<void> startLending(AppHarness app) async {
    await app.tester.tap(find.text('Start lending'));
    await app.pumpUntil(() => app.status == AuthStatus.locked);
  }

  /// The labels of the chooser's rows, top to bottom.
  List<String> rows(WidgetTester tester) => [
        for (final row in tester.widgetList<AppListRow>(
          find.byType(AppListRow),
        ))
          row.title,
      ];

  Finder tickOf(String label) => find.descendant(
        of: find.widgetWithText(AppListRow, label),
        matching: find.byType(Checkbox),
      );

  bool ticked(WidgetTester tester, String label) =>
      tester.widget<Checkbox>(tickOf(label)).value!;

  testWidgets('choose, start, unlock and end', (tester) async {
    final app = await started(tester, fingerprint: true);
    await app.pumpUntil(() => app.status == AuthStatus.unlocked);
    await tap(app, 'Lend my phone');
    expect(find.text('1 chosen'), findsOneWidget);
    await tap(app, 'Video');
    expect(find.text('2 chosen'), findsOneWidget);
    final localPrompts = app.biometric.prompts;
    await startLending(app);

    // Handing the phone over: no fingerprint prompt of either kind.
    expect(app.lend.chosen, {'com.phone', 'com.video'});
    expect(find.byType(LockBiometricButton), findsOneWidget);
    expect(app.lend.fingerprintPrompts, 0);
    expect(app.biometric.prompts, localPrompts);

    await unlockWithPin(app);
    expect(find.text('Lend mode is on'), findsOneWidget);
    expect(find.text('2 apps open'), findsOneWidget);
    expect(find.text('Everything else asks for your PIN'), findsOneWidget);
    expect(find.text('Protected apps'), findsNothing);
    expect(find.text('Lend my phone'), findsNothing);

    await tap(app, 'End lending');
    expect(app.lend.active, isFalse);
    expect(find.text('Lend mode is on'), findsNothing);
    expect(find.text('Protected apps'), findsOneWidget);
    expect(find.text('Lend my phone'), findsOneWidget);
    expect(app.status, AuthStatus.unlocked);
  });

  testWidgets('chosen apps come first and no row moves when ticked',
      (tester) async {
    final app = await started(tester);
    app.lend.chosen = {'com.video'};
    await app.container.read(lendControllerProvider.notifier).refresh();
    await unlockWithPin(app);
    await tap(app, 'Lend my phone');

    expect(rows(tester), ['Video', 'Camera', 'Maps', 'Phone']);
    expect(ticked(tester, 'Video'), isTrue);
    expect(ticked(tester, 'Phone'), isFalse);
    expect(find.text('Needed to answer calls'), findsOneWidget);
    expect(
      find.descendant(
        of: find.widgetWithText(AppListRow, 'Phone'),
        matching: find.text('Needed to answer calls'),
      ),
      findsOneWidget,
    );

    await tester.tap(tickOf('Maps'));
    await tester.pumpAndSettle();
    await tap(app, 'Video');
    expect(rows(tester), ['Video', 'Camera', 'Maps', 'Phone']);
    expect(find.text('1 chosen'), findsOneWidget);

    await tester.enterText(find.byType(TextField), 'am');
    await tester.pumpAndSettle();
    expect(rows(tester), ['Camera']);
    expect(find.text('1 chosen'), findsOneWidget);
    await tester.enterText(find.byType(TextField), 'zzz');
    await tester.pumpAndSettle();
    expect(find.text('No apps match'), findsOneWidget);

    await startLending(app);
    expect(app.lend.chosen, {'com.maps'});
  });

  testWidgets('it starts with none chosen', (tester) async {
    final app = await started(tester);
    await unlockWithPin(app);
    await tap(app, 'Lend my phone');
    await tap(app, 'Phone');
    expect(find.text('0 chosen'), findsOneWidget);
    await startLending(app);
    expect(app.lend.chosen, isEmpty);

    await unlockWithPin(app);
    expect(find.text('No apps open'), findsOneWidget);
    expect(find.byType(AppIcon), findsNWidgets(app.bridge.apps.length));
  });

  testWidgets('something missing leads to the permissions page, ticks kept',
      (tester) async {
    final app = await started(tester);
    app.lend.missing = {LendRequirement.overlay};
    await unlockWithPin(app);
    await tap(app, 'Lend my phone');
    await tap(app, 'Maps');

    await tap(app, 'Start lending');
    expect(find.text('Set up protection'), findsOneWidget);
    expect(app.lend.active, isFalse);
    expect(app.status, AuthStatus.unlocked);

    await tester.pageBack();
    await tester.pumpAndSettle();
    expect(ticked(tester, 'Maps'), isTrue);
  });

  testWidgets('one app is one app', (tester) async {
    final app = await started(tester, lentWith: {'com.maps'});
    await unlockWithPin(app);
    expect(find.text('1 app open'), findsOneWidget);
  });

  testWidgets('icons that do not fit are counted', (tester) async {
    final labels = [for (var i = 10; i < 22; i++) 'App$i'];
    final app = await started(
      tester,
      apps: labels,
      lentWith: {for (final l in labels) 'com.${l.toLowerCase()}'},
    );
    await unlockWithPin(app);
    // 400 wide leaves 318 inside the card: six places of 40 with 8 between,
    // the last of them the count.
    final card = find.ancestor(
      of: find.text('12 apps open'),
      matching: find.byType(VaultCard),
    );
    expect(
      find.descendant(of: card, matching: find.byType(AppIcon)),
      findsNWidgets(5),
    );
    expect(find.text('+7'), findsOneWidget);
  });

  testWidgets('without notification access the card says so and offers it',
      (tester) async {
    final app = await started(
      tester,
      notificationAccess: false,
      lentWith: {},
    );
    await unlockWithPin(app);

    await tap(app, 'Notifications can still be read');

    expect(app.bridge.systemScreens, ['NotificationAccess']);
  });

  testWidgets('with notification access there is nothing to say',
      (tester) async {
    final app = await started(tester, lentWith: {});
    await unlockWithPin(app);
    expect(find.text('Lend mode is on'), findsOneWidget);
    expect(find.text('Notifications can still be read'), findsNothing);
  });

  testWidgets('while lent the fingerprint is the platform prompt, once',
      (tester) async {
    final app = await started(tester, fingerprint: true, lentWith: {});
    await app.pumpUntil(() => app.status == AuthStatus.unlocked);

    expect(app.lend.fingerprintPrompts, 1);
    expect(app.biometric.prompts, 0);
    await tap(app, 'End lending');
    expect(app.lend.active, isFalse);
  });

  testWidgets('not lent, the fingerprint is the app prompt, as ever',
      (tester) async {
    final app = await started(tester, fingerprint: true);
    await app.pumpUntil(() => app.status == AuthStatus.unlocked);

    expect(app.biometric.prompts, 1);
    expect(app.lend.fingerprintPrompts, 0);
    expect(app.lend.provedPins, isEmpty);
  });

  testWidgets('a screen whose proof is gone asks for the PIN again',
      (tester) async {
    final app = await started(tester, lentWith: {});
    await unlockWithPin(app);
    app.lend.activityStopped();

    await tester.tap(find.text('End lending'));
    await app.pumpUntil(() => app.status == AuthStatus.locked);
    expect(app.lend.active, isTrue);

    await unlockWithPin(app);
    await tap(app, 'End lending');
    expect(app.lend.active, isFalse);
  });

  testWidgets('the screens follow lending starting and ending elsewhere',
      (tester) async {
    final app = await started(tester);
    await unlockWithPin(app);
    await tap(app, 'Lend my phone');

    app.lend.startOutside({'com.maps'});
    await app.pumpUntil(() => app.status == AuthStatus.locked);
    expect(find.text('Start lending'), findsNothing);

    await unlockWithPin(app);
    expect(find.text('1 app open'), findsOneWidget);
    app.lend.endOutside();
    await app.pumpUntil(
      () => find.text('Lend mode is on').evaluate().isEmpty,
    );
    expect(find.text('Lend my phone'), findsOneWidget);
  });

  testWidgets('a screen reader hears each app with its tick', (tester) async {
    final semantics = tester.ensureSemantics();
    final app = await started(tester);
    await unlockWithPin(app);
    await tap(app, 'Lend my phone');

    expect(
      tester.getSemantics(find.text('Maps')),
      isSemantics(
        label: 'Maps',
        hasCheckedState: true,
        isChecked: false,
        hasTapAction: true,
      ),
    );
    await tap(app, 'Maps');
    expect(
      tester.getSemantics(find.text('Maps')),
      isSemantics(hasCheckedState: true, isChecked: true),
    );
    semantics.dispose();
  });

  /// A 360 x 640 phone at 200% text in [brightness], from here on.
  Future<void> smallAndLarge(
    WidgetTester tester,
    Brightness brightness,
  ) async {
    tester.platformDispatcher
      ..textScaleFactorTestValue = 2
      ..platformBrightnessTestValue = brightness;
    tester.view.physicalSize = const Size(360, 640);
    await tester.pumpAndSettle();
  }

  Future<void> scrollTo(WidgetTester tester, String text) =>
      tester.scrollUntilVisible(
        find.text(text),
        100,
        scrollable: find
            .descendant(
              of: find.byType(ListView).last,
              matching: find.byType(Scrollable),
            )
            .first,
      );

  for (final brightness in Brightness.values) {
    testWidgets('the chooser fits a small phone at 200%, ${brightness.name}',
        (tester) async {
      addTearDown(tester.platformDispatcher.clearAllTestValues);
      final app = await started(tester);
      await unlockWithPin(app);
      await tap(app, 'Lend my phone');
      await smallAndLarge(tester, brightness);

      expect(
        Theme.of(tester.element(find.byType(BottomActionBar))).brightness,
        brightness,
      );
      expect(find.text('Start lending').hitTestable(), findsOneWidget);
      await scrollTo(tester, 'Video');
      await tester.ensureVisible(find.text('Video'));
      await tester.pumpAndSettle();
      await tap(app, 'Video');
      expect(ticked(tester, 'Video'), isTrue);
    });

    testWidgets('the lent home fits a small phone at 200%, ${brightness.name}',
        (tester) async {
      addTearDown(tester.platformDispatcher.clearAllTestValues);
      final app = await started(
        tester,
        notificationAccess: false,
        lentWith: {'com.maps', 'com.video'},
      );
      await smallAndLarge(tester, brightness);
      app.lend.proven = true;
      app.container
          .read(sessionProvider.notifier)
          .markUnlocked(UnlockMethod.pin, then: '/apps');
      await tester.pumpAndSettle();

      expect(
        Theme.of(tester.element(find.byType(NavigationBar))).brightness,
        brightness,
      );
      for (final text in [
        '2 apps open',
        'End lending',
        'Notifications can still be read',
      ]) {
        await scrollTo(tester, text);
      }
    });
  }
}
