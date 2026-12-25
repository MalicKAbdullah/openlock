package dev.abdullah.openlock

import kotlin.math.abs

/**
 * The part of Android's usage store that clock changes touch
 * (UserUsageStatsService): events carry wall-clock stamps, and the first query
 * or report after a change of more than two seconds moves every stored stamp
 * by that change before doing anything else.
 */
class FakeUsageStore {
    var elapsed = 100_000L
        private set
    private var wallOffset = 1_800_000_000_000L
    private var snapshotOffset = wallOffset
    private val events = ArrayList<Pair<Long, Pair<Int, String>>>()

    val wall: Long get() = wallOffset + elapsed
    val bootTime: Long get() = wallOffset

    fun pass(millis: Long) {
        elapsed += millis
    }

    fun changeClock(millis: Long) {
        wallOffset += millis
    }

    fun report(type: Int, activity: String) {
        noticeClockChange()
        events.add(snapshotOffset + elapsed to (type to activity))
        elapsed += 10
    }

    /** Stamp, type and activity of the events in [begin, end). */
    fun query(begin: Long, end: Long): List<Triple<Long, Int, String>> {
        noticeClockChange()
        if (begin > wall || begin >= end) return emptyList()
        return events.filter { it.first >= begin && it.first < end }
            .map { Triple(it.first, it.second.first, it.second.second) }
    }

    private fun noticeClockChange() {
        val change = wallOffset - snapshotOffset
        if (abs(change) <= 2_000) return
        for (i in events.indices) events[i] = events[i].first + change to events[i].second
        snapshotOffset = wallOffset
    }
}
