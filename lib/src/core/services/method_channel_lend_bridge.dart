import 'dart:async';

import 'package:flutter/services.dart';
import 'package:openlock/src/core/interfaces/lend_bridge.dart';
import 'package:openlock/src/features/lend/models/lend_state.dart';

/// Production [ILendBridge]. Native side lives in the Kotlin `LendPlugin`.
final class MethodChannelLendBridge implements ILendBridge {
  MethodChannelLendBridge() {
    _channel.setMethodCallHandler((call) async {
      if (call.method != 'changed') throw MissingPluginException(call.method);
      _changes.add(null);
    });
  }

  static const MethodChannel _channel = MethodChannel('openlock/lend');

  final StreamController<void> _changes = StreamController.broadcast();

  @override
  Stream<void> get changes => _changes.stream;

  @override
  Future<LendState> getState() async {
    final raw = (await _channel.invokeMapMethod<String, Object?>('getState'))!;
    return LendState(
      active: raw['active']! as bool,
      chosen: (raw['chosen'] as List<Object?>?)?.cast<String>().toSet(),
      phoneApp: raw['phoneApp'] as String?,
    );
  }

  @override
  Future<Set<LendRequirement>> start(Set<String> packages) async {
    final missing = await _channel.invokeListMethod<String>(
      'start',
      {'packages': packages.toList()},
    );
    return {for (final name in missing!) LendRequirement.values.byName(name)};
  }

  @override
  Future<bool> prove(String pin) async =>
      (await _channel.invokeMethod<bool>('prove', {'pin': pin}))!;

  @override
  Future<bool> proveWithFingerprint() async =>
      (await _channel.invokeMethod<bool>('proveWithFingerprint'))!;

  @override
  Future<bool> end() async => (await _channel.invokeMethod<bool>('end'))!;
}
