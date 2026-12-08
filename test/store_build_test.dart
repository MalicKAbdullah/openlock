import 'package:openlock/src/core/di.dart';
import 'package:openlock/src/core/store_build.dart';
import 'package:core_update/core_update.dart';
import 'package:flutter_riverpod/flutter_riverpod.dart';
import 'package:flutter_test/flutter_test.dart';
import 'helpers/fakes.dart';

class _CountingUpdates implements IUpdateService {
  int checks = 0;
  @override
  Future<UpdateCheck> check() async {
    checks++;
    return const UpToDate();
  }

  @override
  Future<bool> openDownload(UpdateInfo info) async => true;
}

/// Run twice in CI: plain, and with `--dart-define=OFFLYNE_STORE=fdroid`.
void main() {
  test('update requests are made only outside the store build', () async {
    final updates = _CountingUpdates();
    final container = ProviderContainer(
      overrides: [
        updateServiceProvider.overrideWithValue(updates),
        secureStorageProvider.overrideWithValue(FakeSecureStorage()),
      ],
    );
    addTearDown(container.dispose);
    await container.read(updateCheckProvider.future);
    expect(updates.checks, kStoreBuild ? 0 : 1);
  });

  group('the background check surfaces only an available update', () {
    const info = UpdateInfo(
      version: '9.9.9',
      notes: '',
      downloadUrl: 'https://example.test/app.apk',
      releaseUrl: 'https://example.test/release',
    );

    Future<UpdateInfo?> run(UpdateCheck result) async {
      final container = ProviderContainer(
        overrides: [
          updateServiceProvider.overrideWithValue(_FakeUpdates(result)),
          secureStorageProvider.overrideWithValue(FakeSecureStorage()),
        ],
      );
      addTearDown(container.dispose);
      return container.read(updateCheckProvider.future);
    }

    test('an available update is shown', () async {
      expect(await run(const UpdateAvailable(info)),
          kStoreBuild ? isNull : same(info));
    });

    test('up to date shows nothing', () async {
      expect(await run(const UpToDate()), isNull);
    });

    test('a failed check shows nothing', () async {
      expect(await run(const UpdateCheckFailed('No internet connection.')),
          isNull);
    });
  });
}

class _FakeUpdates implements IUpdateService {
  _FakeUpdates(this.result);
  final UpdateCheck result;
  @override
  Future<UpdateCheck> check() async => result;
  @override
  Future<bool> openDownload(UpdateInfo info) async => true;
}
