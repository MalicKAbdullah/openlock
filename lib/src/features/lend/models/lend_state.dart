/// Lend mode as the platform holds it.
final class LendState {
  const LendState({
    required this.active,
    required this.chosen,
    required this.phoneApp,
  });

  /// The phone is lent: only [chosen] opens without the PIN.
  final bool active;

  /// The apps that open while lent; while off, the last choice. Null before
  /// there has been one, which is not the same as choosing nothing.
  final Set<String>? chosen;

  /// The default phone app, which shows the dialer; null on a phone without
  /// one. Leaving it out of the choice locks its dialer and call log.
  final String? phoneApp;

  /// What a chooser has ticked when it opens: the last choice, and the phone
  /// app before there is one.
  Set<String> get initialSelection =>
      chosen ?? {if (phoneApp case final phone?) phone};
}

/// What Lend mode needs before it can start.
enum LendRequirement { pin, usageAccess, overlay }
