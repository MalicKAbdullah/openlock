import 'package:core_theme/core_theme.dart';
import 'package:core_ui/core_ui.dart';
import 'package:flutter/material.dart';
import 'package:flutter_riverpod/flutter_riverpod.dart';
import 'package:go_router/go_router.dart';
import 'package:openlock/src/core/router/app_router.dart';
import 'package:openlock/src/core/widgets/screen_header.dart';
import 'package:openlock/src/features/enforcement/models/lock_config.dart';
import 'package:openlock/src/features/enforcement/providers/config_providers.dart';

/// Home while the stored settings cannot be read. Reached only past the
/// unlock gate; nothing changes until the user picks a way out.
class ConfigUnreadableScreen extends ConsumerWidget {
  const ConfigUnreadableScreen({super.key});

  Future<void> _startOver(BuildContext context, WidgetRef ref) async {
    final confirmed = await showDialog<bool>(
      context: context,
      builder: (ctx) => AlertDialog(
        title: const Text('Start over?'),
        content: const Text(
          'Empty settings replace the ones that cannot be read. No app is '
          'locked until you lock it again.',
        ),
        actions: [
          TextButton(
            onPressed: () => Navigator.pop(ctx, false),
            child: const Text('Cancel'),
          ),
          FilledButton(
            onPressed: () => Navigator.pop(ctx, true),
            child: const Text('Start over'),
          ),
        ],
      ),
    );
    if (confirmed != true) return;
    await ref.read(configControllerProvider.notifier).replace(LockConfig.empty);
  }

  @override
  Widget build(BuildContext context, WidgetRef ref) {
    return Scaffold(
      body: SafeArea(
        child: PageList(
          children: [
            const ScreenHeader(eyebrow: 'Protection', title: 'OpenLock'),
            const AppBanner(
              kind: BannerKind.warning,
              icon: Icons.gpp_maybe_rounded,
              title: "Your lock settings can't be read",
              message: "OpenLock can't open the file that holds your locked "
                  'apps and schedules, and has not changed it. Apps that were '
                  'being locked on this phone stay locked, with the PIN they '
                  'had. Restarting your phone may fix this. If it does not, '
                  'restore a backup or start over.',
            ),
            const SizedBox(height: AppSpacing.lg),
            VaultButton(
              label: 'Restore from a backup',
              onPressed: () => context.push(AppRoutes.backup),
            ),
            const SizedBox(height: AppSpacing.sm),
            VaultButton(
              label: 'Start over',
              variant: VaultButtonVariant.secondary,
              onPressed: () => _startOver(context, ref),
            ),
          ],
        ),
      ),
    );
  }
}
