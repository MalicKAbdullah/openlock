import 'package:openlock/src/features/lend/models/lend_state.dart';

/// The bridge to the native Lend mode (`openlock/lend` MethodChannel). The
/// platform holds the state, and is the one that ends it.
abstract interface class ILendBridge {
  /// Fires when the stored state changed: started from quick settings, ended,
  /// or a chosen app uninstalled.
  Stream<void> get changes;

  Future<LendState> getState();

  /// Starts lending with [packages] open and returns nothing, or returns what
  /// is missing and starts nothing. While already on, changes nothing.
  /// Completes once the monitor runs.
  Future<Set<LendRequirement>> start(Set<String> packages);

  /// Proves the owner with the PIN; false for a wrong one. The platform holds
  /// the proof until the app is left or lending ends. Counts no attempt: the
  /// caller keeps the wrong-PIN count and cooldown.
  Future<bool> prove(String pin);

  /// Shows the system's fingerprint prompt and proves the owner on success;
  /// false when the prompt closes without one.
  Future<bool> proveWithFingerprint();

  /// Ends lending. False, leaving it on, without a proof.
  Future<bool> end();
}
