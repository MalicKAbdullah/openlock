import 'package:core_star/core_star.dart';
import 'package:core_theme/core_theme.dart';
import 'package:core_update/core_update.dart';
import 'package:flutter/material.dart';
import 'package:flutter_riverpod/flutter_riverpod.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:openlock/src/core/di.dart';
import 'package:openlock/src/core/interfaces/enforcement_bridge.dart';
import 'package:openlock/src/core/store_build.dart';
import 'package:openlock/src/features/apps/providers/star_ready_provider.dart';
import 'package:openlock/src/features/apps/screens/app_picker_screen.dart';
import 'package:openlock/src/features/enforcement/models/lock_config.dart';
import 'package:openlock/src/features/settings/screens/settings_screen.dart';
import 'package:shared_preferences/shared_preferences.dart';

import 'helpers/fakes.dart';

const _title = 'OpenLock is free, with no ads or tracking.';

class _Updates implements IUpdateService {
  _Updates(this.result);
  final UpdateCheck result;
  @override
  Future<UpdateCheck> check() async => result;
  @override
  Future<bool> openDownload(UpdateInfo info) async => true;
}

class _MemoryStarStore implements StarStore {
  String? value;
  @override
  Future<String?> read() async => value;
  @override
  Future<void> write(String value) async => this.value = value;
}

const _update = UpdateAvailable(
  UpdateInfo(
    version: '9.9.9',
    notes: '',
    downloadUrl: 'https://example.test/app.apk',
    releaseUrl: 'https://example.test/release',
  ),
);

void main() {
  late FakeEnforcementBridge bridge;
  late FakeConfigFileStore files;
  late FakeSecureStorage storage;
  late List<Uri> opened;
  late UpdateCheck update;

  setUp(() {
    SharedPreferences.setMockInitialValues({});
    bridge = FakeEnforcementBridge(
      apps: [
        InstalledApp(packageName: 'com.alpha', label: 'Alpha', versionCode: 1),
      ],
    );
    files = FakeConfigFileStore();
    storage = FakeSecureStorage();
    opened = [];
    update = const UpToDate();
  });

  Future<ProviderContainer> start(
    WidgetTester tester, {
    Widget home = const AppPickerScreen(),
    Set<String> locked = const {'com.alpha'},
  }) async {
    tester.view.devicePixelRatio = 1;
    tester.view.physicalSize = const Size(400, 2400);
    addTearDown(tester.view.reset);
    final appearance = await AppearanceController.load();
    final container = ProviderContainer(
      overrides: [
        enforcementBridgeProvider.overrideWithValue(bridge),
        secureStorageProvider.overrideWithValue(storage),
        configFileStoreProvider.overrideWithValue(files),
        updateServiceProvider.overrideWithValue(_Updates(update)),
        biometricAuthProvider.overrideWithValue(FakeBiometricAuth()),
        appearanceProvider.overrideWithValue(appearance),
        starPromptProvider.overrideWith(
          (ref) => StarPrompt(
            const StarProject(
              appName: 'OpenLock',
              owner: 'MalicKAbdullah',
              repo: 'openlock',
            ),
            store: _MemoryStarStore(),
            installTime: () async => DateTime(2000),
            launch: (link) async {
              opened.add(link);
              return true;
            },
          ),
        ),
      ],
    );
    addTearDown(container.dispose);
    await tester.runAsync(
      () => container
          .read(configRepositoryProvider)
          .save(LockConfig(lockedPackages: locked)),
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
    // Config decryption runs outside the fake clock.
    await tester.runAsync(() => Future<void>.delayed(Duration.zero));
    await tester.pumpAndSettle();
    return container;
  }

  group('ready for the star card', () {
    testWidgets('with an app locked and protection active', (tester) async {
      final container = await start(tester);
      expect(container.read(starReadyProvider), isTrue);
      expect(find.text(_title), findsOneWidget);
    });

    testWidgets('not with nothing locked', (tester) async {
      final container = await start(tester, locked: {});
      expect(container.read(starReadyProvider), isFalse);
      expect(find.text(_title), findsNothing);
    });

    for (final (name, off) in [
      ('usage access', (PermissionStates p) => p.copyWith(usageAccess: false)),
      ('the overlay', (PermissionStates p) => p.copyWith(overlay: false)),
      (
        'the monitor',
        (PermissionStates p) => p.copyWith(serviceRunning: false),
      ),
    ]) {
      testWidgets('not without $name', (tester) async {
        bridge.permissions = off(bridge.permissions);
        final container = await start(tester);
        expect(container.read(starReadyProvider), isFalse);
        expect(find.text(_title), findsNothing);
      });
    }

    testWidgets('once protection is back when the app resumes', (tester) async {
      bridge.permissions = bridge.permissions.copyWith(serviceRunning: false);
      await start(tester);
      bridge.permissions = bridge.permissions.copyWith(serviceRunning: true);
      tester.binding.handleAppLifecycleStateChanged(AppLifecycleState.resumed);
      await tester.pumpAndSettle();
      expect(find.text(_title), findsOneWidget);
    });

    testWidgets('not beside the update banner', (tester) async {
      update = _update;
      await start(tester);
      // The test font draws every glyph a full em wide, which overflows the
      // shared banner's button row.
      tester.takeException();
      // A store build has no banner to yield to.
      expect(find.text(_title), kStoreBuild ? findsOneWidget : findsNothing);
      if (!kStoreBuild) {
        await tester.tap(find.text('Remind later'));
        await tester.pumpAndSettle();
        expect(find.text(_title), findsOneWidget);
      }
    });
  });

  testWidgets('Settings has the row, opening this repository', (tester) async {
    await start(tester, home: const SettingsScreen());
    // The section holds update rows only where the build has an updater.
    expect(
      find.text(kStoreBuild ? 'About' : 'Updates and about'),
      findsNWidgets(kStoreBuild ? 2 : 1),
    );
    await tester.tap(find.text('Star on GitHub'));
    await tester.pumpAndSettle();
    expect(
      opened,
      [Uri.parse('https://github.com/MalicKAbdullah/openlock')],
    );
  });
}
