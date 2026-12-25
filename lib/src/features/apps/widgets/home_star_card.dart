import 'package:core_star/core_star.dart';
import 'package:flutter/material.dart';
import 'package:flutter_riverpod/flutter_riverpod.dart';
import 'package:openlock/src/core/di.dart';
import 'package:openlock/src/features/apps/providers/star_ready_provider.dart';
import 'package:openlock/src/features/onboarding/providers/permissions_providers.dart';

/// The star card on the home screen, fed a current reading of protection.
class HomeStarCard extends ConsumerStatefulWidget {
  const HomeStarCard({super.key});

  @override
  ConsumerState<HomeStarCard> createState() => _HomeStarCardState();
}

class _HomeStarCardState extends ConsumerState<HomeStarCard>
    with WidgetsBindingObserver {
  @override
  void initState() {
    super.initState();
    WidgetsBinding.instance.addObserver(this);
    // A snapshot read earlier in the process may be out of date.
    WidgetsBinding.instance.addPostFrameCallback((_) => _readProtection());
  }

  @override
  void dispose() {
    WidgetsBinding.instance.removeObserver(this);
    super.dispose();
  }

  @override
  void didChangeAppLifecycleState(AppLifecycleState state) {
    // Permissions and the monitor can change while the app is away.
    if (state == AppLifecycleState.resumed) _readProtection();
  }

  void _readProtection() {
    if (!mounted) return;
    ref.read(permissionsControllerProvider.notifier).refresh();
  }

  @override
  Widget build(BuildContext context) => StarCard(
        prompt: ref.watch(starPromptProvider),
        ready: ref.watch(starReadyProvider),
      );
}
