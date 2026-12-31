import 'dart:convert';
import 'dart:io';

import 'package:flutter/material.dart';
import 'package:flutter/services.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:openlock/src/core/router/app_router.dart';
import 'package:openlock/src/features/enforcement/models/lock_config.dart';
import 'package:openlock/src/features/enforcement/providers/config_providers.dart';

import '../helpers/app_harness.dart';

/// Holds the `.olbackup` files in memory, so file reads and writes complete on
/// the test's clock.
final class _Disk extends IOOverrides {
  final Map<String, String> files = {};

  @override
  File createFile(String path) => path.endsWith('.olbackup')
      ? _MemoryFile(this, path)
      : super.createFile(path);
}

final class _MemoryFile implements File {
  _MemoryFile(this.disk, this.path);

  final _Disk disk;

  @override
  final String path;

  @override
  bool existsSync() => disk.files.containsKey(path);

  @override
  Future<String> readAsString({Encoding encoding = utf8}) async =>
      disk.files[path]!;

  @override
  Future<File> writeAsString(
    String contents, {
    FileMode mode = FileMode.write,
    Encoding encoding = utf8,
    bool flush = false,
  }) async {
    disk.files[path] = contents;
    return this;
  }

  @override
  dynamic noSuchMethod(Invocation invocation) => super.noSuchMethod(invocation);
}

void main() {
  const passphrase = 'correct horse';
  const path = '/documents/openlock_backup.olbackup';
  const saved = LockConfig(
    lockedPackages: {'com.chat'},
    randomizeKeypad: true,
  );
  const pathProvider = MethodChannel('plugins.flutter.io/path_provider');

  late _Disk disk;

  setUp(() {
    disk = _Disk();
    IOOverrides.global = disk;
    TestWidgetsFlutterBinding.ensureInitialized()
        .defaultBinaryMessenger
        .setMockMethodCallHandler(pathProvider, (_) async => '/documents');
  });

  tearDown(() {
    IOOverrides.global = null;
    TestWidgetsFlutterBinding.instance.defaultBinaryMessenger
        .setMockMethodCallHandler(pathProvider, null);
  });

  Future<AppHarness> openBackup(
    WidgetTester tester, {
    LockConfig config = saved,
  }) async {
    final app = AppHarness(tester);
    await app.startUnlocked(config: config);
    await app.open(AppRoutes.backup);
    return app;
  }

  Future<void> run(
    AppHarness app,
    String button,
    String result, {
    String using = passphrase,
  }) async {
    await app.type('Backup passphrase', using);
    await app.tester.tap(find.text(button));
    await app.pumpUntilFound(find.textContaining(result));
  }

  Future<void> export(AppHarness app) =>
      run(app, 'Export encrypted backup', 'Exported to $path');

  Future<void> restore(
    AppHarness app,
    String result, {
    String using = passphrase,
  }) =>
      run(app, 'Restore from backup', result, using: using);

  Future<void> change(AppHarness app) async {
    await app.tester.runAsync(
      () => app.container
          .read(configControllerProvider.notifier)
          .replace(const LockConfig(lockedPackages: {'com.game'})),
    );
    await app.tester.pumpAndSettle();
    app.bridge.lastPushedConfig = null;
  }

  testWidgets('a passphrase under eight characters exports nothing',
      (tester) async {
    final app = await openBackup(tester);
    await run(
      app,
      'Export encrypted backup',
      'Use a passphrase of at least 8 characters',
      using: 'seven77',
    );

    expect(disk.files, isEmpty);
  });

  testWidgets('the exported file does not show what is locked', (tester) async {
    final app = await openBackup(tester);
    await export(app);

    expect(disk.files.keys, [path]);
    expect(disk.files[path], isNot(contains('com.chat')));
    expect(disk.files[path], isNot(contains(passphrase)));
  });

  testWidgets('restoring brings the settings back and updates the monitor',
      (tester) async {
    final app = await openBackup(tester);
    await export(app);
    await change(app);

    await restore(app, 'Backup restored');

    expect((await app.storedConfig()).toJson(), saved.toJson());
    expect(app.bridge.lastPushedConfig!['lockedPackages'], ['com.chat']);
  });

  testWidgets('a wrong passphrase restores nothing', (tester) async {
    final app = await openBackup(tester);
    await export(app);
    await change(app);

    await restore(app, 'Wrong passphrase', using: 'wrong horse');

    expect((await app.storedConfig()).lockedPackages, {'com.game'});
    expect(app.bridge.lastPushedConfig, isNull);
  });

  testWidgets('restoring without a backup file says so', (tester) async {
    final app = await openBackup(tester);
    await restore(app, 'No backup file found to import');

    expect((await app.storedConfig()).toJson(), saved.toJson());
  });

  for (final (what, content, message) in [
    ('a damaged file', 'not a backup', 'That file is not a valid backup'),
    (
      'a backup from a newer version',
      jsonEncode({
        'formatVersion': 2,
        'salt': '',
        'nonce': '',
        'ciphertext': '',
      }),
      'Backup from a newer version',
    ),
  ]) {
    testWidgets('$what is refused and the settings stay', (tester) async {
      final app = await openBackup(tester);
      disk.files[path] = content;

      await restore(app, message);

      expect((await app.storedConfig()).toJson(), saved.toJson());
    });
  }

  testWidgets(
      'with unreadable settings there is no export, and restoring replaces '
      'them', (tester) async {
    final first = await openBackup(tester);
    await export(first);
    await tester.pumpWidget(const SizedBox());

    final app = AppHarness(tester);
    await app.files.write(Uint8List.fromList([1, 2, 3]));
    await app.startUnlocked();
    await app.open(AppRoutes.backup);
    expect(find.text('Export encrypted backup'), findsNothing);

    await restore(app, 'Backup restored');

    expect((await app.storedConfig()).toJson(), saved.toJson());
    expect(app.bridge.lastPushedConfig!['lockedPackages'], ['com.chat']);
    expect(find.text('Export encrypted backup'), findsOneWidget);
  });
}
