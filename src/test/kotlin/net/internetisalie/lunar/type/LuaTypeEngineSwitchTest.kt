package net.internetisalie.lunar.type

import com.intellij.openapi.project.Project
import com.intellij.openapi.util.registry.Registry
import com.intellij.testFramework.PlatformTestUtil
import com.intellij.testFramework.fixtures.BasePlatformTestCase
import net.internetisalie.lunar.lang.psi.types.LuaTypeEngineSwitch
import net.internetisalie.lunar.settings.LuaProjectSettings

/** TYPE-25-05 Phase 2: the switch's flip detection (design §4.1) and its value in a forked test JVM (DR-15). */
class LuaTypeEngineSwitchTest : BasePlatformTestCase() {
    private fun targetCount(): Long =
        LuaProjectSettings
            .getInstance(project)
            .state.targetModificationTracker.modificationCount

    private fun flip() =
        Registry.get(LuaTypeEngineSwitch.KEY).setValue(!LuaTypeEngineSwitch.isLinked(), testRootDisposable)

    fun testFlipBumpsTargetOnce() {
        LuaTypeEngineSwitch.isLinked()
        val c0 = targetCount()
        flip()
        LuaTypeEngineSwitch.isLinked()
        LuaTypeEngineSwitch.isLinked()
        assertEquals(c0 + 1, targetCount())
    }

    fun testFlipRestartsDaemon() {
        LuaTypeEngineSwitch.isLinked()
        PlatformTestUtil.dispatchAllEventsInIdeEventQueue()
        val calls = mutableListOf<Pair<Project, String>>()
        val saved = LuaTypeEngineSwitch.restartDaemon
        LuaTypeEngineSwitch.restartDaemon = { p, r -> calls += p to r }
        try {
            LuaTypeEngineSwitch.isLinked()
            PlatformTestUtil.dispatchAllEventsInIdeEventQueue()
            assertEquals(emptyList<Pair<Project, String>>(), calls)
            flip()
            LuaTypeEngineSwitch.isLinked()
            assertEquals(emptyList<Pair<Project, String>>(), calls)
            PlatformTestUtil.dispatchAllEventsInIdeEventQueue()
            assertEquals(listOf(project to LuaTypeEngineSwitch.REASON), calls)
        } finally {
            LuaTypeEngineSwitch.restartDaemon = saved
        }
    }

    fun testRunEngineMatchesProperty() {
        assertEquals(System.getProperty(LuaTypeEngineSwitch.KEY) == "true", LuaTypeEngineSwitch.isLinked())
    }
}
