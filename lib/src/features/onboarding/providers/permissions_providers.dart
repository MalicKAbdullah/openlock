import 'package:flutter_riverpod/flutter_riverpod.dart';
import 'package:openlock/src/core/di.dart';
import 'package:openlock/src/core/interfaces/enforcement_bridge.dart';
import 'package:openlock/src/features/enforcement/providers/config_providers.dart';

/// Live snapshot of the special-access permissions the monitor service needs.
/// Refreshed whenever the user returns from a system settings screen.
final class PermissionsController extends AsyncNotifier<PermissionStates> {
  @override
  Future<PermissionStates> build() =>
      ref.watch(enforcementBridgeProvider).getPermissionStates();

  /// Reads the states again, and starts the monitor if it should be running:
  /// Android can stop it, and the first app may be locked long after setup.
  Future<void> refresh() async {
    state = const AsyncLoading<PermissionStates>().copyWithPrevious(state);
    state = await AsyncValue.guard(() async {
      final states = await _bridge.getPermissionStates();
      final enforces =
          ref.read(configControllerProvider).valueOrNull?.enforces ?? false;
      if (!(enforces || states.lending) ||
          !states.canEnforce ||
          states.serviceRunning) {
        return states;
      }
      await _bridge.startService();
      return _bridge.getPermissionStates();
    });
  }

  IEnforcementBridge get _bridge => ref.read(enforcementBridgeProvider);

  Future<void> requestUsageAccess() => _bridge.requestUsageAccess();
  Future<void> requestOverlay() => _bridge.requestOverlayPermission();
  Future<void> requestBattery() => _bridge.requestBatteryExemption();
  Future<void> requestNotifications() =>
      _bridge.requestNotificationPermission();
  Future<void> requestNotificationAccess() =>
      _bridge.requestNotificationAccess();
  Future<void> requestScreenGuardAccess() => _bridge.requestScreenGuardAccess();

  Future<void> startService() async {
    await _bridge.startService();
    await refresh();
  }

  Future<void> stopService() async {
    await _bridge.stopService();
    await refresh();
  }
}

final permissionsControllerProvider =
    AsyncNotifierProvider<PermissionsController, PermissionStates>(
  PermissionsController.new,
);
