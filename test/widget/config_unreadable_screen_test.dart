import 'dart:typed_data';

import 'package:core_theme/core_theme.dart';
import 'package:flutter/material.dart';
import 'package:flutter_riverpod/flutter_riverpod.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:openlock/src/core/di.dart';
import 'package:openlock/src/core/storage_keys.dart';
import 'package:openlock/src/features/backup/screens/backup_screen.dart';
import 'package:openlock/src/features/enforcement/providers/config_providers.dart';
import 'package:openlock/src/features/enforcement/screens/config_unreadable_screen.dart';

import '../helpers/fakes.dart';

void main() {
  final unreadable = Uint8List.fromList([1, 2, 3]);
  late FakeConfigFileStore files;
  late FakeEnforcementBridge bridge;
  late FakeSecureStorage storage;

  Future<ProviderContainer> pump(WidgetTester tester, Widget home) async {
    files = FakeConfigFileStore();
    await files.write(unreadable);
    bridge = FakeEnforcementBridge();
    storage = FakeSecureStorage();
    await storage.write(key: OpenLockKeys.pinHash, value: 'hash');
    await storage.write(key: OpenLockKeys.pinSalt, value: 'salt');
    final container = ProviderContainer(
      overrides: [
        configFileStoreProvider.overrideWithValue(files),
        enforcementBridgeProvider.overrideWithValue(bridge),
        secureStorageProvider.overrideWithValue(storage),
        biometricAuthProvider.overrideWithValue(FakeBiometricAuth()),
      ],
    );
    addTearDown(container.dispose);
    await tester.runAsync(
      () => container.read(configControllerProvider.notifier).settled,
    );
    await tester.pumpWidget(
      UncontrolledProviderScope(
        container: container,
        child: MaterialApp(
          theme: AppTheme.build(Brightness.light, accent: AppAccents.openlock),
          home: home,
        ),
      ),
    );
    await tester.pumpAndSettle();
    return container;
  }

  testWidgets('says so, and cancelling Start over changes nothing',
      (tester) async {
    await pump(tester, const ConfigUnreadableScreen());
    expect(find.text("Your lock settings can't be read"), findsOneWidget);
    expect(find.text('Restore from a backup'), findsOneWidget);

    await tester.tap(find.text('Start over'));
    await tester.pumpAndSettle();
    await tester.tap(find.text('Cancel'));
    await tester.pumpAndSettle();

    expect(await files.read(), unreadable);
    expect(bridge.lastPushedConfig, isNull);
  });

  testWidgets('Start over, once confirmed, writes empty settings',
      (tester) async {
    final container = await pump(tester, const ConfigUnreadableScreen());

    await tester.tap(find.text('Start over'));
    await tester.pumpAndSettle();
    await tester.tap(find.widgetWithText(FilledButton, 'Start over'));
    // The cipher finishes on real time, its continuations on the test's.
    for (var i = 0;
        i < 100 && container.read(configControllerProvider).hasError;
        i++) {
      await tester.runAsync(
        () => Future<void>.delayed(const Duration(milliseconds: 10)),
      );
      await tester.pump();
    }
    await tester.pumpAndSettle();

    final state = container.read(configControllerProvider);
    expect(state.requireValue.lockedPackages, isEmpty);
    expect(await files.read(), isNot(unreadable));
    expect(bridge.lastPushedConfig!['lockedPackages'], isEmpty);
  });

  testWidgets('the backup screen offers restore but no export', (tester) async {
    await pump(tester, const BackupScreen());
    expect(find.text('Restore from backup'), findsOneWidget);
    expect(find.text('Export encrypted backup'), findsNothing);
  });
}
