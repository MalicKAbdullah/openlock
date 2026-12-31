import 'dart:async';
import 'dart:ui';

import 'package:flutter_riverpod/flutter_riverpod.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:openlock/src/core/di.dart';
import 'package:openlock/src/core/interfaces/enforcement_bridge.dart';
import 'package:openlock/src/features/auth/providers/auth_providers.dart';
import 'package:openlock/src/features/auth/services/pin_auth_service.dart';
import 'package:openlock/src/features/enforcement/models/lock_config.dart';
import 'package:openlock/src/features/enforcement/providers/config_providers.dart';
import 'package:openlock/src/features/lend/models/lend_state.dart';
import 'package:openlock/src/features/lend/providers/lend_providers.dart';

import 'helpers/fake_lend_bridge.dart';
import 'helpers/fakes.dart';

void main() {
  final binding = TestWidgetsFlutterBinding.ensureInitialized();
  const pin = '258025';

  late FakeSecureStorage storage;
  late FakeEnforcementBridge enforcement;
  late FakeLendBridge lend;
  late ProviderContainer container;

  setUp(() async {
    storage = FakeSecureStorage();
    enforcement = FakeEnforcementBridge();
    lend = FakeLendBridge();
    binding.handleAppLifecycleStateChanged(AppLifecycleState.resumed);
    container = ProviderContainer(
      overrides: [
        secureStorageProvider.overrideWithValue(storage),
        configFileStoreProvider.overrideWithValue(FakeConfigFileStore()),
        clockProvider.overrideWithValue(FakeClock(DateTime(2026, 12, 31))),
        enforcementBridgeProvider.overrideWithValue(enforcement),
        lendBridgeProvider.overrideWithValue(lend),
        keyDerivationProvider.overrideWithValue(const FakeKeyDerivation()),
        biometricAuthProvider.overrideWithValue(FakeBiometricAuth()),
      ],
    );
    addTearDown(container.dispose);
    await container.read(pinAuthServiceProvider).setupPin(pin);
    await container.read(sessionProvider.notifier).resolved;
  });

  LendController controller() =>
      container.read(lendControllerProvider.notifier);

  Future<LendState> state() => container.read(lendControllerProvider.future);

  bool active() => container.read(lendControllerProvider).requireValue.active;

  AuthStatus status() => container.read(sessionProvider);

  void unlock() => container
      .read(sessionProvider.notifier)
      .markUnlocked(UnlockMethod.pin, then: '/apps');

  Future<void> settle() => pumpEventQueue();

  /// The app leaving the screen.
  Future<void> leaveApp() async {
    for (final s in [
      AppLifecycleState.inactive,
      AppLifecycleState.hidden,
      AppLifecycleState.paused,
    ]) {
      binding.handleAppLifecycleStateChanged(s);
    }
    await settle();
  }

  test('the phone app is ticked before there is a choice, and not after',
      () async {
    expect((await state()).initialSelection, {'com.phone'});

    await controller().start({'com.video'});
    expect((await state()).initialSelection, {'com.video'});
  });

  test('choosing nothing is a choice, and the phone app stays unticked',
      () async {
    await state();
    await controller().start({});

    expect((await state()).chosen, isEmpty);
    expect((await state()).initialSelection, isEmpty);
  });

  test('what is missing is returned and nothing starts', () async {
    lend.missing = {LendRequirement.usageAccess, LendRequirement.overlay};
    await state();
    unlock();

    expect(await controller().start({'com.video'}), lend.missing);

    expect(active(), isFalse);
    expect(status(), AuthStatus.unlocked);
  });

  test('starting locks OpenLock itself', () async {
    await state();
    unlock();

    expect(await controller().start({'com.video'}), isEmpty);
    await settle();

    expect(active(), isTrue);
    expect(status(), AuthStatus.locked);
  });

  test('lending started from quick settings locks OpenLock', () async {
    await state();
    unlock();

    lend.startOutside({'com.video'});
    await settle();

    expect(active(), isTrue);
    expect(status(), AuthStatus.locked);
  });

  test('an unlock while lent stays until the app is left', () async {
    await state();
    await controller().start({});
    await settle();

    unlock();
    lend.startOutside({});
    await settle();
    expect(status(), AuthStatus.unlocked);

    await leaveApp();
    expect(status(), AuthStatus.locked);
  });

  test('leaving the app while not lent keeps it unlocked', () async {
    await state();
    unlock();

    await leaveApp();

    expect(status(), AuthStatus.unlocked);
  });

  /// Lending on, then OpenLock unlocked with the PIN as its unlock screen
  /// does it.
  Future<void> lentAndUnlocked([Set<String> packages = const {}]) async {
    await state();
    await controller().start(packages);
    await settle();
    await controller().proveOwner(pin);
    unlock();
  }

  test('the owner who unlocked OpenLock ends it', () async {
    await lentAndUnlocked({'com.video'});

    await controller().end();

    expect(active(), isFalse);
    expect(lend.chosen, {'com.video'});
    expect(status(), AuthStatus.unlocked);
  });

  test('ending without a proof is refused and asks for the PIN', () async {
    await state();
    await controller().start({});
    await settle();
    unlock();

    await controller().end();
    await settle();

    expect(active(), isTrue);
    expect(status(), AuthStatus.locked);
  });

  test('leaving the app takes the proof with it', () async {
    await lentAndUnlocked();

    lend.activityStopped();
    await leaveApp();
    expect(status(), AuthStatus.locked);
    await controller().end();

    expect(active(), isTrue);
  });

  test('a screen from an earlier lending cannot end the next one', () async {
    await lentAndUnlocked();
    await controller().end();
    lend.startOutside({});
    await settle();

    await controller().end();

    expect(active(), isTrue);
  });

  test('a platform that refuses the PIN says so', () async {
    lend.pin = '999999';
    await state();
    await controller().start({});

    await expectLater(controller().proveOwner(pin), throwsStateError);

    expect(lend.proven, isFalse);
  });

  test('unlocking while not lent asks the platform for nothing', () async {
    await state();

    await controller().proveOwner(pin);

    expect(lend.provedPins, isEmpty);
  });

  test('the recovery key proves the owner with the new PIN', () async {
    final key =
        await container.read(pinAuthServiceProvider).createRecoveryKey();
    await state();
    await controller().start({});
    await settle();
    lend.pin = '903174';

    final result = await container
        .read(sessionProvider.notifier)
        .recover(recoveryKey: key, newPin: '903174');
    await controller().end();

    expect(result, isA<UnlockSuccess>());
    expect(active(), isFalse);
  });

  test('two quick taps on the fingerprint button show one prompt', () async {
    await state();
    await controller().start({});
    lend.holdPrompt = Completer();

    final taps = [
      controller().proveWithFingerprint(),
      controller().proveWithFingerprint(),
    ];
    lend.holdPrompt!.complete();

    expect(await Future.wait(taps), [true, true]);
    expect(lend.fingerprintPrompts, 1);
  });

  test('a prompt closed without success proves nothing and can be asked again',
      () async {
    await state();
    await controller().start({});
    lend.fingerprintSucceeds = false;

    expect(await controller().proveWithFingerprint(), isFalse);
    expect(await controller().proveWithFingerprint(), isFalse);

    expect(lend.fingerprintPrompts, 2);
    expect(lend.proven, isFalse);
  });

  test('starting in front of the owner does not prompt for a fingerprint',
      () async {
    await state();
    unlock();

    await controller().start({});
    await settle();

    expect(container.read(sessionProvider.notifier).promptsOnShow, isFalse);
  });

  test('lending started while the app is away leaves the prompt as it was',
      () async {
    await state();
    unlock();
    await leaveApp();

    lend.startOutside({});
    await settle();

    expect(status(), AuthStatus.locked);
    expect(container.read(sessionProvider.notifier).promptsOnShow, isTrue);
  });

  test('ending that happens elsewhere is followed', () async {
    await state();
    await controller().start({});
    await settle();

    lend.endOutside();
    await settle();

    expect(active(), isFalse);
  });

  test('restoring settings while lent leaves it on and sends no lending state',
      () async {
    await state();
    await controller().start({'com.video'});
    await container.read(configControllerProvider.future);

    await container
        .read(configControllerProvider.notifier)
        .replace(LockConfig.empty);
    await settle();

    expect(active(), isTrue);
    expect(lend.chosen, {'com.video'});
    expect(lend.ends, 0);
    expect(
      enforcement.lastPushedConfig!.keys
          .where((key) => key.toLowerCase().contains('lend')),
      isEmpty,
    );
  });

  test('the monitor is started for lending alone, with nothing locked',
      () async {
    enforcement.permissions = const PermissionStates(
      usageAccess: true,
      overlay: true,
      notifications: true,
      notificationAccess: true,
      screenGuardAccess: true,
      batteryExempt: true,
      serviceRunning: false,
      lending: true,
    );
    await state();

    await controller().start({});

    expect(enforcement.serviceRunning, isTrue);
  });
}
