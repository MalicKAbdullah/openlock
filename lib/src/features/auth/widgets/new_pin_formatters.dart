import 'package:flutter/services.dart';
import 'package:openlock/src/features/auth/services/pin_auth_service.dart';

/// Keeps a new PIN to what the lock screen's keypad can enter.
final List<TextInputFormatter> newPinFormatters = [
  FilteringTextInputFormatter.digitsOnly,
  LengthLimitingTextInputFormatter(PinAuthService.maxPinLength),
];
