import 'package:core_theme/core_theme.dart';
import 'package:core_ui/core_ui.dart';
import 'package:flutter/material.dart';
import 'package:openlock/src/core/interfaces/biometric_auth.dart';
import 'package:openlock/src/core/interfaces/config_file_store.dart';
import 'package:openlock/src/core/interfaces/enforcement_bridge.dart';
import 'package:openlock/src/core/widgets/screen_header.dart';

/// The whole app while an encrypted store cannot be read. It holds no
/// providers, so nothing reads or writes a store, and no PIN setup is offered.
/// Changing anything takes the phone's own screen lock: OpenLock's PIN may be
/// what cannot be read.
class StoresUnreadableApp extends StatelessWidget {
  const StoresUnreadableApp({
    required this.bridge,
    required this.configFile,
    required this.deviceOwner,
    required this.appearance,
    required this.restart,
    super.key,
  });

  final IEnforcementBridge bridge;
  final IConfigFileStore configFile;
  final IBiometricAuth deviceOwner;
  final AppearanceController appearance;

  /// Reads the stores again and shows whatever they allow.
  final Future<void> Function() restart;

  @override
  Widget build(BuildContext context) {
    return ListenableBuilder(
      listenable: appearance,
      builder: (context, _) => MaterialApp(
        title: 'OpenLock',
        theme: AppTheme.build(Brightness.light, accent: AppAccents.openlock),
        darkTheme: AppTheme.build(Brightness.dark, accent: AppAccents.openlock),
        themeMode: appearance.mode,
        debugShowCheckedModeBanner: false,
        home: _Notice(this),
      ),
    );
  }
}

class _Notice extends StatelessWidget {
  const _Notice(this.app);

  final StoresUnreadableApp app;

  Future<void> _reset(
    BuildContext context, {
    required String title,
    required String message,
    required bool keepConfig,
  }) async {
    if (!await app.deviceOwner.confirmDeviceOwner(reason: title)) return;
    if (!context.mounted) return;
    final confirmed = await showDialog<bool>(
      context: context,
      builder: (ctx) => AlertDialog(
        title: Text(title),
        content: Text(message),
        actions: [
          TextButton(
            onPressed: () => Navigator.pop(ctx, false),
            child: const Text('Cancel'),
          ),
          FilledButton(
            onPressed: () => Navigator.pop(ctx, true),
            child: const Text('Continue'),
          ),
        ],
      ),
    );
    if (confirmed != true) return;
    if (!keepConfig) await app.configFile.delete();
    await app.bridge.resetUnreadableStores();
    await app.restart();
  }

  @override
  Widget build(BuildContext context) {
    return Scaffold(
      body: SafeArea(
        child: PageList(
          children: [
            const ScreenHeader(eyebrow: 'Protection', title: 'OpenLock'),
            const AppBanner(
              kind: BannerKind.warning,
              icon: Icons.gpp_maybe_rounded,
              title: "Your lock settings can't be read",
              message: "Android's secure storage would not open them. OpenLock "
                  'has not changed anything, but apps may not be locked until '
                  'this is fixed. Restart your phone and try again first. If '
                  'that does not help, restore a backup or start over.',
            ),
            const SizedBox(height: AppSpacing.lg),
            VaultButton(label: 'Try again', onPressed: app.restart),
            const SizedBox(height: AppSpacing.sm),
            VaultButton(
              label: 'Restore from a backup',
              variant: VaultButtonVariant.secondary,
              onPressed: () => _reset(
                context,
                title: 'Restore from a backup?',
                message: 'OpenLock resets what it cannot read. You may be '
                    'asked to set a new PIN, then to restore your backup.',
                keepConfig: true,
              ),
            ),
            const SizedBox(height: AppSpacing.sm),
            VaultButton(
              label: 'Start over',
              variant: VaultButtonVariant.secondary,
              onPressed: () => _reset(
                context,
                title: 'Start over?',
                message: 'OpenLock resets what it cannot read and discards '
                    'your lock settings. No app is locked until you lock it '
                    'again.',
                keepConfig: false,
              ),
            ),
          ],
        ),
      ),
    );
  }
}
