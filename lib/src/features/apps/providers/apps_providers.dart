import 'package:flutter_riverpod/flutter_riverpod.dart';
import 'package:openlock/src/core/di.dart';
import 'package:openlock/src/core/interfaces/enforcement_bridge.dart';
import 'package:openlock/src/core/perf_log.dart';
import 'package:openlock/src/features/apps/services/app_icon_loader.dart';
import 'package:openlock/src/features/apps/services/app_list_filter.dart';
import 'package:openlock/src/features/enforcement/models/lock_config.dart';
import 'package:openlock/src/features/enforcement/providers/config_providers.dart';

/// The apps with a launcher icon, loaded from native, and again when a newly
/// installed one is locked.
final installedAppsProvider = FutureProvider<List<InstalledApp>>((ref) async {
  final bridge = ref.watch(enforcementBridgeProvider);
  final newApps = bridge.newAppLocks.listen((_) => ref.invalidateSelf());
  ref.onDispose(newApps.cancel);
  final apps = await bridge.getInstalledApps();
  PerfLog.mark('installed apps (${apps.length}) loaded');
  return apps;
});

/// Whether the picker also lists system apps without a launcher icon.
final showSystemAppsProvider = StateProvider<bool>((_) => false);

/// The apps without a launcher icon, loaded from native the first time they
/// are needed: they are the slower query and most users never lock one.
final appsWithoutLauncherProvider = FutureProvider<List<InstalledApp>>((
  ref,
) async {
  final apps =
      await ref.watch(enforcementBridgeProvider).getAppsWithoutLauncher();
  PerfLog.mark('apps without launcher (${apps.length}) loaded');
  return apps;
});

/// The installed app named [packageName], or null when there is none or the
/// lists are still loading.
final appByPackageProvider =
    Provider.autoDispose.family<InstalledApp?, String>((ref, packageName) {
  bool matches(InstalledApp app) => app.packageName == packageName;
  final launcher = ref.watch(installedAppsProvider).valueOrNull;
  if (launcher == null) return null;
  if (launcher.any(matches)) return launcher.firstWhere(matches);
  final others = ref.watch(appsWithoutLauncherProvider).valueOrNull;
  return others != null && others.any(matches)
      ? others.firstWhere(matches)
      : null;
});

/// The current search query in the app picker.
final appSearchQueryProvider = StateProvider<String>((_) => '');

/// Launcher icons, fetched per visible row and cached for the session.
final appIconLoaderProvider = Provider<AppIconLoader>(
  (ref) => AppIconLoader(ref.watch(enforcementBridgeProvider)),
);

/// What the app picker shows: the filtered, sorted rows and the counts in
/// its header.
final class AppListView {
  AppListView({
    required this.visible,
    required this.lockedCount,
    required this.total,
  });

  final List<InstalledApp> visible;
  final int lockedCount;
  final int total;

  /// Where each visible app is, by package name.
  late final Map<String, int> indexOf = {
    for (final (i, app) in visible.indexed) app.packageName: i,
  };
}

/// [AppListView] for the current apps, locked set and query. Recomputed only
/// when one of those changes, not on every rebuild of the picker.
final appListProvider = Provider<AsyncValue<AppListView>>((ref) {
  final withLauncher = ref.watch(installedAppsProvider);
  final lockedPackages = ref.watch(
    configControllerProvider.select(
      (config) => (config.valueOrNull ?? LockConfig.empty).lockedPackages,
    ),
  );
  final query = ref.watch(appSearchQueryProvider);
  final showSystemApps = ref.watch(showSystemAppsProvider);

  // A lock on an app without a launcher icon is listed even with the option
  // off, so those apps are loaded whenever the locked set holds one.
  final launcherApps = withLauncher.asData?.value;
  final launcherPackages = launcherApps?.map((a) => a.packageName).toSet();
  final needsSystemApps = showSystemApps ||
      (launcherPackages != null &&
          lockedPackages.any((p) => !launcherPackages.contains(p)));
  final withoutLauncher = needsSystemApps
      ? ref.watch(appsWithoutLauncherProvider)
      : const AsyncData(<InstalledApp>[]);

  final failure = [withLauncher, withoutLauncher].whereType<AsyncError>();
  if (failure.isNotEmpty) {
    return AsyncError(failure.first.error, failure.first.stackTrace);
  }
  if (launcherApps == null || !withoutLauncher.hasValue) {
    return const AsyncLoading();
  }
  final apps = AppListFilter.listed(
    withLauncher: launcherApps,
    withoutLauncher: withoutLauncher.requireValue,
    showSystemApps: showSystemApps,
    lockedPackages: lockedPackages,
  );
  return AsyncData(
    AppListView(
      visible: AppListFilter.apply(
        apps: apps,
        lockedPackages: lockedPackages,
        query: query,
      ),
      lockedCount: AppListFilter.lockedCount(
        apps: apps,
        lockedPackages: lockedPackages,
      ),
      total: apps.length,
    ),
  );
});
