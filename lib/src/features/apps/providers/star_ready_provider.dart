import 'package:flutter_riverpod/flutter_riverpod.dart';
import 'package:openlock/src/core/di.dart';
import 'package:openlock/src/features/apps/providers/apps_providers.dart';
import 'package:openlock/src/features/onboarding/providers/permissions_providers.dart';

/// Whether OpenLock is doing its job and the home screen has nothing else to
/// say: an app is locked, protection is active and no update banner shows.
/// False while any of that is still being read.
final starReadyProvider = Provider<bool>((ref) {
  final lockedApps = ref.watch(appListProvider).valueOrNull?.lockedCount;
  final permissions = ref.watch(permissionsControllerProvider).valueOrNull;
  final update = ref.watch(updateCheckProvider);
  final updateDismissed = ref.watch(updateDismissedProvider);
  return lockedApps != null &&
      lockedApps > 0 &&
      permissions != null &&
      permissions.protectionActive &&
      // While the check is still out, its banner may yet take the place.
      !update.isLoading &&
      (update.valueOrNull == null || updateDismissed);
});
