import 'package:core_theme/core_theme.dart';
import 'package:core_update/core_update.dart';
import 'package:flutter/material.dart';
import 'package:flutter_riverpod/flutter_riverpod.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:openlock/src/core/di.dart';
import 'package:openlock/src/features/settings/screens/settings_screen.dart';
import 'helpers/fakes.dart';

class _FakeUpdates implements IUpdateService {
  _FakeUpdates(this.result);
  final UpdateCheck result;
  UpdateInfo? opened;
  @override
  Future<UpdateCheck> check() async => result;
  @override
  Future<bool> openDownload(UpdateInfo info) async {
    opened = info;
    return true;
  }
}

const _info = UpdateInfo(
  version: '9.9.9',
  notes: '',
  downloadUrl: 'https://example.test/app.apk',
  releaseUrl: 'https://example.test/release',
);

Future<_FakeUpdates> _pumpTile(WidgetTester tester, UpdateCheck result) async {
  final updates = _FakeUpdates(result);
  await tester.pumpWidget(
    ProviderScope(
      overrides: [
        updateServiceProvider.overrideWithValue(updates),
        secureStorageProvider.overrideWithValue(FakeSecureStorage()),
      ],
      child: MaterialApp(
        theme: AppTheme.build(Brightness.light, accent: AppAccents.openlock),
        home: const Scaffold(body: SingleChildScrollView(child: UpdateTiles())),
      ),
    ),
  );
  await tester.pumpAndSettle();
  await tester.tap(find.text('Check now'));
  await tester.pumpAndSettle();
  return updates;
}

void main() {
  testWidgets('Check now says a failed check failed, with the reason', (
    tester,
  ) async {
    await _pumpTile(tester, const UpdateCheckFailed('No internet connection.'));
    expect(
      find.text("Couldn't check for updates. No internet connection."),
      findsOneWidget,
    );
    expect(find.text("You're on the latest version."), findsNothing);
    expect(find.text('Update'), findsNothing);
  });

  testWidgets('Check now says up to date only when it is', (tester) async {
    await _pumpTile(tester, const UpToDate());
    expect(find.text("You're on the latest version."), findsOneWidget);
    expect(find.text('Update'), findsNothing);
  });

  testWidgets('Check now offers the update when one is available', (
    tester,
  ) async {
    final updates = await _pumpTile(tester, const UpdateAvailable(_info));
    expect(find.text('Version 9.9.9 is available.'), findsOneWidget);
    await tester.tap(find.text('Update'));
    await tester.pump();
    expect(updates.opened, same(_info));
  });
}
