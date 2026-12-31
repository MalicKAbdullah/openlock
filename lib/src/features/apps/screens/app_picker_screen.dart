import 'package:core_theme/core_theme.dart';
import 'package:core_ui/core_ui.dart';
import 'package:core_update/core_update.dart';
import 'package:flutter/material.dart';
import 'package:flutter_riverpod/flutter_riverpod.dart';
import 'package:openlock/src/core/di.dart';
import 'package:openlock/src/core/interfaces/enforcement_bridge.dart';
import 'package:openlock/src/core/store_build.dart';
import 'package:go_router/go_router.dart';
import 'package:openlock/src/core/router/app_router.dart';
import 'package:openlock/src/features/onboarding/providers/permissions_providers.dart';
import 'package:openlock/src/core/widgets/screen_header.dart';
import 'package:openlock/src/features/apps/providers/apps_providers.dart';
import 'package:openlock/src/features/apps/widgets/app_icon.dart';
import 'package:openlock/src/features/apps/widgets/home_star_card.dart';
import 'package:openlock/src/features/enforcement/models/lock_config.dart';
import 'package:openlock/src/features/enforcement/models/relock_policy.dart';
import 'package:openlock/src/features/enforcement/providers/config_providers.dart';
import 'package:openlock/src/features/intruder/providers/intruder_providers.dart';
import 'package:openlock/src/features/lend/providers/lend_providers.dart';
import 'package:openlock/src/features/lend/widgets/lend_home.dart';

class AppPickerScreen extends ConsumerStatefulWidget {
  const AppPickerScreen({super.key});

  @override
  ConsumerState<AppPickerScreen> createState() => _AppPickerScreenState();
}

class _AppPickerScreenState extends ConsumerState<AppPickerScreen> {
  /// Every lock change re-sorts the list, which asks for all visible rows
  /// again. Flutter leaves a row alone only when it is handed the same widget.
  final Expando<_AppTile> _tiles = Expando();

  /// Rows shown while the installed apps load; enough to fill the screen
  /// below the header.
  static const _skeletonRows = 8;

  @override
  Widget build(BuildContext context) {
    final list = ref.watch(appListProvider);
    final view = list.valueOrNull;
    final rowCount = switch (list) {
      AsyncData(:final value) =>
        value.visible.isEmpty ? 1 : value.visible.length,
      AsyncError() => 1,
      _ => _skeletonRows,
    };

    return Scaffold(
      body: SafeArea(
        bottom: false,
        child: Center(
          child: ConstrainedBox(
            constraints: const BoxConstraints(maxWidth: 640),
            child: ListView.builder(
              padding: const EdgeInsets.fromLTRB(
                AppSpacing.gutter,
                AppSpacing.md,
                AppSpacing.gutter,
                AppSpacing.xl,
              ),
              // Header blocks first, then one lazily built row per app. The
              // header never waits for the app list; only the rows do.
              itemCount: _header.length + rowCount,
              // Locking an app moves it to the top. Its row moves with it, so
              // the rows it passes keep their icons and switches.
              findChildIndexCallback: (key) {
                final i = view?.indexOf[(key as ValueKey<String>).value];
                return i == null ? null : _header.length + i;
              },
              itemBuilder: (context, index) {
                if (index < _header.length) return _header[index];
                final i = index - _header.length;
                if (list.hasError) {
                  return const AppEmptyState(
                    compact: true,
                    icon: Icons.error_outline_rounded,
                    title: 'Could not load apps',
                    message:
                        'The list of installed apps is unavailable right now.',
                  );
                }
                if (view == null) {
                  return GroupedRowItem(
                    isFirst: i == 0,
                    isLast: i == rowCount - 1,
                    child: const _AppTileSkeleton(),
                  );
                }
                if (view.visible.isEmpty) {
                  return const AppEmptyState(
                    compact: true,
                    icon: Icons.search_off_rounded,
                    title: 'No apps match',
                    message: 'Try a different name.',
                  );
                }
                final app = view.visible[i];
                return GroupedRowItem(
                  key: ValueKey(app.packageName),
                  isFirst: i == 0,
                  isLast: i == view.visible.length - 1,
                  child: _tiles[app] ??= _AppTile(app: app),
                );
              },
            ),
          ),
        ),
      ),
    );
  }

