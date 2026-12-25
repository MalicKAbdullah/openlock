package dev.abdullah.openlock

import org.junit.Assert.assertEquals
import org.junit.Test

class NewAppsTest {

    private val known = mapOf("com.kept" to 10L, "com.other" to 20L)

    private fun appeared(installed: Map<String, Long>) = NewApps.appeared(known, installed)

    @Test
    fun aNewPackageAppeared() {
        assertEquals(setOf("com.new"), appeared(known + ("com.new" to 30L)))
    }

    @Test
    fun anUpdateKeepsItsFirstInstallTimeAndIsNotNew() {
        assertEquals(emptySet<String>(), appeared(known))
    }

    @Test
    fun aReinstallSinceTheLastLookIsNew() {
        assertEquals(setOf("com.kept"), appeared(known + ("com.kept" to 40L)))
    }

    @Test
    fun anUninstallAddsNothing() {
        assertEquals(emptySet<String>(), appeared(known - "com.other"))
    }
}
