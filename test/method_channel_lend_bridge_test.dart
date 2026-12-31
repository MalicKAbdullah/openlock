import 'package:flutter/services.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:openlock/src/core/services/method_channel_enforcement_bridge.dart';
import 'package:openlock/src/core/services/method_channel_lend_bridge.dart';
import 'package:openlock/src/features/lend/models/lend_state.dart';

/// The Dart half of the contract with `LendPlugin.kt`.
void main() {
  TestWidgetsFlutterBinding.ensureInitialized();
  const channel = MethodChannel('openlock/lend');
  final messenger =
      TestDefaultBinaryMessengerBinding.instance.defaultBinaryMessenger;

  late List<MethodCall> calls;
  late Object? reply;
  late MethodChannelLendBridge bridge;

  setUp(() {
    calls = [];
    reply = null;
    messenger.setMockMethodCallHandler(channel, (call) async {
      calls.add(call);
      return reply;
    });
    bridge = MethodChannelLendBridge();
  });

  tearDown(() => messenger.setMockMethodCallHandler(channel, null));

  void expectCall(String method, [Object? arguments]) {
    expect(calls.single.method, method);
    expect(calls.single.arguments, arguments);
  }

  test('getState decodes the state, and no choice apart from an empty one',
      () async {
    reply = {'active': true, 'chosen': <Object?>[], 'phoneApp': 'com.phone'};
    final lent = await bridge.getState();
    expect((lent.active, lent.phoneApp), (true, 'com.phone'));
    expect(lent.chosen, isEmpty);

    reply = {'active': false, 'chosen': null, 'phoneApp': null};
    final never = await bridge.getState();
    expect((never.active, never.chosen, never.phoneApp), (false, null, null));
    expect(never.initialSelection, isEmpty);
  });

  test('start sends the packages and decodes what is missing', () async {
    reply = ['pin', 'usageAccess', 'overlay'];

    final missing = await bridge.start({'com.a'});

    expectCall('start', {
      'packages': ['com.a'],
    });
    expect(missing, LendRequirement.values.toSet());
  });

  test('prove carries the PIN', () async {
    reply = false;
    expect(await bridge.prove('258025'), isFalse);
    expectCall('prove', {'pin': '258025'});
  });

  test('proveWithFingerprint returns what the prompt came to', () async {
    reply = true;
    expect(await bridge.proveWithFingerprint(), isTrue);
    expectCall('proveWithFingerprint');
  });

  test('end takes nothing and returns what the platform decided', () async {
    reply = false;
    expect(await bridge.end(), isFalse);
    expectCall('end');
  });

  test('the plugin reporting a change fires changes', () async {
    var changes = 0;
    bridge.changes.listen((_) => changes++);

    await messenger.handlePlatformMessage(
      channel.name,
      channel.codec.encodeMethodCall(const MethodCall('changed')),
      (_) {},
    );
    await pumpEventQueue();

    expect(changes, 1);
  });

  test('getPermissionStates says whether the phone is lent', () async {
    const enforcement = MethodChannel('openlock/enforcement');
    addTearDown(
      () => messenger.setMockMethodCallHandler(enforcement, null),
    );
    for (final lending in [true, false]) {
      messenger.setMockMethodCallHandler(
        enforcement,
        (_) async => {'lending': lending},
      );
      final states =
          await MethodChannelEnforcementBridge().getPermissionStates();
      expect(states.lending, lending);
    }
  });
}
