import 'package:core_ui/core_ui.dart';
import 'package:flutter/material.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:openlock/src/core/di.dart';
import 'package:openlock/src/core/storage_keys.dart';
import 'package:openlock/src/features/enforcement/models/lock_config.dart';
import 'package:openlock/src/features/enforcement/models/relock_policy.dart';

import '../helpers/app_harness.dart';

void main() {
  Future<AppHarness> openSettings(
    WidgetTester tester, {
    LockConfig? config,
    void Function(AppHarness app)? arrange,
  }) async {
    final app = AppHarness(tester);
    arrange?.call(app);
    await app.startUnlocked(config: config);
    await tester.tap(find.text('Settings').last);
    await tester.pumpAndSettle();
    return app;
  }

  Finder tile(String title) => find.widgetWithText(SettingsTile, title);

  Finder switchOf(String title) =>
      find.descendant(of: tile(title), matching: find.byType(Switch));

  bool isOn(WidgetTester tester, String title) =>
      tester.widget<Switch>(switchOf(title)).value;

  /// Flips [title] and waits for the config to reach the monitor.
  Future<Map<String, dynamic>> flip(AppHarness app, String title) async {
    app.bridge.lastPushedConfig = null;
    await app.tester.tap(switchOf(title));
    await app.pumpUntil(() => app.bridge.lastPushedConfig != null);
    return app.bridge.lastPushedConfig!;
  }

  for (final (title, key, read) in [
    (
      'Randomize keypad',
      'randomizeKeypad',
      (LockConfig c) => c.randomizeKeypad,
    ),
    (
      'Capture intruder photos',
      'intruderCaptureEnabled',
      (LockConfig c) => c.intruderCaptureEnabled,
    ),
    ('Decoy cover', 'fakeCoverEnabled', (LockConfig c) => c.fakeCoverEnabled),
    (
      'Hide notification content',
      'hideNotifications',
      (LockConfig c) => c.hideNotifications,
    ),
  ]) {
    testWidgets('$title is saved and sent to the monitor, both ways',
        (tester) async {
      final app = await openSettings(tester);
      expect(isOn(tester, title), isFalse);

      expect((await flip(app, title))[key], isTrue);
      expect(read(await app.storedConfig()), isTrue);
      expect(isOn(tester, title), isTrue);

      expect((await flip(app, title))[key], isFalse);
      expect(read(await app.storedConfig()), isFalse);
      expect(isOn(tester, title), isFalse);
    });
  }

  testWidgets(
      'hiding notifications without notification access asks for the grant',
      (tester) async {
    final app = await openSettings(
      tester,
      arrange: (app) => app.bridge.permissions =
          app.bridge.permissions.copyWith(notificationAccess: false),
    );
    await flip(app, 'Hide notification content');
    expect(
      find.textContaining('Grant Notification access'),
      findsOneWidget,
    );

    await tester.tap(find.text('Grant'));
    await tester.pump();
    expect(app.bridge.systemScreens, ['NotificationAccess']);
  });

  testWidgets('with notification access granted nothing more is asked',
      (tester) async {
    final app = await openSettings(tester);
    await flip(app, 'Hide notification content');

    expect(find.textContaining('Grant Notification access'), findsNothing);
    expect(find.text('Grant'), findsNothing);
  });

  group('Fingerprint unlock', () {
    const title = 'Fingerprint unlock';

    testWidgets('turns on after a fingerprint and off again, telling the lock',
        (tester) async {
      final app = await openSettings(tester);

      expect((await flip(app, title))['biometricEnabled'], isTrue);
      expect(isOn(tester, title), isTrue);
      expect((await flip(app, title))['biometricEnabled'], isFalse);
      expect(isOn(tester, title), isFalse);
      expect(
        await app.storage.read(key: OpenLockKeys.biometricEnabled),
        isNull,
      );
    });

    testWidgets('stays off when the fingerprint is not confirmed',
        (tester) async {
      final app = await openSettings(
        tester,
        arrange: (app) => app.biometric.willSucceed = false,
      );
      expect((await flip(app, title))['biometricEnabled'], isFalse);
      expect(isOn(tester, title), isFalse);
    });

    testWidgets('cannot be turned on without an enrolled fingerprint',
        (tester) async {
      await openSettings(
        tester,
        arrange: (app) => app.biometric.available = false,
      );
      expect(find.text('Not available on this device'), findsOneWidget);
      expect(tester.widget<Switch>(switchOf(title)).onChanged, isNull);
    });
  });

  group('Prevent uninstall', () {
    const title = 'Prevent uninstall';

    Future<AppHarness> protected(WidgetTester tester) => openSettings(
          tester,
          config: const LockConfig(preventUninstall: true),
          arrange: (app) => app.bridge.deviceAdminActive = true,
        );

    Future<void> startTurningOff(WidgetTester tester) async {
      await tester.tap(switchOf(title));
      await tester.pumpAndSettle();
      expect(find.text('Confirm your PIN'), findsOneWidget);
    }

    Future<void> confirmPin(WidgetTester tester, String pin) async {
      await tester.enterText(find.widgetWithText(TextField, 'PIN'), pin);
      await tester.tap(find.text('Confirm'));
    }

    testWidgets(
        'turning on asks Android for device admin and shows it once granted',
        (tester) async {
      final app = await openSettings(tester);
      expect((await flip(app, title))['preventUninstall'], isTrue);
      expect(app.bridge.deviceAdminRequested, isTrue);
      expect(isOn(tester, title), isFalse);

      app.bridge.deviceAdminActive = true;
      tester.binding.handleAppLifecycleStateChanged(AppLifecycleState.resumed);
      await tester.pumpAndSettle();
      expect(isOn(tester, title), isTrue);
      expect(tile('Uninstall screen guard'), findsOneWidget);
    });

    testWidgets('a refused device admin request is taken back on return',
        (tester) async {
      final app = await openSettings(tester);
      await flip(app, title);

      app.bridge.lastPushedConfig = null;
      tester.binding.handleAppLifecycleStateChanged(AppLifecycleState.resumed);
      await app.pumpUntil(() => app.bridge.lastPushedConfig != null);

      expect((await app.storedConfig()).preventUninstall, isFalse);
      expect(isOn(tester, title), isFalse);
    });

    testWidgets('a wrong PIN keeps the protection', (tester) async {
      final app = await protected(tester);
      await startTurningOff(tester);
      await confirmPin(tester, '111222');
      await app.pumpUntilFound(find.text('Wrong PIN'));

      expect(app.bridge.deviceAdminDeactivated, isFalse);
      expect((await app.storedConfig()).preventUninstall, isTrue);
    });

    testWidgets('with fingerprint unlock on, a fingerprint lifts it',
        (tester) async {
      final app = await protected(tester);
      await app.storage
          .write(key: OpenLockKeys.biometricEnabled, value: 'true');
      await tester.tap(switchOf(title));
      await app.pumpUntil(() => app.bridge.lastPushedConfig != null);

      expect(app.bridge.deviceAdminDeactivated, isTrue);
      expect(app.bridge.lastPushedConfig!['preventUninstall'], isFalse);
      expect((await app.storedConfig()).preventUninstall, isFalse);
      expect(find.text('Confirm your PIN'), findsNothing);
      expect(isOn(tester, title), isFalse);
    });

    testWidgets('the right PIN lifts it', (tester) async {
      final app = await protected(tester);
      await startTurningOff(tester);
      await confirmPin(tester, AppHarness.pin);
      await app.pumpUntil(() => app.bridge.lastPushedConfig != null);
      await tester.pumpAndSettle();

      expect(find.text('Confirm your PIN'), findsNothing);
      expect(app.bridge.deviceAdminDeactivated, isTrue);
      expect((await app.storedConfig()).preventUninstall, isFalse);
    });

    testWidgets('cancelling the PIN keeps it on', (tester) async {
      final app = await protected(tester);
      await startTurningOff(tester);
      await tester.tap(find.text('Cancel'));
      await tester.pumpAndSettle();

      expect(app.bridge.deviceAdminDeactivated, isFalse);
      expect((await app.storedConfig()).preventUninstall, isTrue);
    });

    testWidgets('a refused fingerprint falls back to the PIN', (tester) async {
      final app = await protected(tester);
      await app.storage
          .write(key: OpenLockKeys.biometricEnabled, value: 'true');
      app.biometric.willSucceed = false;
      await startTurningOff(tester);

      expect(app.bridge.deviceAdminDeactivated, isFalse);
    });

    testWidgets('the screen guard can be enabled from its row', (tester) async {
      final app = await openSettings(
        tester,
        config: const LockConfig(preventUninstall: true),
        arrange: (app) {
          app.bridge.deviceAdminActive = true;
          app.bridge.permissions =
              app.bridge.permissions.copyWith(screenGuardAccess: false);
        },
      );
      await tester.tap(find.text('Enable'));
      await tester.pump();

      expect(app.bridge.systemScreens, ['ScreenGuardAccess']);
    });
  });

  group('Recovery key', () {
    Future<String?> verifier(AppHarness app) =>
        app.storage.read(key: OpenLockKeys.recoveryVerifier);

    Future<void> askForKey(AppHarness app, String pin) async {
      await app.tester.tap(tile('Recovery key'));
      await app.tester.pumpAndSettle();
      await app.tester.enterText(find.widgetWithText(TextField, 'PIN'), pin);
      await app.tester.tap(find.text('Confirm'));
      await app.tester.pump();
    }

    Future<String> existingKey(AppHarness app) async {
      await app.tester.runAsync(
        () => app.container.read(pinAuthServiceProvider).createRecoveryKey(),
      );
      return (await verifier(app))!;
    }

    /// Settings with fingerprint unlock on, so re-authentication is a
    /// fingerprint.
    Future<AppHarness> openWithFingerprint(WidgetTester tester) async {
      final app = await openSettings(tester);
      await app.storage
          .write(key: OpenLockKeys.biometricEnabled, value: 'true');
      return app;
    }

    testWidgets('is not created without the PIN', (tester) async {
      final app = await openSettings(tester);
      await askForKey(app, '111222');
      await app.pumpUntilFound(find.text('Wrong PIN'));

      expect(find.text('Your recovery key'), findsNothing);
      expect(await verifier(app), isNull);
    });

    testWidgets('is shown until it is confirmed saved', (tester) async {
      final app = await openWithFingerprint(tester);
      await tester.tap(tile('Recovery key'));
      await app.pumpUntilFound(find.text('Your recovery key'));
      expect(await verifier(app), isNotNull);

      await tester.tap(find.byType(Checkbox));
      await tester.pump();
      await tester.tap(find.text('Done'));
      await tester.pumpAndSettle();
      expect(find.text('Your recovery key'), findsNothing);
    });

    testWidgets('an existing key survives cancelling the replacement',
        (tester) async {
      final app = await openWithFingerprint(tester);
      final before = await existingKey(app);
      await tester.tap(tile('Recovery key'));
      await app.pumpUntilFound(find.text('Replace your recovery key?'));
      await tester.tap(find.text('Cancel'));
      await tester.pumpAndSettle();

      expect(find.text('Your recovery key'), findsNothing);
      expect(await verifier(app), before);
    });

    testWidgets('confirming the replacement creates a different key',
        (tester) async {
      final app = await openWithFingerprint(tester);
      final before = await existingKey(app);
      await tester.tap(tile('Recovery key'));
      await app.pumpUntilFound(find.text('Replace your recovery key?'));
      await tester.tap(find.text('Create new key'));
      await app.pumpUntilFound(find.text('Your recovery key'));

      expect(await verifier(app), isNot(before));
    });
  });

  testWidgets('turning auto-check for updates off is remembered',
      (tester) async {
    final app = await openSettings(tester);
    const title = 'Auto-check for updates';
    expect(isOn(tester, title), isTrue);

    await tester.tap(switchOf(title));
    await tester.pumpAndSettle();

    expect(isOn(tester, title), isFalse);
    expect(await app.storage.read(key: updateAutoCheckKey), 'false');
  });

  group('Relock behavior', () {
    Future<AppHarness> openRelock(
      WidgetTester tester, {
      LockConfig? config,
    }) async {
      final app = await openSettings(tester, config: config);
      await tester.tap(tile('Relock behavior'));
      await tester.pumpAndSettle();
      return app;
    }

    Future<void> choose(AppHarness app, String label) async {
      app.bridge.lastPushedConfig = null;
      await app.tester.tap(find.text(label));
      await app.pumpUntil(() => app.bridge.lastPushedConfig != null);
    }

    Future<void> back(WidgetTester tester) async {
      await tester.tap(find.byType(BackButton));
      await tester.pumpAndSettle();
    }

    testWidgets('a timeout and its length are saved, sent and summarised',
        (tester) async {
      final app = await openRelock(tester);
      expect(find.text('5 min'), findsNothing);

      await choose(app, 'After a timeout');
      await choose(app, '15 min');

      final relock = (await app.storedConfig()).relock;
      expect(relock.mode, RelockMode.afterTimeout);
      expect(relock.timeout, const Duration(minutes: 15));
      expect(app.bridge.lastPushedConfig!['relockMode'], 'afterTimeout');
      expect(app.bridge.lastPushedConfig!['relockTimeoutMinutes'], 15);
      await back(tester);
      expect(find.text('After 15 min'), findsOneWidget);
    });

    for (final (label, mode) in [
      ('When you leave the app', RelockMode.immediately),
      ('When the screen turns off', RelockMode.onScreenOff),
    ]) {
      testWidgets('"$label" is saved, sent and summarised', (tester) async {
        final app = await openRelock(
          tester,
          config: const LockConfig(
            relock: RelockPolicy(mode: RelockMode.afterTimeout),
          ),
        );
        await choose(app, label);

        expect((await app.storedConfig()).relock.mode, mode);
        expect(app.bridge.lastPushedConfig!['relockMode'], mode.storageValue);
        expect(find.text('Timeout'), findsNothing);
        await back(tester);
        expect(find.text(label), findsOneWidget);
      });
    }

    testWidgets('the radio buttons choose the mode too', (tester) async {
      final app = await openRelock(tester);
      app.bridge.lastPushedConfig = null;
      await tester.tap(find.byType(Radio<RelockMode>).last);
      await app.pumpUntil(() => app.bridge.lastPushedConfig != null);

      expect((await app.storedConfig()).relock.mode, RelockMode.onScreenOff);
    });
  });
}
