import 'package:core_theme/core_theme.dart';
import 'package:flutter/material.dart';
import 'package:flutter_riverpod/flutter_riverpod.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:openlock/src/core/di.dart';
import 'package:openlock/src/core/interfaces/enforcement_bridge.dart';
import 'package:openlock/src/features/apps/screens/app_picker_screen.dart';
import 'package:openlock/src/features/enforcement/models/lock_config.dart';
import 'package:openlock/src/features/enforcement/providers/config_providers.dart';

import '../helpers/fakes.dart';

void main() {
  const stopped = PermissionStates(
    usageAccess: true,
    overlay: true,
    notifications: true,
    notificationAccess: true,
    screenGuardAccess: true,
    batteryExempt: true,
    serviceRunning: false,
  );

  late FakeEnforcementBridge bridge;

  Future<ProviderContainer> open({
    PermissionStates permissions = stopped,
    LockConfig? stored,
  }) async {
    bridge = FakeEnforcementBridge(
      apps: [
        InstalledApp(packageName: 'com.alpha', label: 'Alpha', versionCode: 1),
      ],
      permissions: permissions,
    );
    final container = ProviderContainer(
      overrides: [
        enforcementBridgeProvider.overrideWithValue(bridge),
        secureStorageProvider.overrideWithValue(FakeSecureStorage()),
        configFileStoreProvider.overrideWithValue(FakeConfigFileStore()),
        keyDerivationProvider.overrideWithValue(const FakeKeyDerivation()),
      ],
    );
    addTearDown(container.dispose);
    await container.read(pinAuthServiceProvider).setupPin('258025');
    if (stored != null) {
      await container.read(configRepositoryProvider).save(stored);
    }
    await container.read(configControllerProvider.notifier).syncWithPlatform();
    return container;
  }

  Future<void> pumpHome(WidgetTester tester, ProviderContainer container) {
    tester.view.devicePixelRatio = 1;
    tester.view.physicalSize = const Size(400, 1600);
    addTearDown(tester.view.reset);
    return tester.pumpWidget(
      UncontrolledProviderScope(
        container: container,
        child: MaterialApp(
          theme: AppTheme.build(Brightness.light, accent: AppAccents.openlock),
          home: const AppPickerScreen(),
        ),
      ),
    );
  }

  const locked = LockConfig(lockedPackages: {'com.alpha'});

  test('locking the first app starts the monitor', () async {
    final container = await open();
    expect(bridge.serviceRunning, isFalse);

    await container
        .read(configControllerProvider.notifier)
        .toggleApp('com.alpha');

    expect(bridge.serviceRunning, isTrue);
  });

  test('opening OpenLock starts a monitor that Android stopped', () async {
    await open(stored: locked);
    expect(bridge.serviceRunning, isTrue);
  });

  test('the monitor stays off while nothing is locked', () async {
    await open();
    expect(bridge.serviceRunning, isFalse);
  });

  testWidgets('home says Guarding once the monitor runs', (tester) async {
    final container = await tester.runAsync(() => open(stored: locked));
    await pumpHome(tester, container!);
    await tester.pumpAndSettle();
    expect(find.text('Guarding'), findsOneWidget);
    expect(find.text('Your apps are not locked'), findsNothing);
  });

  testWidgets('home warns when a missing permission keeps apps open',
      (tester) async {
    final container = await tester.runAsync(
      () => open(
        permissions: stopped.copyWith(overlay: false),
        stored: locked,
      ),
    );
    await pumpHome(tester, container!);
    await tester.pumpAndSettle();
    expect(bridge.serviceRunning, isFalse);
    expect(find.text('Guarding'), findsNothing);
    expect(find.text('Not guarding'), findsOneWidget);
    expect(find.text('Your apps are not locked'), findsOneWidget);
  });
}
