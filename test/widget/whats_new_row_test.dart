import 'package:core_update/core_update.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:openlock/src/core/router/app_router.dart';
import 'package:openlock/src/core/store_build.dart';

import '../helpers/app_harness.dart';

/// Run plain, and with `--dart-define=OFFLYNE_STORE=fdroid`.
void main() {
  testWidgets("Settings opens What's new, above the update check",
      (tester) async {
    final app = AppHarness(tester);
    await app.startUnlocked();
    app.container.read(appRouterProvider).go(AppRoutes.settings);
    await tester.pumpAndSettle();

    final row = find.text("What's new");
    expect(find.text('Changes in each version'), findsOneWidget);
    if (!kStoreBuild) {
      expect(
        tester.getTopLeft(row).dy,
        lessThan(tester.getTopLeft(find.text('Auto-check for updates')).dy),
      );
    }

    await tester.tap(row);
    await app.pumpUntilFound(find.byType(WhatsNewScreen));
    expect(find.text('Version 1.17.0'), findsOneWidget);
    expect(find.text('Version 1.16.3'), findsOneWidget);
    expect(find.text('Lend mode'), findsOneWidget);
  });
}