  /// The blocks above the apps. Each watches only what it shows, so locking
  /// an app leaves the others alone.
  static const List<Widget> _header = [
    ScreenHeader(eyebrow: 'Protection', title: 'OpenLock'),
    Column(
      crossAxisAlignment: CrossAxisAlignment.stretch,
      children: [
        if (!kStoreBuild) _UpdateBannerCard(),
        HomeStarCard(),
        _ProtectionOffBanner(),
        _Hero(),
      ],
    ),
    Padding(
      padding: EdgeInsets.only(top: AppSpacing.smd),
      child: Column(
        crossAxisAlignment: CrossAxisAlignment.stretch,
        children: [
          LendRow(),
          _LockNewAppsTile(),
          SizedBox(height: AppSpacing.smd),
          _ShowSystemAppsTile(),
        ],
      ),
    ),
    _AppSearch(),
    _LockedCount(),
  ];
}

class _AppSearch extends ConsumerWidget {
  const _AppSearch();

  @override
  Widget build(BuildContext context, WidgetRef ref) {
    return Column(
      crossAxisAlignment: CrossAxisAlignment.stretch,
      children: [
        const SectionLead('Apps'),
        AppSearchField(
          hint: 'Search apps',
          onChanged: (value) =>
              ref.read(appSearchQueryProvider.notifier).state = value,
        ),
      ],
    );
  }
}

class _LockedCount extends ConsumerWidget {
  const _LockedCount();

  @override
  Widget build(BuildContext context, WidgetRef ref) {
    final count = ref.watch(
      appListProvider.select((list) => list.valueOrNull?.lockedCount),
    );
    return Padding(
      padding: const EdgeInsets.fromLTRB(
        AppSpacing.xs,
        AppSpacing.md,
        AppSpacing.xs,
        AppSpacing.sm,
      ),
      child: Text(
        count == null ? '' : '$count locked',
        style: AppTextStyles.label.copyWith(
          color: SuiteColors.of(context).textSecondary,
        ),
      ),
    );
  }
}

/// The card at the top: what is open while the phone is lent, what is guarded
/// otherwise.
class _Hero extends ConsumerWidget {
  const _Hero();

  @override
  Widget build(BuildContext context, WidgetRef ref) =>
      ref.watch(_lentProvider) ? const LentCard() : const _ProtectionHero();
}

final _lentProvider = Provider.autoDispose<bool>(
  (ref) => ref.watch(
    lendControllerProvider.select((s) => s.valueOrNull?.active == true),
  ),
);

/// Whether the monitor is running and able to lock; null until known.
final _guardingProvider = Provider.autoDispose<bool?>((ref) {
  final states = ref.watch(permissionsControllerProvider);
  if (states.hasError) return false;
  return states.valueOrNull?.protectionActive;
});

/// Says that locked apps open freely, and leads to what is missing.
class _ProtectionOffBanner extends ConsumerWidget {
  const _ProtectionOffBanner();

  @override
  Widget build(BuildContext context, WidgetRef ref) {
    final enforces = ref.watch(_lentProvider) ||
        ref.watch(
          configControllerProvider.select(
            (c) => c.valueOrNull?.enforces ?? false,
          ),
        );
    if (!enforces || ref.watch(_guardingProvider) != false) {
      return const SizedBox.shrink();
    }
    return Padding(
      padding: const EdgeInsets.only(bottom: AppSpacing.smd),
      child: AppBanner(
        kind: BannerKind.warning,
        icon: Icons.gpp_maybe_rounded,
        title: 'Your apps are not locked',
        message: 'Protection is off. Tap to turn it on.',
        onTap: () => context.push(AppRoutes.permissions),
      ),
    );
  }
}

/// The dashboard hero: how many apps are guarded, with schedules, intruder
/// events and the relock rule that explain the protection beneath it.
class _ProtectionHero extends ConsumerWidget {
  const _ProtectionHero();

