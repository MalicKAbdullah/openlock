import 'dart:io';

import 'package:core_theme/core_theme.dart';
import 'package:flutter/material.dart';
import 'package:flutter_riverpod/flutter_riverpod.dart';
import 'package:openlock/src/core/interfaces/enforcement_bridge.dart';
import 'package:openlock/src/features/apps/providers/apps_providers.dart';

const double appIconSize = 40;

/// A row's launcher icon, loaded from native's disk cache once the row is
/// built. A same-size placeholder holds the space until it is decoded.
class AppIcon extends ConsumerWidget {
  const AppIcon({required this.app, super.key});

  final InstalledApp app;

  @override
  Widget build(BuildContext context, WidgetRef ref) {
    final loader = ref.watch(appIconLoaderProvider);
    if (loader.isResolved(app)) return _icon(context, loader.resolvedPath(app));
    return FutureBuilder<String?>(
      future: loader.pathFor(app),
      builder: (context, snapshot) => switch (snapshot) {
        AsyncSnapshot(hasError: true) => _icon(context, null),
        AsyncSnapshot(connectionState: ConnectionState.done) =>
          _icon(context, snapshot.data),
        _ => const _IconPlaceholder(),
      },
    );
  }

  Widget _icon(BuildContext context, String? path) {
    if (path == null) {
      return SizedBox.square(
        dimension: appIconSize,
        child:
            Icon(Icons.android, color: SuiteColors.of(context).textSecondary),
      );
    }
    // Decode straight to the drawn size; decoding runs off the UI thread.
    final px = (appIconSize * MediaQuery.devicePixelRatioOf(context)).round();
    return Image.file(
      File(path),
      width: appIconSize,
      height: appIconSize,
      cacheWidth: px,
      cacheHeight: px,
      gaplessPlayback: true,
      frameBuilder: (context, child, frame, sync) =>
          sync || frame != null ? child : const _IconPlaceholder(),
      // The OS may clear the cache directory while the app is running.
      errorBuilder: (context, _, __) => _icon(context, null),
    );
  }
}

class _IconPlaceholder extends StatelessWidget {
  const _IconPlaceholder();

  @override
  Widget build(BuildContext context) {
    return SizedBox.square(
      dimension: appIconSize,
      child: DecoratedBox(
        decoration: BoxDecoration(
          color: SuiteColors.of(context).surfaceAlt,
          borderRadius: BorderRadius.circular(12),
        ),
      ),
    );
  }
}
