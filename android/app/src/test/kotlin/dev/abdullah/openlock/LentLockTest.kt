package dev.abdullah.openlock

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class LentLockTest {

    private val essentials = Essentials(
        homes = setOf("launcher"),
        apps = setOf("launcher", "systemui", "keyboard"),
        permissionScreens = setOf("permissions/GrantActivity"),
        emergencyScreens = setOf("telephony/EmergencyDialer"),
        callApps = setOf("phone", "incall"),
    )

    private fun needsLock(
        pkg: String,
        showing: Set<String> = setOf("Main"),
        chosen: Set<String> = setOf("video"),
        calling: Boolean = false,
    ) = LockLogic.needsLockWhileLent(pkg, showing, chosen, essentials, calling)

    @Test
    fun onlyTheChosenAppsOpen() {
        assertFalse(needsLock("video"))
        for (pkg in listOf("bank", "settings", "store", "installer", "files", "photos", "browser")) {
            assertTrue(pkg, needsLock(pkg))
        }
    }

    @Test
    fun withNothingChosenEveryAppIsLockedAndThePhoneStillWorks() {
        assertTrue(needsLock("video", chosen = emptySet()))
        for (pkg in listOf("launcher", "systemui", "keyboard")) {
            assertFalse(pkg, needsLock(pkg, chosen = emptySet()))
        }
    }

    @Test
    fun permissionAndEmergencyScreensOpenButNotTheRestOfTheirApps() {
        assertFalse(needsLock("permissions", showing = setOf("GrantActivity")))
        assertFalse(needsLock("telephony", showing = setOf("EmergencyDialer")))
        assertTrue(needsLock("permissions", showing = setOf("ManageActivity")))
        assertTrue(needsLock("telephony", showing = setOf("NetworkSettings")))
        assertTrue(needsLock("telephony", showing = setOf("EmergencyDialer", "NetworkSettings")))
        assertTrue(needsLock("permissions", showing = emptySet()))
    }

    @Test
    fun thePhoneAppLeftOutOpensOnlyWhileACallRingsOrRuns() {
        for (pkg in listOf("phone", "incall")) {
            assertTrue(pkg, needsLock(pkg))
            assertFalse(pkg, needsLock(pkg, calling = true))
        }
        assertTrue(needsLock("bank", calling = true))
    }

    @Test
    fun whileLentAnUnlockedAppLocksOnLeavingWhateverTheSetting() {
        var now = 1_000L
        for (configured in listOf("immediately", "afterTimeout", "onScreenOff")) {
            val relock = RelockState { now }
            now++
            relock.unlocked("bank")
            val mode = LockLogic.relockMode(lent = true, configured = configured)
            assertFalse(relock.isLocked("bank", mode, 15))
            now++
            relock.left("bank")
            assertTrue(configured, relock.isLocked("bank", mode, 15))
            assertEquals(configured, LockLogic.relockMode(lent = false, configured = configured))
        }
    }

    @Test
    fun beingBesideAHomeScreenIsLeaving() {
        val homes = essentials.homes
        // Picture-in-picture over the home screen.
        assertEquals(
            setOf("launcher"),
            LockLogic.inViewWhileLent(setOf("launcher"), setOf("launcher", "bank"), homes),
        )
        // Beneath a permission dialog.
        assertEquals(
            setOf("permissions", "bank"),
            LockLogic.inViewWhileLent(setOf("permissions"), setOf("permissions", "bank"), homes),
        )
    }

    @Test
    fun aPausedAppInViewIsLockedWhileLent() {
        // Picture-in-picture, or the unfocused split-screen pane.
        val onScreen = LockLogic.onScreenWhileLent(
            resumed = setOf("video"),
            visible = setOf("video", "bank"),
            urgentScreen = false,
        )
        assertEquals("bank", LockLogic.lockTarget(null, onScreen, held = false) { needsLock(it) })
    }

    @Test
    fun aPausedAppNeverPutsTheLockOverACallOrEmergencyScreen() {
        val onScreen = LockLogic.onScreenWhileLent(
            resumed = setOf("phone"),
            visible = setOf("phone", "bank"),
            urgentScreen = true,
        )
        assertEquals(setOf("phone"), onScreen)
    }

    @Test
    fun theHomeScreensAreEveryOneButSettings() {
        assertEquals(
            setOf("launcher", "other"),
            LockLogic.homeScreens(setOf("launcher", "other", "settings"), settings = "settings"),
        )
    }

    @Test
    fun notificationsOfAppsThatAreNotChosenAreHidden() {
        fun hidden(pkg: String) =
            LockLogic.hidesNotificationsWhileLent(pkg, setOf("video"), essentials)
        assertTrue(hidden("bank"))
        assertTrue(hidden("phone"))
        assertFalse(hidden("video"))
        assertFalse(hidden("systemui"))
    }

    @Test
    fun hidingWhileLentLeavesCallsAndDropsGroupSummaries() {
        fun hiding(summary: Boolean = false, category: String? = null, ongoing: Boolean = false) =
            NotificationRedaction.hidingWhileLent(
                isOngoing = ongoing,
                isForegroundService = false,
                isGroupSummary = summary,
                isMediaSession = false,
                category = category,
            )
        assertEquals(NotificationRedaction.Hiding.REPLACE, hiding())
        assertEquals(NotificationRedaction.Hiding.CANCEL, hiding(summary = true))
        assertEquals(NotificationRedaction.Hiding.LEAVE, hiding(category = "call"))
        assertEquals(NotificationRedaction.Hiding.LEAVE, hiding(summary = true, ongoing = true))
    }

    @Test
    fun lendingAloneIsSomethingToEnforce() {
        assertTrue(LockLogic.hasWork(0, 0, lockNewApps = false, lending = true))
        assertFalse(LockLogic.hasWork(0, 0, lockNewApps = false, lending = false))
        assertTrue(LockLogic.hasWork(1, 0, lockNewApps = false, lending = false))
        assertTrue(LockLogic.hasWork(0, 1, lockNewApps = false, lending = false))
        assertTrue(LockLogic.hasWork(0, 0, lockNewApps = true, lending = false))
    }
}
