package dev.abdullah.openlock

/** One node of the active window's accessibility tree: its visible text or
 *  content description, whether it or an ancestor of it takes clicks, and its
 *  resource id (e.g. `com.android.settings:id/entity_header_title`). */
data class ScreenNode(
    val text: String?,
    val inClickable: Boolean = false,
    val viewId: String? = null,
)

/**
 * Decides whether the active window is an OS screen *about OpenLock itself*
 * that could weaken or remove it. Mirror of the Dart `UninstallGuard`.
 *
 * A screen is about OpenLock when it names one of OpenLock's own components
 * (or its package) as its subject. The names are the ones PackageManager
 * gives the system to show, so no translated wording is matched. In Settings,
 * a subject is a header or title, never a row: lists that merely contain
 * OpenLock's row (Apps, special access lists, search results) carry it in a
 * clickable row. A header is recognised by lying outside anything clickable,
 * or, where Android makes the whole header block clickable, by the header's
 * view id. Activity classes cannot tell pages apart: most are generic hosts.
 */
object UninstallGuard {

    const val SETTINGS_PACKAGE = "com.android.settings"

    /** Resource-id suffixes of the single-app header in Settings: the App info
     *  header (SettingsLib EntityHeaderController) and the device-admin
     *  screen's app name. */
    private val HEADER_ID_SUFFIXES = listOf(
        ":id/entity_header_title",
        ":id/admin_name",
    )

    private const val DEVICE_ADMIN_ADD_CLASS = "deviceadminadd"

    /** Packages whose windows can host a screen that removes OpenLock. */
    fun isCandidatePackage(pkg: String): Boolean =
        pkg == SETTINGS_PACKAGE || isPackageInstaller(pkg)

    fun isPackageInstaller(pkg: String): Boolean =
        pkg == "com.android.packageinstaller" ||
            pkg == "com.google.android.packageinstaller" ||
            pkg.endsWith(".packageinstaller")

    /**
     * [windowPackage]/[windowClass] come from the latest window-state change;
     * [nodes] is the active window's flattened tree; [ownNames] are the labels
     * of OpenLock and its components in the current locale and [ownPackage]
     * its package name.
     */
    fun isAboutOwnApp(
        windowPackage: String,
        windowClass: String?,
        nodes: List<ScreenNode>,
        ownNames: Set<String>,
        ownPackage: String,
    ): Boolean {
        fun mentionsUs(node: ScreenNode) =
            ownNames.any { mentions(node.text, it, ownPackage) }

        // The uninstaller dialog only ever concerns one app; it names it in the
        // title (AOSP) or message (One UI).
        if (isPackageInstaller(windowPackage)) return nodes.any(::mentionsUs)
        if (windowPackage != SETTINGS_PACKAGE) return false

        val titledByUs = nodes.any { node ->
            val text = node.text?.trim()
            val isHeader = !node.inClickable ||
                HEADER_ID_SUFFIXES.any { node.viewId?.endsWith(it) == true }
            isHeader && text != null &&
                (text == ownPackage || ownNames.any { sameText(text, it) })
        }
        if (titledByUs) return true

        // DeviceAdminAdd is a single-app screen; its body text names the admin
        // app even where the OEM layout puts the name elsewhere.
        val isDeviceAdminAdd =
            windowClass?.lowercase()?.contains(DEVICE_ADMIN_ADD_CLASS) == true
        return isDeviceAdminAdd && nodes.any(::mentionsUs)
    }

    private fun sameText(text: String, name: String): Boolean =
        text.equals(name.trim(), ignoreCase = true)

    /** [text] names the app: its package name, or its label as a whole word
     *  ("OpenLock" in "Uninstall OpenLock?" but not in "OpenLockPro"). */
    private fun mentions(text: String?, label: String, pkg: String): Boolean {
        if (text.isNullOrEmpty()) return false
        if (text.contains(pkg)) return true
        val needle = label.trim()
        if (needle.isEmpty()) return false
        var from = 0
        while (true) {
            val i = text.indexOf(needle, from, ignoreCase = true)
            if (i < 0) return false
            val end = i + needle.length
            val before = if (i == 0) null else text[i - 1]
            val after = if (end >= text.length) null else text[end]
            if ((before == null || !before.isLetterOrDigit()) &&
                (after == null || !after.isLetterOrDigit())
            ) {
                return true
            }
            from = i + 1
        }
    }
}
