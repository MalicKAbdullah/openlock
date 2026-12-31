import 'dart:io';

import 'package:core_update/core_update.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:openlock/src/core/app_info.dart';

void main() {
  test("What's new and the store text are ready for this version", () {
    final version = RegExp(
      r'^version: (\d+\.\d+\.\d+)\+(\d+)$',
      multiLine: true,
    ).firstMatch(File('pubspec.yaml').readAsStringSync())!;

    expect(
      WhatsNew.problems(
        history: File(AppInfo.whatsNewAsset).readAsStringSync(),
        version: version[1]!,
        store: File(
          'fastlane/metadata/android/en-US/changelogs/${version[2]}.txt',
        ).readAsStringSync(),
      ),
      isEmpty,
    );
  });
}
