import 'dart:typed_data';

import 'package:core_storage/core_storage.dart';
import 'package:core_theme/core_theme.dart';
import 'package:flutter/material.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:openlock/src/core/storage_keys.dart';
import 'package:openlock/src/features/stores/open_secure_storage.dart';
import 'package:openlock/src/features/stores/stores_unreadable_app.dart';
import 'package:shared_preferences/shared_preferences.dart';

import '../helpers/fakes.dart';

/// Secure storage holding a value that will not decrypt.
final class _BrokenStorage implements ISecureStorage {
  @override
  Future<Map<String, String>> readAll() => throw Exception('bad tag');

  @override
  dynamic noSuchMethod(Invocation invocation) => throw StateError('untouched');
}

void main() {
  late FakeEnforcementBridge bridge;

  setUp(() => bridge = FakeEnforcementBridge());

  group('opening secure storage', () {
    test('a PIN that was read spares the second check', () async {
      final platform = FakeSecureStorage();
      await platform.write(key: OpenLockKeys.pinHash, value: 'hash');
      expect(await openSecureStorage(bridge, platform), isNotNull);
      expect(bridge.storeChecks, [true]);
    });

    test('a missing PIN is believed only when the store opens', () async {
      expect(await openSecureStorage(bridge, FakeSecureStorage()), isNotNull);
      bridge.storesOpen = false;
      expect(await openSecureStorage(bridge, FakeSecureStorage()), isNull);
      expect(bridge.storeChecks, [false, false]);
    });

    test('a value that will not decrypt is unreadable', () async {
      bridge.storesOpen = false;
      expect(await openSecureStorage(bridge, _BrokenStorage()), isNull);
    });
  });

  group('the notice', () {
    late FakeConfigFileStore files;
    late FakeBiometricAuth owner;
    late int restarts;

    Future<void> pump(WidgetTester tester) async {
      SharedPreferences.setMockInitialValues({});
      tester.view.devicePixelRatio = 1;
      tester.view.physicalSize = const Size(400, 1200);
      addTearDown(tester.view.reset);
      files = FakeConfigFileStore();
      await files.write(Uint8List.fromList([1]));
      owner = FakeBiometricAuth();
      restarts = 0;
      bridge.storesOpen = false;
      await tester.pumpWidget(
        StoresUnreadableApp(
          bridge: bridge,
          configFile: files,
          deviceOwner: owner,
          appearance: await AppearanceController.load(),
          restart: () async => restarts++,
        ),
      );
    }

    Future<void> choose(WidgetTester tester, String button) async {
      await tester.tap(find.text(button));
      await tester.pumpAndSettle();
      await tester.tap(find.text('Continue'));
      await tester.pumpAndSettle();
    }

    testWidgets('offers no PIN setup, and Try again changes nothing',
        (tester) async {
      await pump(tester);
      expect(find.text("Your lock settings can't be read"), findsOneWidget);
      expect(find.textContaining('Create your PIN'), findsNothing);
      await tester.tap(find.text('Try again'));
      expect(restarts, 1);
      expect(bridge.storeResets, 0);
    });

    testWidgets('restoring keeps the settings file', (tester) async {
      await pump(tester);
      await choose(tester, 'Restore from a backup');
      expect(bridge.storeResets, 1);
      expect(await files.read(), [1]);
      expect(restarts, 1);
    });

    testWidgets('starting over discards it', (tester) async {
      await pump(tester);
      await choose(tester, 'Start over');
      expect(bridge.storeResets, 1);
      expect(await files.read(), isNull);
    });

    testWidgets('nothing happens without the phone screen lock',
        (tester) async {
      await pump(tester);
      owner.willSucceed = false;
      await tester.tap(find.text('Start over'));
      await tester.pumpAndSettle();
      expect(find.text('Continue'), findsNothing);
      expect(bridge.storeResets, 0);
      expect(await files.read(), [1]);
    });
  });
}
