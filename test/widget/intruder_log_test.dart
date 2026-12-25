import 'package:core_theme/core_theme.dart';
import 'package:flutter/material.dart';
import 'package:flutter_riverpod/flutter_riverpod.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:openlock/src/core/di.dart';
import 'package:openlock/src/core/interfaces/enforcement_bridge.dart';
import 'package:openlock/src/features/apps/widgets/app_icon.dart';
import 'package:openlock/src/features/intruder/screens/intruder_log_screen.dart';

import '../helpers/fakes.dart';

void main() {
  testWidgets(
      'names an installed app with its icon, and a removed one by '
      'package id', (tester) async {
    final bridge = FakeEnforcementBridge()
      ..apps = [
        InstalledApp(packageName: 'com.bank', label: 'Bank', versionCode: 1),
      ];
    bridge.records.addAll([
      for (final package in ['com.bank', 'com.gone'])
        IntruderRecord(
          id: package,
          packageName: package,
          timestamp: DateTime(2026),
        ),
    ]);

    await tester.pumpWidget(
      ProviderScope(
        overrides: [enforcementBridgeProvider.overrideWithValue(bridge)],
        child: MaterialApp(
          theme: AppTheme.build(Brightness.light, accent: AppAccents.openlock),
          home: const IntruderLogScreen(),
        ),
      ),
    );
    await tester.pumpAndSettle();

    expect(find.text('Bank'), findsOneWidget);
    expect(find.text('com.bank'), findsNothing);
    expect(find.text('com.gone'), findsOneWidget);
    expect(find.byType(AppIcon), findsOneWidget);
  });

  testWidgets('shows an entry written while the log is open', (tester) async {
    final bridge = FakeEnforcementBridge();
    await tester.pumpWidget(
      ProviderScope(
        overrides: [enforcementBridgeProvider.overrideWithValue(bridge)],
        child: MaterialApp(
          theme: AppTheme.build(Brightness.light, accent: AppAccents.openlock),
          home: const IntruderLogScreen(),
        ),
      ),
    );
    await tester.pumpAndSettle();
    expect(find.text('No intruder events'), findsOneWidget);

    bridge.recordIntruder(
      IntruderRecord(
        id: '1',
        packageName: 'com.bank',
        timestamp: DateTime(2026),
      ),
    );
    await tester.pumpAndSettle();

    expect(find.text('com.bank'), findsOneWidget);
  });
}