  @override
  Widget build(BuildContext context, WidgetRef ref) {
    final config =
        ref.watch(configControllerProvider).valueOrNull ?? LockConfig.empty;
    // Both null until the installed apps have loaded.
    final (lockedCount, total) = ref.watch(
      appListProvider.select(
        (list) => (list.valueOrNull?.lockedCount, list.valueOrNull?.total),
      ),
    );
    final c = SuiteColors.of(context);
    final intruders = ref.watch(intruderControllerProvider).valueOrNull;
    final activeSchedules = config.schedules.where((s) => s.enabled).length;
    // Until the app list arrives, the configured set is the best answer.
    final anyLocked = (lockedCount ?? config.lockedPackages.length) > 0;
    final guarding = ref.watch(_guardingProvider);
    return HeroMetricCard(
      label: 'Protected apps',
      trailing: switch ((anyLocked, guarding)) {
        (false, _) =>
          _GuardPill(label: 'Nothing locked', color: c.textSecondary),
        (true, true) => _GuardPill(
            label: 'Guarding',
            color: c.positive,
            background: c.positiveContainer,
            locked: true,
          ),
        (true, false) => _GuardPill(label: 'Not guarding', color: c.negative),
        (true, null) => null,
      },
      value: ValueText(
        lockedCount == null ? '-' : '$lockedCount',
        style: AppTextStyles.hero.copyWith(color: c.textPrimary),
      ),
      deltaCaption: total == null
          ? 'Counting installed apps'
          : 'of $total installed apps',
      footer: [
        StatTile(label: 'Schedules', value: '$activeSchedules on'),
        StatTile(
          label: 'Intruders',
          value: intruders == null ? '-' : '${intruders.length}',
          valueColor: (intruders?.isNotEmpty ?? false) ? c.negative : null,
        ),
        StatTile(
          label: 'Relock',
          value: switch (config.relock.mode) {
            RelockMode.immediately => 'On exit',
            RelockMode.onScreenOff => 'Screen off',
            RelockMode.afterTimeout => '${config.relock.timeout.inMinutes} min',
          },
        ),
      ],
    );
  }
}

class _GuardPill extends StatelessWidget {
  const _GuardPill({
    required this.label,
    required this.color,
    this.background,
    this.locked = false,
  });

  final String label;
  final Color color;
  final Color? background;
  final bool locked;

  @override
  Widget build(BuildContext context) {
    final c = SuiteColors.of(context);
    return DecoratedBox(
      decoration: ShapeDecoration(
        color: background ?? c.surfaceAlt,
        shape: const StadiumBorder(),
      ),
      child: Padding(
        padding: const EdgeInsets.symmetric(horizontal: 12, vertical: 6),
        child: Row(
          mainAxisSize: MainAxisSize.min,
          children: [
            Icon(
              locked ? Icons.lock_rounded : Icons.lock_open_rounded,
              size: 16,
              color: color,
            ),
            const SizedBox(width: 6),
            Text(
              label,
              style: AppTextStyles.labelStrong.copyWith(color: color),
            ),
          ],
        ),
      ),
    );
  }
}

class _LockNewAppsTile extends ConsumerWidget {
  const _LockNewAppsTile();

  @override
  Widget build(BuildContext context, WidgetRef ref) {
    final locksNewApps = ref.watch(
      configControllerProvider.select(
        (config) => (config.valueOrNull ?? LockConfig.empty).lockNewApps,
      ),
    );
    void set(bool value) =>
        ref.read(configControllerProvider.notifier).setLockNewApps(value);
    return RowGroup(
      children: [
        AppListRow(
          leading: const IconBadge(icon: Icons.new_releases_outlined),
          title: 'Lock newly installed apps',
          subtitle: 'Guard apps you install later',
          trailing: Switch(value: locksNewApps, onChanged: set),
          onTap: () => set(!locksNewApps),
        ),
      ],
    );
  }
}

class _ShowSystemAppsTile extends ConsumerWidget {
  const _ShowSystemAppsTile();

  @override
  Widget build(BuildContext context, WidgetRef ref) {
    final shown = ref.watch(showSystemAppsProvider);
    void set(bool value) =>
        ref.read(showSystemAppsProvider.notifier).state = value;
    return RowGroup(
      children: [
        AppListRow(
          leading: const IconBadge(icon: Icons.settings_applications_outlined),
          title: 'Show system apps',
          subtitle: 'Apps without a launcher icon',
          trailing: Switch(value: shown, onChanged: set),
          onTap: () => set(!shown),
        ),
      ],
    );
  }
}

class _AppTile extends ConsumerWidget {
  const _AppTile({required this.app});

  final InstalledApp app;

