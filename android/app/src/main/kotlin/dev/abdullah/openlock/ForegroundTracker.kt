package dev.abdullah.openlock

/**
 * Which apps have a resumed activity, rebuilt from the usage-event stream.
 *
 * Android resumes every activity the user can interact with: the full-screen
 * one, each split-screen pane and each freeform or pop-up window. An app is
 * "on screen" here while at least one of its activities is resumed.
 *
 * The stream names an activity by class only, so two instances of one class
 * cannot be told apart. The counts are therefore kept as an upper bound: a
 * stop is charged to an instance that was paused whenever one may exist, and
 * only otherwise to a resumed one (an activity whose process died stops
 * without pausing). The tracker can so report an app that has already gone,
 * but never misses one that is resumed. An over-count ends when the screen
 * turns off, which pauses every activity; each one that returns is resumed
 * again afterwards. It also ends when a home screen, told by [isHome], is
 * resumed: a full-screen activity is paused before that, so one whose stop left
 * it unclear is gone. One that is known to be resumed, such as a pop-up window
 * over the home screen, stays.
 *
 * Counts are not idempotent, so every event is applied exactly once: each
 * [refresh] queries from the newest stamp applied and skips the events already
 * applied at it.
 *
 * Stamps are wall-clock times, and Android moves all of them when the clock is
 * changed. Finding the newest applied events at their stamp shows that none
 * moved; otherwise the state is rebuilt from the events since boot.
 */
class ForegroundTracker(private val isHome: (packageName: String) -> Boolean) {

    data class Event(
        val time: Long,
        val type: Int,
        val packageName: String,
        val className: String,
    )

    private class Instances(var resumed: Int = 0, var paused: Int = 0) {
        /** Paused and not stopped since: no longer resumed, but still in view. */
        var pausedInView = false

        /** The last stop may have been of an instance counted as resumed. */
        var unclear = false
    }

    private val activities = HashMap<String, Instances>()

    /** The applied events that share the newest stamp applied. */
    private var newest: List<Event> = emptyList()

    /**
     * Applies the events logged since the last call. [now] and [bootTime] are
     * the wall clock's readings of this moment and of boot; [query] returns the
     * events stamped in [begin, end), oldest first.
     */
    fun refresh(now: Long, bootTime: Long, query: (begin: Long, end: Long) -> List<Event>) {
        fun eventsFrom(time: Long) =
            // The store moves its stamps only for a change larger than the
            // slack, so up to that far the clock can read behind them. It
            // rejects a query that begins after the clock's reading.
            query(minOf(time, now), now + STORE_CLOCK_SLACK_MS).filter { it.time >= time }

        var events = eventsFrom(newest.firstOrNull()?.time ?: bootTime)
        if (events.take(newest.size) != newest) {
            activities.clear()
            newest = emptyList()
            events = eventsFrom(bootTime)
        }
        for (event in events.drop(newest.size)) {
            apply(event.type, "${event.packageName}/${event.className}")
        }
        events.lastOrNull()?.let { last -> newest = events.takeLastWhile { it.time == last.time } }
    }

    private fun apply(type: Int, activity: String) {
        when (type) {
            ACTIVITY_RESUMED -> activities.getOrPut(activity) { Instances() }.apply {
                resumed++
                pausedInView = false
                endUnclearOverHome()
            }
            ACTIVITY_PAUSED -> {
                val it = activities[activity] ?: return
                if (it.resumed > 0) it.resumed--
                it.paused++
                it.pausedInView = true
            }
            ACTIVITY_STOPPED -> {
                val it = activities[activity] ?: return
                if (it.paused > 0) {
                    it.paused--
                    it.unclear = it.resumed > 0
                } else if (it.resumed > 0) {
                    it.resumed--
                }
                it.pausedInView = false
                if (it.resumed == 0 && it.paused == 0) activities.remove(activity)
                endUnclearOverHome()
            }
            SCREEN_NON_INTERACTIVE -> activities.clear()
        }
    }

    private fun endUnclearOverHome() {
        val atHome = activities.any { (activity, instances) ->
            instances.resumed > 0 && !instances.unclear && isHome(activity.substringBefore('/'))
        }
        if (!atHome) return
        activities.values.removeAll { it.unclear && !it.pausedInView }
        for (instances in activities.values) {
            if (instances.unclear) {
                instances.resumed = 0
                instances.paused = 1
                instances.unclear = false
            }
        }
    }

    /** The packages with a resumed activity. */
    fun resumedPackages(): Set<String> {
        val packages = HashSet<String>()
        for ((activity, instances) in activities) {
            if (instances.resumed > 0) packages.add(activity.substringBefore('/'))
        }
        return packages
    }

    /**
     * The packages still in view: those with a resumed activity, and those
     * whose activity was paused but not stopped, as it is beneath a
     * translucent window or between two activities. An app has left the
     * screen once it is no longer here.
     */
    fun visiblePackages(): Set<String> {
        val packages = HashSet<String>()
        for ((activity, instances) in activities) {
            if (instances.resumed > 0 || instances.pausedInView) {
                packages.add(activity.substringBefore('/'))
            }
        }
        return packages
    }

    /** The classes of [packageName]'s activities still in view. */
    fun visibleClasses(packageName: String): Set<String> =
        classes(packageName) { it.resumed > 0 || it.pausedInView }

    /** The classes of [packageName]'s resumed activities. */
    fun resumedClasses(packageName: String): Set<String> =
        classes(packageName) { it.resumed > 0 }

    private fun classes(packageName: String, include: (Instances) -> Boolean): Set<String> =
        activities.entries
            .filter { it.key.substringBefore('/') == packageName && include(it.value) }
            .mapTo(HashSet()) { it.key.substringAfter('/') }

    companion object {
        // UsageEvents.Event types, as plain ints so the tracker runs in JVM tests.
        const val ACTIVITY_RESUMED = 1
        const val ACTIVITY_PAUSED = 2
        const val SCREEN_NON_INTERACTIVE = 16
        const val ACTIVITY_STOPPED = 23

        /** UsageStatsService.TIME_CHANGE_THRESHOLD_MILLIS. */
        const val STORE_CLOCK_SLACK_MS = 2_000L
    }
}
