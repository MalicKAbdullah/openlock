/// One node of the active window's accessibility tree: its visible text or
/// content description, whether it or an ancestor of it takes clicks, and its
/// resource id (e.g. `com.android.settings:id/entity_header_title`).
typedef ScreenNode = ({String? viewId, String? text, bool inClickable});

/// Pure decision for the uninstall-protection screen guard, mirrored exactly by
/// the Kotlin `UninstallGuard`. Decides whether the active window is an OS
/// screen *about OpenLock itself* that could weaken or remove it.
///
/// A screen is about OpenLock when it names one of OpenLock's own components
/// (or its package) as its subject, in the names the system shows, so no
/// translated wording is matched. In Settings, a subject is a header or title,
/// never a row: it lies outside anything clickable, or carries a header view
/// id where Android makes the whole header block clickable.
abstract final class UninstallGuard {
  const UninstallGuard._();

  static const String settingsPackage = 'com.android.settings';

  /// Resource-id suffixes of the single-app header in Settings: the App info
  /// header (SettingsLib EntityHeaderController) and the device-admin screen's
  /// app name.
  static const List<String> headerIdSuffixes = [
    ':id/entity_header_title',
    ':id/admin_name',
  ];

  static const String _deviceAdminAddClass = 'deviceadminadd';

  /// Packages whose windows can host a screen that removes OpenLock.
  static bool isCandidatePackage(String package) =>
      package == settingsPackage || isPackageInstaller(package);

  static bool isPackageInstaller(String package) =>
      package == 'com.android.packageinstaller' ||
      package == 'com.google.android.packageinstaller' ||
      package.endsWith('.packageinstaller');

  /// [windowPackage]/[windowClass] come from the latest window-state change;
  /// [nodes] is the active window's flattened tree; [ownNames] are the labels
  /// of OpenLock and its components in the current locale and [ownPackage] its
  /// package name.
  static bool isAboutOwnApp({
    required String windowPackage,
    String? windowClass,
    required List<ScreenNode> nodes,
    required Set<String> ownNames,
    required String ownPackage,
  }) {
    bool mentionsUs(ScreenNode n) =>
        ownNames.any((name) => _mentions(n.text, name, ownPackage));

    // The uninstaller dialog only ever concerns one app; it names it in the
    // title (AOSP) or message (One UI).
    if (isPackageInstaller(windowPackage)) return nodes.any(mentionsUs);
    if (windowPackage != settingsPackage) return false;

    final titledByUs = nodes.any((n) {
      final text = n.text?.trim();
      final isHeader = !n.inClickable ||
          headerIdSuffixes.any((id) => n.viewId?.endsWith(id) ?? false);
      return isHeader &&
          text != null &&
          (text == ownPackage || ownNames.any((name) => _sameText(text, name)));
    });
    if (titledByUs) return true;

    // DeviceAdminAdd is a single-app screen; its body text names the admin
    // app even where the OEM layout puts the name elsewhere.
    final isDeviceAdminAdd =
        windowClass?.toLowerCase().contains(_deviceAdminAddClass) ?? false;
    return isDeviceAdminAdd && nodes.any(mentionsUs);
  }

  static bool _sameText(String text, String name) =>
      text.toLowerCase() == name.trim().toLowerCase();

  /// [text] names the app: its package name, or its label as a whole word
  /// ("OpenLock" in "Uninstall OpenLock?" but not in "OpenLockPro").
  static bool _mentions(String? text, String label, String package) {
    if (text == null || text.isEmpty) return false;
    if (text.contains(package)) return true;
    final needle = label.trim().toLowerCase();
    if (needle.isEmpty) return false;
    final haystack = text.toLowerCase();
    var from = 0;
    while (true) {
      final i = haystack.indexOf(needle, from);
      if (i < 0) return false;
      final end = i + needle.length;
      final beforeOk = i == 0 || !_isWordChar(haystack[i - 1]);
      final afterOk = end >= haystack.length || !_isWordChar(haystack[end]);
      if (beforeOk && afterOk) return true;
      from = i + 1;
    }
  }

  static final RegExp _word = RegExp(r'[\p{L}\p{N}]', unicode: true);

  static bool _isWordChar(String c) => _word.hasMatch(c);
}
