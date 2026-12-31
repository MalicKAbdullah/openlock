package dev.abdullah.openlock

import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleOwner
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class LendEngineTest {

    private var now = 1_000L
    private val relock = RelockState { now }
    private val prefs = FakePreferences()
    private val phone = Phone()
    private val proof = OwnerProof()

    private inner class Phone : LendDevice {
        var lacking = emptySet<LendRequirement>()
        val installed = hashMapOf("video" to 10L, "maps" to 20L, "bank" to 30L)
        var monitorStarts = 0
        var monitorRefused = false
        var changes = 0

        override fun missing() = lacking
        override fun installedAt(packageName: String) = installed[packageName]

        override fun runMonitor() {
            check(!monitorRefused)
            monitorStarts++
        }

        override fun forgetUnlocks() = relock.forgetUnlocks()
        override fun verifyPin(pin: String) = pin == "258025"

        override fun changed() {
            changes++
        }
    }

    /** As a new process over the same preferences. */
    private fun engine() = LendEngine(LendStore(prefs), phone, proof)

    private fun LendEngine.endAsOwner(): Boolean {
        provePin("258025")
        return end()
    }

    private val screen = object : LifecycleOwner {
        override val lifecycle: Lifecycle
            get() = throw UnsupportedOperationException()
    }

    private fun unlock(pkg: String) {
        now++
        relock.unlocked(pkg)
    }

    private fun locked(pkg: String) = relock.isLocked(pkg, "onScreenOff", 1)

    @Test
    fun nothingIsOnAndNothingIsChosenBeforeFirstUse() {
        assertEquals(LendState(active = false, chosen = null), engine().state)
        assertNull(engine().state.lentApps)
        assertEquals(0, prefs.commits)
    }

    @Test
    fun startingOpensTheChosenAppsAndRunsTheMonitor() {
        val engine = engine()
        assertEquals(emptySet<LendRequirement>(), engine.start(setOf("video")))
        assertEquals(setOf("video"), engine.state.lentApps)
        assertEquals(1, phone.monitorStarts)
        assertEquals(1, phone.changes)
    }

    @Test
    fun whatIsMissingIsReturnedAndNothingStarts() {
        for (requirement in LendRequirement.values()) {
            phone.lacking = setOf(requirement)
            assertEquals(setOf(requirement), engine().start(setOf("video")))
        }
        assertFalse(engine().state.active)
        assertEquals(0, phone.monitorStarts)
        assertEquals(0, prefs.commits)
    }

    @Test
    fun aMonitorAndroidRefusesLeavesItOff() {
        phone.monitorRefused = true
        assertThrows(IllegalStateException::class.java) { engine().start(setOf("video")) }
        assertFalse(engine().state.active)
    }

    @Test
    fun aStateThatCouldNotBeSavedSaysSo() {
        prefs.commitSucceeds = false
        assertThrows(IllegalStateException::class.java) { engine().start(setOf("video")) }
    }

    @Test
    fun startingForgetsEveryEarlierUnlock() {
        unlock("bank")
        assertFalse(locked("bank"))
        engine().start(emptySet())
        assertTrue(locked("bank"))
    }

    @Test
    fun itIsStillOnForANewProcess() {
        engine().start(setOf("video", "maps"))
        assertEquals(setOf("video", "maps"), engine().state.lentApps)
    }

    @Test
    fun aSecondStartChangesNothing() {
        val engine = engine()
        engine.start(setOf("video"))
        unlock("bank")
        engine.start(setOf("bank"))
        assertEquals(setOf("video"), engine.state.lentApps)
        assertFalse(locked("bank"))
        assertEquals(1, prefs.commits)
    }

    @Test
    fun theSecondTapOnTheTileOpensTheAppAndLeavesItOn() {
        engine().start(setOf("video"))
        engine().endAsOwner()

        assertEquals(LendEngine.Tap.STARTED, engine().tileTapped())
        assertEquals(LendEngine.Tap.OPEN_APP, engine().tileTapped())
        assertEquals(setOf("video"), engine().state.lentApps)
    }

    @Test
    fun theTileOpensTheAppBeforeThereIsAChoice() {
        assertEquals(LendEngine.Tap.OPEN_APP, engine().tileTapped())
        assertFalse(engine().state.active)
    }

    @Test
    fun theTileOpensTheAppWhenSomethingIsMissing() {
        engine().start(setOf("video"))
        engine().endAsOwner()
        phone.lacking = setOf(LendRequirement.OVERLAY)

        assertEquals(LendEngine.Tap.OPEN_APP, engine().tileTapped())
        assertFalse(engine().state.active)
    }

    @Test
    fun choosingNothingIsAChoiceTheTileStartsWith() {
        engine().start(emptySet())
        engine().endAsOwner()

        assertEquals(LendEngine.Tap.STARTED, engine().tileTapped())
        assertEquals(emptySet<String>(), engine().state.lentApps)
    }

    @Test
    fun theRightPinEndsItAndKeepsTheChoice() {
        engine().start(setOf("video"))
        assertTrue(engine().provePin("258025"))
        assertTrue(engine().end())
        assertEquals(LendState(active = false, chosen = mapOf("video" to 10L)), engine().state)
    }

    @Test
    fun aWrongPinLeavesItOn() {
        engine().start(setOf("video"))
        assertFalse(engine().provePin("000000"))
        assertFalse(engine().end())
        assertTrue(engine().state.active)
    }

    @Test
    fun theFingerprintPromptSucceedingLetsItEnd() {
        engine().start(setOf("video"))
        engine().proveByBiometric()
        assertTrue(engine().end())
        assertFalse(engine().state.active)
    }

    @Test
    fun itDoesNotEndWithoutProof() {
        engine().start(setOf("video"))
        unlock("bank")
        assertFalse(engine().end())
        assertTrue(engine().state.active)
        assertFalse(locked("bank"))
        assertEquals(1, prefs.commits)
    }

    @Test
    fun theScreenStoppingTakesTheProofWithIt() {
        engine().start(emptySet())
        engine().provePin("258025")
        proof.onStop(screen)
        assertFalse(engine().end())
        assertTrue(engine().state.active)
    }

    @Test
    fun aProofEndsOneLendingAndNotTheNext() {
        engine().start(emptySet())
        engine().endAsOwner()
        engine().tileTapped()
        assertFalse(engine().end())
        assertTrue(engine().state.active)
    }

    @Test
    fun aProofGivenBeforeLendingDoesNotEndIt() {
        engine().provePin("258025")
        engine().proveByBiometric()
        engine().start(emptySet())
        assertFalse(engine().end())
        assertTrue(engine().state.active)
    }

    @Test
    fun endingForgetsUnlocksMadeWhileLent() {
        engine().start(emptySet())
        unlock("bank")
        engine().endAsOwner()
        assertTrue(locked("bank"))
    }

    @Test
    fun aSecondEndChangesNothing() {
        engine().start(emptySet())
        engine().endAsOwner()
        unlock("bank")
        assertTrue(engine().endAsOwner())
        assertTrue(engine().end())
        assertFalse(locked("bank"))
        assertEquals(2, prefs.commits)
    }

    @Test
    fun anUninstalledAppIsDroppedAndStaysDroppedWhenInstalledAgain() {
        engine().start(setOf("video", "maps"))
        phone.installed.remove("maps")
        engine().reconcile()
        assertEquals(setOf("video"), engine().state.lentApps)

        phone.installed["maps"] = 99L
        engine().reconcile()
        assertEquals(setOf("video"), engine().state.lentApps)
    }

    @Test
    fun aReinstallNobodySawIsNotChosen() {
        engine().start(setOf("video", "maps"))
        engine().endAsOwner()
        phone.installed["maps"] = 99L

        engine().tileTapped()

        assertEquals(setOf("video"), engine().state.lentApps)
    }

    @Test
    fun anUpdateKeepsTheChoice() {
        engine().start(setOf("video"))
        engine().reconcile()
        assertEquals(setOf("video"), engine().state.lentApps)
        assertEquals(1, prefs.commits)
    }

    @Test
    fun aPackageThatIsNotInstalledIsNotChosen() {
        engine().start(setOf("video", "gone"))
        assertEquals(setOf("video"), engine().state.lentApps)
    }
}
