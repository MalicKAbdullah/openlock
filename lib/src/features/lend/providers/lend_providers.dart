import 'dart:async';

import 'package:flutter/widgets.dart';
import 'package:flutter_riverpod/flutter_riverpod.dart';
import 'package:openlock/src/core/di.dart';
import 'package:openlock/src/core/interfaces/lend_bridge.dart';
import 'package:openlock/src/features/auth/providers/auth_providers.dart';
import 'package:openlock/src/features/lend/models/lend_state.dart';
import 'package:openlock/src/features/onboarding/providers/permissions_providers.dart';

/// Lend mode for the app. It must exist from launch: it locks OpenLock's own
/// session when lending starts, from here or from quick settings, and whenever
/// the app is left while the phone is lent.
final class LendController extends AsyncNotifier<LendState> {
  Future<bool>? _proving;

  @override
  Future<LendState> build() {
    final bridge = ref.watch(lendBridgeProvider);
    final changes = bridge.changes.listen((_) => refresh());
    final lifecycle = AppLifecycleListener(
      onHide: () {
        if (state.valueOrNull?.active ?? false) _lockSession();
      },
    );
    ref.onDispose(() {
      changes.cancel();
      lifecycle.dispose();
    });
    return bridge.getState();
  }

  ILendBridge get _bridge => ref.read(lendBridgeProvider);

  /// Reads the state again.
  Future<void> refresh() async => _adopt(await _bridge.getState());

  /// Starts lending with [packages] open, or returns what is missing.
  Future<Set<LendRequirement>> start(Set<String> packages) async {
    await future;
    final missing = await _bridge.start(packages);
    if (missing.isEmpty) {
      await refresh();
      await ref.read(permissionsControllerProvider.notifier).refresh();
    }
    return missing;
  }

  /// Whether the platform has said the phone is lent.
  bool get lent => state.valueOrNull?.active == true;

  /// Completes once the platform has answered, readably or not.
  Future<void> get settled => future.then((_) {}, onError: (Object _) {});

  /// While lent, hands the platform the PIN that just unlocked OpenLock, which
  /// is what lets this screen end lending.
  Future<void> proveOwner(String pin) async {
    if (!lent) return;
    if (!await _bridge.prove(pin)) {
      throw StateError('The platform holds a different PIN');
    }
  }

  /// The platform's fingerprint prompt, which both unlocks OpenLock and lets
  /// this screen end lending; false when it closes without success.
  Future<bool> proveWithFingerprint() => _proving ??=
      _bridge.proveWithFingerprint().whenComplete(() => _proving = null);

  /// Ends lending. The platform refuses a screen it holds no proof for, which
  /// then asks for one.
  Future<void> end() async {
    if (!await _bridge.end()) _lockSession();
    await refresh();
  }

  void _adopt(LendState next) {
    final started = state.valueOrNull?.active == false && next.active;
    state = AsyncData(next);
    // A lock that appears in front of the owner comes as they hand the phone
    // over, when a fingerprint prompt must not open by itself.
    if (started) _lockSession(prompt: !_inView);
  }

  bool get _inView => switch (WidgetsBinding.instance.lifecycleState) {
        AppLifecycleState.hidden ||
        AppLifecycleState.paused ||
        AppLifecycleState.detached =>
          false,
        _ => true,
      };

  void _lockSession({bool prompt = true}) {
    if (ref.read(sessionProvider) == AuthStatus.unlocked) {
      unawaited(ref.read(sessionProvider.notifier).lock(prompt: prompt));
    }
  }
}

final lendControllerProvider =
    AsyncNotifierProvider<LendController, LendState>(LendController.new);
