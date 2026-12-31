package dev.abdullah.openlock

/** What Lend mode needs before it can start. [id] is its MethodChannel name. */
enum class LendRequirement(val id: String) {
    PIN("pin"),
    USAGE_ACCESS("usageAccess"),
    OVERLAY("overlay"),
}

/** The phone, as far as Lend mode acts on it. */
interface LendDevice {
    fun missing(): Set<LendRequirement>

    /** The first-install time of [packageName], or null if it is not installed. */
    fun installedAt(packageName: String): Long?

    /** Asks for the monitor to run; throws if Android refuses. */
    fun runMonitor()

    fun forgetUnlocks()

    fun verifyPin(pin: String): Boolean

    /** The stored state changed. */
    fun changed()
}

/**
 * The transitions of Lend mode. It ends only through [end], which takes a
 * [proof] given by [provePin] or [proveByBiometric] while it is on. Main thread
 * only.
 */
class LendEngine(
    private val store: LendStore,
    private val device: LendDevice,
    private val proof: OwnerProof,
) {

    /** What a tap on the quick settings tile calls for. */
    enum class Tap { STARTED, OPEN_APP }

    val state: LendState
        get() = store.state

    /**
     * Starts lending with [packages] open, or returns what is missing. While it
     * is already on, nothing changes.
     */
    fun start(packages: Set<String>): Set<LendRequirement> {
        if (state.active) {
            device.runMonitor()
            return emptySet()
        }
        val missing = device.missing()
        if (missing.isNotEmpty()) return missing
        // Before the state says on: a monitor that cannot run leaves it off.
        device.runMonitor()
        device.forgetUnlocks()
        val chosen = packages.mapNotNull { pkg -> device.installedAt(pkg)?.let { pkg to it } }.toMap()
        store.write(LendState(active = true, chosen = chosen))
        device.changed()
        return emptySet()
    }

    fun tileTapped(): Tap {
        if (state.active) return Tap.OPEN_APP
        reconcile()
        val last = state.chosen ?: return Tap.OPEN_APP
        return if (start(last.keys).isEmpty()) Tap.STARTED else Tap.OPEN_APP
    }

    /** Drops chosen apps that are gone; one installed again is not chosen. */
    fun reconcile() {
        val chosen = state.chosen ?: return
        val kept = chosen.filter { (pkg, installedAt) -> device.installedAt(pkg) == installedAt }
        if (kept.size == chosen.size) return
        store.write(state.copy(chosen = kept))
        device.changed()
    }

    /** False for a wrong [pin]. */
    fun provePin(pin: String): Boolean {
        if (!device.verifyPin(pin)) return false
        if (state.active) proof.grant()
        return true
    }

    /** For the success callback of a biometric prompt, and nothing else. */
    fun proveByBiometric() {
        if (state.active) proof.grant()
    }

    /** False, leaving it on, without the owner's proof. */
    fun end(): Boolean {
        if (!state.active) return true
        if (!proof.held) return false
        proof.drop()
        // Unlocks made while lent were made under its rules.
        device.forgetUnlocks()
        store.write(state.copy(active = false))
        device.changed()
        return true
    }
}
