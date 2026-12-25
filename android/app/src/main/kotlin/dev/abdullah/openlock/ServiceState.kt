package dev.abdullah.openlock

/**
 * Whether a service is running, and who is waiting for that to change.
 * Starting and stopping a service only asks the system for it; the change
 * happens later, in the service's own callbacks. Main thread only, apart
 * from reading [isRunning].
 */
class ServiceState {
    @Volatile
    var isRunning: Boolean = false
        private set

    private val waiters = ArrayList<Pair<Boolean, () -> Unit>>()

    fun set(running: Boolean) {
        isRunning = running
        val due = waiters.filter { it.first == running }
        waiters.removeAll(due)
        due.forEach { it.second() }
    }

    /** Runs [action] once [isRunning] equals [running], at once if it does. */
    fun whenRunning(running: Boolean, action: () -> Unit) {
        if (isRunning == running) action() else waiters.add(running to action)
    }
}