  /// Locking an app that could lock the user out of the phone asks first;
  /// unlocking never does.
  Future<void> _toggle(
    BuildContext context,
    WidgetRef ref, {
    required bool locked,
  }) async {
    final risk = app.lockoutRisk;
    if (risk != null && !locked) {
      final confirmed = await showDialog<bool>(
        context: context,
        builder: (ctx) => AlertDialog(
          title: Text('Lock ${app.label}?'),
          content: Text(
            '${risk.description} Locking it can lock you out of your phone: '
            'the lock screen would appear every time you use it.',
          ),
          actions: [
            TextButton(
              onPressed: () => Navigator.pop(ctx, false),
              child: const Text('Cancel'),
            ),
            FilledButton(
              onPressed: () => Navigator.pop(ctx, true),
              child: const Text('Lock anyway'),
            ),
          ],
        ),
      );
      if (confirmed != true) return;
    }
    await ref
        .read(configControllerProvider.notifier)
        .toggleApp(app.packageName);
  }

  @override
  Widget build(BuildContext context, WidgetRef ref) {
    final c = SuiteColors.of(context);
    final (locked, hidesNotifications) = ref.watch(
      configControllerProvider.select((state) {
        final config = state.valueOrNull ?? LockConfig.empty;
        return (
          config.lockedPackages.contains(app.packageName),
          config.hidesNotificationsFor(app.packageName),
        );
      }),
    );
    void toggle() => _toggle(context, ref, locked: locked);
    return Column(
      crossAxisAlignment: CrossAxisAlignment.stretch,
      children: [
        AppListRow(
          onTap: toggle,
          leading: AppIcon(app: app),
          title: app.label,
          subtitle: app.packageName,
          trailing: Switch(value: locked, onChanged: (_) => toggle()),
        ),
        // Per-app notification-hiding override, only meaningful once the app is
        // locked. Reflects the effective choice (override, else the global
        // default) and writes an explicit per-app override. Inset like
        // AppListRow, so it starts under the app's name, its switch lines up
        // under the lock switch, and the label wraps rather than pushing the
        // switch out of the card.
        if (locked)
          Padding(
            padding: const EdgeInsets.fromLTRB(
              AppSpacing.md + appIconSize + AppSpacing.smd + 2,
              0,
              AppSpacing.md,
              AppSpacing.sm,
            ),
            child: Row(
              children: [
                Icon(
                  Icons.notifications_off_outlined,
                  size: 18,
                  color: c.textSecondary,
                ),
                const SizedBox(width: AppSpacing.sm),
                Expanded(
                  child: Text(
                    'Hide notifications',
                    style: AppTextStyles.bodySmall.copyWith(
                      color: c.textSecondary,
                    ),
                  ),
                ),
                const SizedBox(width: AppSpacing.smd),
                Switch(
                  value: hidesNotifications,
                  onChanged: (value) => ref
                      .read(configControllerProvider.notifier)
                      .setNotificationOverride(app.packageName, value),
                ),
              ],
            ),
          ),
      ],
    );
  }
}

/// An [_AppTile] while the installed apps load: built from the same row so
/// it has exactly the same height, with the text left blank.
class _AppTileSkeleton extends StatelessWidget {
  const _AppTileSkeleton();

  @override
  Widget build(BuildContext context) {
    return const AppListRow(
      leading: Skeleton(width: appIconSize, height: appIconSize, radius: 12),
      title: '',
      subtitle: '',
      trailing: Visibility(
        visible: false,
        maintainSize: true,
        maintainAnimation: true,
        maintainState: true,
        child: Switch(value: false, onChanged: null),
      ),
    );
  }
}

/// "Update available" card, shown when a newer GitHub release exists and the
/// user hasn't dismissed it this session.
class _UpdateBannerCard extends ConsumerWidget {
  const _UpdateBannerCard();

  @override
  Widget build(BuildContext context, WidgetRef ref) {
    final info = ref.watch(updateCheckProvider).valueOrNull;
    final dismissed = ref.watch(updateDismissedProvider);
    if (info == null || dismissed) return const SizedBox.shrink();
    return Padding(
      padding: const EdgeInsets.only(bottom: AppSpacing.smd),
      child: UpdateBanner(
        info: info,
        onUpdate: () => ref.read(updateServiceProvider).openDownload(info),
        onDismiss: () =>
            ref.read(updateDismissedProvider.notifier).state = true,
      ),
    );
  }
}
