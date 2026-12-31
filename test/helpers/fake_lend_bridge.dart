import 'dart:async';

import 'package:openlock/src/core/interfaces/lend_bridge.dart';
import 'package:openlock/src/features/lend/models/lend_state.dart';

/// In-memory Lend mode, behaving as `LendPlugin` does.
final class FakeLendBridge implements ILendBridge {
  FakeLendBridge({this.pin = '258025'});

  /// The PIN the platform verifies.
  String pin;

  bool active = false;
  Set<String>? chosen;
  String? phoneApp = 'com.phone';
  Set<LendRequirement> missing = {};

  /// Whether the fingerprint prompt succeeds.
  bool fingerprintSucceeds = true;

  /// Whether the platform holds the owner's proof.
  bool proven = false;

  int starts = 0;
  final List<String> provedPins = [];
  int fingerprintPrompts = 0;
  int ends = 0;

  /// When set, [proveWithFingerprint] waits for it, like a prompt still up.
  Completer<void>? holdPrompt;

  final StreamController<void> _changes = StreamController.broadcast();

  @override
  Stream<void> get changes => _changes.stream;

  /// Lending starting outside the app, as from the quick settings tile.
  void startOutside(Set<String> packages) {
    active = true;
    chosen = packages;
    _changes.add(null);
  }

  /// Lending ending while this screen did not ask for it.
  void endOutside() {
    active = false;
    proven = false;
    _changes.add(null);
  }

  /// The platform's screen stopping, which drops the proof.
  void activityStopped() => proven = false;

  @override
  Future<LendState> getState() async =>
      LendState(active: active, chosen: chosen, phoneApp: phoneApp);

  @override
  Future<Set<LendRequirement>> start(Set<String> packages) async {
    starts++;
    if (active || missing.isNotEmpty) return active ? {} : missing;
    startOutside(packages);
    return {};
  }

  @override
  Future<bool> prove(String pin) async {
    provedPins.add(pin);
    if (pin != this.pin) return false;
    proven = proven || active;
    return true;
  }

  @override
  Future<bool> proveWithFingerprint() async {
    fingerprintPrompts++;
    await holdPrompt?.future;
    if (fingerprintSucceeds) proven = proven || active;
    return fingerprintSucceeds;
  }

  @override
  Future<bool> end() async {
    ends++;
    if (!active) return true;
    if (!proven) return false;
    active = false;
    proven = false;
    _changes.add(null);
    return true;
  }
}
