import 'dart:async';

import 'package:core_theme/core_theme.dart';
import 'package:core_ui/core_ui.dart';
import 'package:flutter/material.dart';
import 'package:flutter/services.dart';
import 'package:flutter_riverpod/flutter_riverpod.dart';
import 'package:go_router/go_router.dart';
import 'package:openlock/src/core/interfaces/enforcement_bridge.dart';
import 'package:openlock/src/core/router/app_router.dart';
import 'package:openlock/src/core/widgets/screen_header.dart';
import 'package:openlock/src/features/apps/providers/apps_providers.dart';
import 'package:openlock/src/features/apps/services/app_list_filter.dart';
import 'package:openlock/src/features/apps/widgets/app_icon.dart';
import 'package:openlock/src/features/lend/models/lend_state.dart';
import 'package:openlock/src/features/lend/providers/lend_providers.dart';

/// Chooses the apps that open while the phone is lent, and starts lending.
class LendScreen extends ConsumerStatefulWidget {
  const LendScreen({super.key});

  @override
  ConsumerState<LendScreen> createState() => _LendScreenState();
}

class _LendScreenState extends ConsumerState<LendScreen> {
  final _search = TextEditingController();
  bool _starting = false;

  /// Null until the apps and the last choice are both here.
  Set<String>? _selected;

  /// The apps in the order shown, and the list they were ordered from. Ticking
  /// does not reorder: a row must not move from under the finger.
  List<InstalledApp> _ordered = const [];
  List<InstalledApp>? _orderedFrom;

  @override
  void dispose() {
    _search.dispose();
    super.dispose();
  }

  void _order(List<InstalledApp> apps, LendState lend) {
    if (identical(apps, _orderedFrom)) return;
    _orderedFrom = apps;
    final selected = _selected ??= lend.initialSelection;
    _ordered = AppListFilter.apply(apps: apps, lockedPackages: selected);
  }

  void _toggle(String packageName) => setState(() {
        final selected = _selected!;
        if (!selected.remove(packageName)) selected.add(packageName);
      });

  Future<void> _start(Set<String> packages) async {
    setState(() => _starting = true);
    try {
      final missing =
          await ref.read(lendControllerProvider.notifier).start(packages);
      if (!mounted || missing.isEmpty) return;
      unawaited(context.push(AppRoutes.permissions));
    } on PlatformException {
      if (!mounted) return;
      ScaffoldMessenger.of(context).showSnackBar(
        const SnackBar(content: Text('Lend mode could not start.')),
      );
    } finally {
      if (mounted) setState(() => _starting = false);
    }
  }

  @override
  Widget build(BuildContext context) {
    final apps = ref.watch(installedAppsProvider);
    final lend = ref.watch(lendControllerProvider).valueOrNull;
    final loaded = apps.valueOrNull;
    final ready = loaded != null && lend != null;
    if (ready) _order(loaded, lend);

    // Exactly the ticks on show: a chosen app that is not listed is not one.
    final chosen = {
      for (final app in _ordered)
        if (_selected!.contains(app.packageName)) app.packageName,
    };
    final visible = AppListFilter.matching(_ordered, _search.text);
    final rows = ready && visible.isNotEmpty ? visible.length : 1;

    final header = <Widget>[
      Padding(
        padding: const EdgeInsets.fromLTRB(
          AppSpacing.xs,
          AppSpacing.sm,
          AppSpacing.xs,
          AppSpacing.md,
        ),
        child: Text(
          'Only these apps will open. Everything else asks for your PIN '
          'until you end it.',
          style: AppTextStyles.body.copyWith(
            color: SuiteColors.of(context).textSecondary,
          ),
        ),
      ),
      AppSearchField(
        controller: _search,
        hint: 'Search apps',
        onChanged: (_) => setState(() {}),
      ),
      Padding(
        padding: const EdgeInsets.only(top: AppSpacing.md),
        child: SectionHeader(
          title: 'Can be opened',
          trailing: ready
              ? Text(
                  '${chosen.length} chosen',
                  style: AppTextStyles.label.copyWith(
                    color: SuiteColors.of(context).textSecondary,
                  ),
                )
              : null,
        ),
      ),
    ];

    return Scaffold(
      appBar: AppBar(title: const Text('Lend my phone')),
      body: Center(
        child: ConstrainedBox(
          constraints: const BoxConstraints(maxWidth: 640),
          child: ListView.builder(
            padding: const EdgeInsets.fromLTRB(
              AppSpacing.gutter,
              0,
              AppSpacing.gutter,
              AppSpacing.xl,
            ),
            itemCount: header.length + rows,
            itemBuilder: (context, index) {
              if (index < header.length) return header[index];
              final i = index - header.length;
              if (apps.hasError) {
                return const AppEmptyState(
                  compact: true,
                  icon: Icons.error_outline_rounded,
                  title: 'Could not load apps',
                  message:
                      'The list of installed apps is unavailable right now.',
                );
              }
              if (!ready) {
                return const Center(
                  child: Padding(
                    padding: EdgeInsets.all(AppSpacing.xl),
                    child: CircularProgressIndicator(),
                  ),
                );
              }
              if (visible.isEmpty) {
                return const AppEmptyState(
                  compact: true,
                  icon: Icons.search_off_rounded,
                  title: 'No apps match',
                  message: 'Try a different name.',
                );
              }
              final app = visible[i];
              return GroupedRowItem(
                key: ValueKey(app.packageName),
                isFirst: i == 0,
                isLast: i == visible.length - 1,
                child: _ChoiceRow(
                  app: app,
                  answersCalls: app.packageName == lend.phoneApp,
                  chosen: chosen.contains(app.packageName),
                  onToggle: () => _toggle(app.packageName),
                ),
              );
            },
          ),
        ),
      ),
      bottomNavigationBar: BottomActionBar(
        primary: VaultButton(
          label: 'Start lending',
          isLoading: _starting,
          onPressed: ready ? () => _start(chosen) : null,
        ),
      ),
    );
  }
}

class _ChoiceRow extends StatelessWidget {
  const _ChoiceRow({
    required this.app,
    required this.answersCalls,
    required this.chosen,
    required this.onToggle,
  });

  final InstalledApp app;

  /// Whether this is the app that answers calls.
  final bool answersCalls;
  final bool chosen;
  final VoidCallback onToggle;

  @override
  Widget build(BuildContext context) {
    // One node per app, so a screen reader reads the name with its tick.
    return MergeSemantics(
      child: AppListRow(
        onTap: onToggle,
        leading: AppIcon(app: app),
        title: app.label,
        subtitle: answersCalls ? 'Needed to answer calls' : null,
        subtitleMaxLines: 3,
        trailing: Checkbox(value: chosen, onChanged: (_) => onToggle()),
      ),
    );
  }
}
