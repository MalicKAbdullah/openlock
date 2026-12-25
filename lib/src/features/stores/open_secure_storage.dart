import 'package:core_storage/core_storage.dart';
import 'package:openlock/src/core/interfaces/enforcement_bridge.dart';
import 'package:openlock/src/core/storage_keys.dart';

/// The app's secure storage, read in one go, or null when an encrypted store
/// cannot be read.
///
/// flutter_secure_storage answers a store it cannot open with whatever plain
/// preferences hold, which looks like a phone with no PIN. So a PIN that was
/// read proves the store opened, and a missing one is only believed once the
/// platform confirms it. Nothing may be written before that.
Future<ISecureStorage?> openSecureStorage(
  IEnforcementBridge bridge,
  ISecureStorage platform,
) async {
  ISecureStorage? storage;
  var pinRead = false;
  try {
    storage = await CachedSecureStorage.load(platform);
    pinRead = await storage.read(key: OpenLockKeys.pinHash) != null;
  } catch (_) {
    // A value that cannot be decrypted: the check below reports the store.
  }
  final readable = await bridge.storesReadable(appSecretsRead: pinRead);
  return readable ? storage : null;
}
