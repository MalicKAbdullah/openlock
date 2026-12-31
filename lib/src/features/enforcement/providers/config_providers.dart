import 'package:flutter_riverpod/flutter_riverpod.dart';
import 'package:openlock/src/core/di.dart';
import 'package:openlock/src/features/enforcement/models/lock_config.dart';
import 'package:openlock/src/features/enforcement/models/relock_policy.dart';
import 'package:openlock/src/features/enforcement/services/config_repository.dart';
import 'package:openlock/src/features/onboarding/providers/permissions_providers.dart';
import 'package:openlock/src/features/schedules/models/lock_schedule.dart';

/// Owns the [LockConfig] source of truth. Every mutation persists the config
/// (encrypted) and re-pushes the enforcement subset to the native monitor.
///
/// While the stored config is unreadable the state is an [AsyncError]: nothing
/// is pushed, so the monitor keeps enforcing what it has, mutations throw, and
/// only [replace] writes.
final class ConfigController extends AsyncNotifier<LockConfig> {
  @override
  Future<LockConfig> build() async {
    final newApps = ref
        .watch(enforcementBridgeProvider)
        .newAppLocks
        .listen((_) => absorbNewApps());
    ref.onDispose(newApps.cancel);
    return switch (await ref.watch(configRepositoryProvider).load()) {
      NoStoredConfig() => LockConfig.empty,
      ReadableConfig(:final config) => config,
      final UnreadableConfig unreadable => throw unreadable,
    };
  }

  /// Run at launch: takes in the apps installed while OpenLock was not
  /// running, then rebuilds the monitor's copy of the config, however the
  /// session is later unlocked.
  Future<void> syncWithPlatform() async {
    await absorbNewApps();
    await pushToNative();
  }

  /// Folds the apps the platform locked on install into the config. They stay
  /// locked natively until the pushed config holds them.
  Future<void> absorbNewApps() async {
    await settled;
    final bridge = ref.read(enforcementBridgeProvider);
    final added = await bridge.newlyLockedApps();
    if (added.isEmpty || state.hasError) return;
    // No await between this read and the state change in [_apply], so an edit
    // made meanwhile is not lost.
    final config = state.requireValue;
    await _apply(
      config.copyWith(lockedPackages: {...config.lockedPackages, ...added}),
    );
    await bridge.acknowledgeNewlyLocked(added);
  }

  /// Completes once the stored config has been read, readable or not.
  Future<void> get settled =>
      future.then<void>((_) {}).onError<UnreadableConfig>((_, __) {});

  Future<void> _apply(LockConfig next) async {
    state = AsyncData(next);
    await ref.read(configRepositoryProvider).save(next);
    await pushToNative();
  }

  /// Rebuilds the native enforcement map from the current config plus the
  /// stored PIN verifier and hands it to the native layer, whose monitor then
  /// runs if there is anything to enforce.
  Future<void> pushToNative() async {
    final config = state.valueOrNull;
    if (config == null) return;
    final verifier = await ref.read(pinAuthServiceProvider).verifier();
    if (verifier == null) return; // no PIN yet — nothing to enforce
    final biometricEnabled =
        await ref.read(biometricServiceProvider).isEnabled();
    await ref.read(enforcementBridgeProvider).pushConfig(
          config.toNativeMap(
            pinHash: verifier.hash,
            pinSalt: verifier.salt,
            biometricEnabled: biometricEnabled,
          ),
        );
    await ref.read(permissionsControllerProvider.notifier).refresh();
  }

  Future<void> toggleApp(String packageName) async {
    final config = state.requireValue;
    final locked = Set<String>.of(config.lockedPackages);
    if (!locked.add(packageName)) locked.remove(packageName);
    await _apply(config.copyWith(lockedPackages: locked));
  }

  Future<void> setLockNewApps(bool value) async {
    final config = state.requireValue;
    await _apply(config.copyWith(lockNewApps: value));
  }

  Future<void> setRelock(RelockPolicy policy) async {
    final config = state.requireValue;
    await _apply(config.copyWith(relock: policy));
  }

  Future<void> setRandomizeKeypad(bool value) async {
    final config = state.requireValue;
    await _apply(config.copyWith(randomizeKeypad: value));
  }

  Future<void> setIntruderCapture({bool? enabled, int? threshold}) async {
    final config = state.requireValue;
    await _apply(config.copyWith(
      intruderCaptureEnabled: enabled,
      intruderThreshold: threshold,
    ));
  }

  Future<void> setFakeCover(bool value) async {
    final config = state.requireValue;
    await _apply(config.copyWith(fakeCoverEnabled: value));
  }

  /// Sets the global "hide notification content" default for locked apps.
  Future<void> setHideNotifications(bool value) async {
    final config = state.requireValue;
    await _apply(config.copyWith(hideNotifications: value));
  }

  /// Sets or clears a per-app notification-hiding override. Passing null
  /// removes the override so the app follows the global flag again.
  Future<void> setNotificationOverride(String packageName, bool? value) async {
    final config = state.requireValue;
    final overrides = Map<String, bool>.of(config.notificationOverrides);
    if (value == null) {
      overrides.remove(packageName);
    } else {
      overrides[packageName] = value;
    }
    await _apply(config.copyWith(notificationOverrides: overrides));
  }

  /// Persists the "prevent uninstall" intent and re-pushes it to the native
  /// monitor so it knows whether to guard the OS deactivate-admin / app-info /
  /// uninstall screens. Does NOT itself activate or deactivate device admin —
  /// that is driven by [PreventUninstallController].
  Future<void> setPreventUninstall(bool value) async {
    final config = state.requireValue;
    if (config.preventUninstall == value) return;
    await _apply(config.copyWith(preventUninstall: value));
  }

  Future<void> upsertSchedule(LockSchedule schedule) async {
    final config = state.requireValue;
    final schedules = List<LockSchedule>.of(config.schedules);
    final index = schedules.indexWhere((s) => s.id == schedule.id);
    if (index >= 0) {
      schedules[index] = schedule;
    } else {
      schedules.add(schedule);
    }
    await _apply(config.copyWith(schedules: schedules));
  }

  Future<void> deleteSchedule(String id) async {
    final config = state.requireValue;
    final schedules = config.schedules.where((s) => s.id != id).toList();
    await _apply(config.copyWith(schedules: schedules));
  }

  /// Replaces the whole config: a backup restore, or starting over. The one
  /// way out of an unreadable config.
  Future<void> replace(LockConfig config) async {
    if (!state.hasError) return _apply(config);
    await ref.read(configRepositoryProvider).replaceUnreadable(config);
    state = AsyncData(config);
    // Locks waiting to be folded in belong to the settings being replaced.
    final bridge = ref.read(enforcementBridgeProvider);
    await bridge.acknowledgeNewlyLocked(await bridge.newlyLockedApps());
    await pushToNative();
  }
}

final configControllerProvider =
    AsyncNotifierProvider<ConfigController, LockConfig>(ConfigController.new);
