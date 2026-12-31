import 'package:openlock/src/core/interfaces/enforcement_bridge.dart';

/// Pure search / sort helpers for the app picker, kept out of the widget so
/// they can be tested directly.
abstract final class AppListFilter {
  /// The apps the picker can list: [withLauncher], plus [withoutLauncher]
  /// (system apps such as Package Installer) when [showSystemApps] is on. A
  /// locked app without a launcher icon is listed regardless, so a lock
  /// never disappears from view.
  static List<InstalledApp> listed({
    required List<InstalledApp> withLauncher,
    required List<InstalledApp> withoutLauncher,
    required bool showSystemApps,
    required Set<String> lockedPackages,
  }) =>
      [
        ...withLauncher,
        for (final app in withoutLauncher)
          if (showSystemApps || lockedPackages.contains(app.packageName)) app,
      ];

  /// The [apps] whose label or package name holds [query], in any case.
  static List<InstalledApp> matching(List<InstalledApp> apps, String query) {
    final q = query.trim().toLowerCase();
    return q.isEmpty
        ? List<InstalledApp>.of(apps)
        : apps
            .where((a) => a.labelKey.contains(q) || a.packageKey.contains(q))
            .toList();
  }

  /// The apps [matching] [query], sorted: locked apps first, then alphabetically by label
  /// (case-insensitive), with package name as a stable tiebreaker.
  static List<InstalledApp> apply({
    required List<InstalledApp> apps,
    required Set<String> lockedPackages,
    String query = '',
  }) {
    final filtered = matching(apps, query);
    filtered.sort((a, b) {
      final aLocked = lockedPackages.contains(a.packageName);
      final bLocked = lockedPackages.contains(b.packageName);
      if (aLocked != bLocked) return aLocked ? -1 : 1;
      final byLabel = a.labelKey.compareTo(b.labelKey);
      if (byLabel != 0) return byLabel;
      return a.packageName.compareTo(b.packageName);
    });
    return filtered;
  }

  /// How many of [apps] are currently locked.
  static int lockedCount({
    required List<InstalledApp> apps,
    required Set<String> lockedPackages,
  }) =>
      apps.where((a) => lockedPackages.contains(a.packageName)).length;
}
