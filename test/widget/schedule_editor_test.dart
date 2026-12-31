import 'package:core_ui/core_ui.dart';
import 'package:flutter/material.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:openlock/src/core/interfaces/enforcement_bridge.dart';
import 'package:openlock/src/features/enforcement/models/lock_config.dart';
import 'package:openlock/src/features/schedules/models/lock_schedule.dart';
import 'package:openlock/src/features/schedules/services/lock_schedule_evaluator.dart';

import '../helpers/app_harness.dart';

void main() {
  final work = LockSchedule(
    id: 'work',
    name: 'Work',
    packages: {'com.chat'},
    weekdays: {1, 2},
    startMinutes: 8 * 60 + 15,
    endMinutes: 12 * 60 + 45,
  );
  final gym = LockSchedule(
    id: 'gym',
    name: 'Gym',
    packages: {'com.game'},
    weekdays: {6},
    startMinutes: 600,
    endMinutes: 660,
  );

  Future<AppHarness> openSchedules(
    WidgetTester tester, {
    List<LockSchedule> schedules = const [],
  }) async {
    tester.platformDispatcher.alwaysUse24HourFormatTestValue = true;
    addTearDown(
      tester.platformDispatcher.clearAlwaysUse24HourTestValue,
    );
    final app = AppHarness(tester);
    app.bridge.apps = [
      InstalledApp(packageName: 'com.game', label: 'Game', versionCode: 1),
      InstalledApp(packageName: 'com.chat', label: 'Chat', versionCode: 1),
    ];
    await app.startUnlocked(config: LockConfig(schedules: schedules));
    await tester.tap(find.text('Schedules').last);
    await tester.pumpAndSettle();
    return app;
  }

  Future<void> create(WidgetTester tester) async {
    await tester.tap(find.text('New'));
    await tester.pumpAndSettle();
  }

  Future<void> edit(WidgetTester tester, String name) async {
    await tester.tap(find.text(name));
    await tester.pumpAndSettle();
  }

  Future<void> save(AppHarness app) async {
    await app.tester.tap(find.text('Save schedule'));
    await app.pumpUntil(() => find.text('Save schedule').evaluate().isEmpty);
  }

  Future<void> pickTime(
    WidgetTester tester,
    String field,
    String hour,
    String minute,
  ) async {
    await tester.tap(find.text(field));
    await tester.pumpAndSettle();
    await tester.tap(find.byIcon(Icons.keyboard_outlined));
    await tester.pumpAndSettle();
    final inputs = find.descendant(
      of: find.byType(Dialog),
      matching: find.byType(TextField),
    );
    await tester.enterText(inputs.at(0), hour);
    await tester.enterText(inputs.at(1), minute);
    await tester.tap(find.text('OK'));
    await tester.pumpAndSettle();
  }

  List<dynamic> pushed(AppHarness app) =>
      app.bridge.lastPushedConfig!['schedules'] as List<dynamic>;

  testWidgets(
      'a new schedule is saved with its name, days, apps and hours, sent to '
      'the monitor and listed', (tester) async {
    final app = await openSchedules(tester);
    await create(tester);

    await app.type('Name', '  Evenings  ');
    await tester.tap(find.text('Fri'));
    await tester.tap(find.text('Sat'));
    await pickTime(tester, 'Start', '18', '30');
    await pickTime(tester, 'End', '21', '05');
    await tester.tap(find.text('Chat'));
    await tester.pump();
    expect(find.text('1 selected'), findsOneWidget);
    await save(app);

    final saved = (await app.storedConfig()).schedules.single;
    expect(saved.name, 'Evenings');
    expect(saved.weekdays, {1, 2, 3, 4, 6});
    expect(saved.packages, {'com.chat'});
    expect((saved.startMinutes, saved.endMinutes), (18 * 60 + 30, 21 * 60 + 5));
    expect(saved.enabled, isTrue);
    expect(pushed(app).single, saved.toJson());
    expect(find.text('Evenings'), findsOneWidget);
    expect(
      find.text('Mon, Tue, Wed, Thu, Sat · 18:30–21:05\n1 app'),
      findsOneWidget,
    );
  });

  testWidgets('a blank name is saved as Schedule', (tester) async {
    final app = await openSchedules(tester);
    await create(tester);
    await app.type('Name', '   ');
    await save(app);

    expect((await app.storedConfig()).schedules.single.name, 'Schedule');
  });

  testWidgets(
      'an end before the start is announced as overnight and locks past '
      'midnight', (tester) async {
    final app = await openSchedules(tester);
    await create(tester);
    const notice = 'Overnight window — ends the next morning.';
    expect(find.text(notice), findsNothing);

    await pickTime(tester, 'Start', '22', '00');
    await pickTime(tester, 'End', '06', '00');
    expect(find.text(notice), findsOneWidget);
    await tester.tap(find.text('Game'));
    await save(app);

    final saved = (await app.storedConfig()).schedules.single;
    expect((saved.startMinutes, saved.endMinutes), (1320, 360));
    Set<String> lockedAt(int day, int hour) =>
        LockScheduleEvaluator.lockedPackagesAt(
          [saved],
          DateTime(2026, 10, day, hour),
        );
    // Friday 30 October into Saturday 31; Saturday is not a chosen day.
    expect(lockedAt(30, 23), {'com.game'});
    expect(lockedAt(31, 5), {'com.game'});
    expect(lockedAt(31, 23), isEmpty);
  });

  testWidgets('dismissing the time picker keeps the hours', (tester) async {
    final app = await openSchedules(tester);
    await create(tester);
    await tester.tap(find.text('Start'));
    await tester.pumpAndSettle();
    await tester.tap(find.text('Cancel'));
    await tester.pumpAndSettle();
    await save(app);

    final saved = (await app.storedConfig()).schedules.single;
    expect((saved.startMinutes, saved.endMinutes), (9 * 60, 17 * 60));
  });

  testWidgets('editing shows what was saved and changes only that schedule',
      (tester) async {
    final app = await openSchedules(tester, schedules: [work, gym]);
    await edit(tester, 'Work');

    expect(find.text('Edit schedule'), findsOneWidget);
    expect(
      tester
          .widget<TextField>(find.widgetWithText(TextField, 'Name'))
          .controller!
          .text,
      'Work',
    );
    expect(find.text('08:15'), findsOneWidget);
    expect(find.text('12:45'), findsOneWidget);
    expect(find.text('1 selected'), findsOneWidget);
    expect(
      [
        for (final chip in tester.widgetList<AppChip>(find.byType(AppChip)))
          if (chip.selected) chip.label,
      ],
      ['Mon', 'Tue'],
    );

    await app.type('Name', 'Office');
    await tester.tap(find.text('Mon'));
    await tester.tap(find.text('Chat'));
    await tester.tap(find.text('Game'));
    await save(app);

    final saved = (await app.storedConfig()).schedules;
    expect([for (final s in saved) s.id], ['work', 'gym']);
    expect(saved.first.name, 'Office');
    expect(saved.first.weekdays, {2});
    expect(saved.first.packages, {'com.game'});
    expect((saved.first.startMinutes, saved.first.endMinutes), (495, 765));
    expect(saved.last.toJson(), gym.toJson());
    expect(find.text('Office'), findsOneWidget);
    expect(find.text('Work'), findsNothing);
  });

  testWidgets('leaving the editor without saving changes nothing',
      (tester) async {
    final app = await openSchedules(tester, schedules: [work]);
    await edit(tester, 'Work');
    await app.type('Name', 'Other');
    await tester.tap(find.byType(BackButton));
    await tester.pumpAndSettle();

    expect((await app.storedConfig()).schedules.single.name, 'Work');
    expect(find.text('Work'), findsOneWidget);
  });

  testWidgets('delete removes only that schedule, also from the monitor',
      (tester) async {
    final app = await openSchedules(tester, schedules: [work, gym]);
    await edit(tester, 'Work');
    await tester.tap(find.byIcon(Icons.delete_outline));
    await app.pumpUntil(() => find.text('Edit schedule').evaluate().isEmpty);

    expect([
      for (final s in (await app.storedConfig()).schedules) s.id
    ], [
      'gym',
    ]);
    expect(pushed(app).single, gym.toJson());
    expect(find.text('Work'), findsNothing);
    expect(find.text('Gym'), findsOneWidget);
  });

  testWidgets('the list switch turns a schedule off for the monitor',
      (tester) async {
    final app = await openSchedules(tester, schedules: [work]);
    expect(find.text('1 of 1 on'), findsOneWidget);

    await tester.tap(find.byType(Switch));
    await app.pumpUntil(() => app.bridge.lastPushedConfig != null);

    expect((await app.storedConfig()).schedules.single.enabled, isFalse);
    expect((pushed(app).single as Map)['enabled'], isFalse);
    expect(find.text('0 of 1 on'), findsOneWidget);
  });

  testWidgets('editing a schedule that is off leaves it off', (tester) async {
    final app = await openSchedules(
      tester,
      schedules: [work.copyWith(enabled: false)],
    );
    await edit(tester, 'Work');
    await save(app);

    expect((await app.storedConfig()).schedules.single.enabled, isFalse);
  });
}
