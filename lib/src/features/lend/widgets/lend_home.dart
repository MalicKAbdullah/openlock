import 'package:core_theme/core_theme.dart';
import 'package:core_ui/core_ui.dart';
import 'package:flutter/material.dart';
import 'package:flutter_riverpod/flutter_riverpod.dart';
import 'package:go_router/go_router.dart';
import 'package:openlock/src/core/router/app_router.dart';
import 'package:openlock/src/core/widgets/screen_header.dart';
import 'package:openlock/src/features/apps/providers/apps_providers.dart';
import 'package:openlock/src/features/apps/widgets/app_icon.dart';
import 'package:openlock/src/features/lend/providers/lend_providers.dart';
import 'package:openlock/src/features/onboarding/providers/permissions_providers.dart';

/// The way into Lend mode from the home screen, while the phone is not lent.
class LendRow extends ConsumerWidget {
  const LendRow({super.key});

  @override
  Widget build(BuildContext context, WidgetRef ref) {
    final active = ref.watch(
      lendControllerProvider.select((s) => s.valueOrNull?.active),
    );
    if (active != false) return const SizedBox.shrink();
    return Padding(
      padding: const EdgeInsets.only(bottom: AppSpacing.smd),
      child: RowGroup(
        children: [
          DetailRow(
            leading: const IconBadge(icon: Icons.back_hand_outlined),
            title: 'Lend my phone',
            detail: 'Choose what opens, lock the rest',
            trailing: Icon(
              Icons.chevron_right_rounded,
              color: SuiteColors.of(context).textTertiary,
            ),
            onTap: () => context.push(AppRoutes.lend),
          ),
        ],
      ),
    );
  }
}

/// What the home screen shows while the phone is lent: what is open, the way
/// to end it, and whether notifications can still be read.
class LentCard extends ConsumerWidget {
  const LentCard({super.key});

  static String headline(int open) => switch (open) {
        0 => 'No apps open',
        1 => '1 app open',
        _ => '$open apps open',
      };

  @override
  Widget build(BuildContext context, WidgetRef ref) {
    final c = SuiteColors.of(context);
    final chosen = ref.watch(
      lendControllerProvider.select((s) => s.valueOrNull?.chosen),
    )!;
    final readable = ref.watch(
      permissionsControllerProvider.select(
        (s) => s.valueOrNull?.notificationAccess == false,
      ),
    );
    return Column(
      crossAxisAlignment: CrossAxisAlignment.stretch,
      children: [
        VaultCard(
          radius: AppSpacing.radiusXl,
          padding: const EdgeInsets.all(AppSpacing.lg),
          child: Column(
            crossAxisAlignment: CrossAxisAlignment.stretch,
            children: [
              Text(
                'Lend mode is on',
                style: AppTextStyles.label.copyWith(color: c.textSecondary),
              ),
              const SizedBox(height: AppSpacing.smd),
              Semantics(
                header: true,
                child: Text(
                  headline(chosen.length),
                  style: AppTextStyles.h1.copyWith(color: c.textPrimary),
                ),
              ),
              Text(
                'Everything else asks for your PIN',
                style: AppTextStyles.bodySmall.copyWith(color: c.textSecondary),
              ),
              if (chosen.isNotEmpty) ...[
                const SizedBox(height: AppSpacing.md),
                _ChosenIcons(chosen),
              ],
              const SizedBox(height: AppSpacing.lg),
              VaultButton(
                label: 'End lending',
                onPressed: () =>
                    ref.read(lendControllerProvider.notifier).end(),
              ),
            ],
          ),
        ),
        if (readable) ...[
          const SizedBox(height: AppSpacing.smd),
          RowGroup(
            children: [
              DetailRow(
                leading: const IconBadge(icon: Icons.notifications_outlined),
                title: 'Notifications can still be read',
                detail: 'Allow access to hide them while lent',
                trailing: Icon(
                  Icons.chevron_right_rounded,
                  color: c.textTertiary,
                ),
                onTap: () => ref
                    .read(permissionsControllerProvider.notifier)
                    .requestNotificationAccess(),
              ),
            ],
          ),
        ],
      ],
    );
  }
}

/// The icons of the [chosen] apps in one line; those that do not fit are
/// counted in a last badge.
class _ChosenIcons extends ConsumerWidget {
  const _ChosenIcons(this.chosen);

  final Set<String> chosen;

  @override
  Widget build(BuildContext context, WidgetRef ref) {
    final installed = ref.watch(installedAppsProvider).valueOrNull;
    if (installed == null) return const SizedBox(height: appIconSize);
    final apps = installed
        .where((app) => chosen.contains(app.packageName))
        .toList()
      ..sort((a, b) => a.labelKey.compareTo(b.labelKey));
    return Semantics(
      label: apps.map((app) => app.label).join(', '),
      child: ExcludeSemantics(
        child: LayoutBuilder(
          builder: (context, box) {
            const gap = AppSpacing.sm;
            final slots = (box.maxWidth + gap) ~/ (appIconSize + gap);
            final shown = chosen.length <= slots ? apps.length : slots - 1;
            return Row(
              children: [
                for (final (i, app) in apps.take(shown).indexed) ...[
                  if (i > 0) const SizedBox(width: gap),
                  AppIcon(app: app),
                ],
                if (chosen.length > slots) ...[
                  const SizedBox(width: gap),
                  IconBadge(monogram: '+${chosen.length - shown}'),
                ],
              ],
            );
          },
        ),
      ),
    );
  }
}
