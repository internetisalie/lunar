package net.internetisalie.lunar.run

import net.internetisalie.lunar.toolchain.model.LuaRegisteredTool
import net.internetisalie.lunar.toolchain.model.LuaToolHealth
import net.internetisalie.lunar.toolchain.model.Origin
import net.internetisalie.lunar.toolchain.provision.LuaArch
import net.internetisalie.lunar.toolchain.provision.LuaHostPlatform
import net.internetisalie.lunar.toolchain.provision.LuaOs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class LuaDebugSocketGuidanceTest {
    @Test
    fun testMatchesThePreloaderLine() {
        assertTrue(LuaDebugSocketGuidance.matches("Lunar: debugging needs luasocket in this Lua environment, and ..."))
        assertFalse(LuaDebugSocketGuidance.matches("module 'socket' not found"))
    }

    @Test
    fun testMessageOffersInstallOnlyWhenPossible() {
        assertTrue(LuaDebugSocketGuidance.message(true).contains("Install it into the active environment"))
        assertTrue(LuaDebugSocketGuidance.message(false).contains("luarocks install luasocket"))
    }

    private fun luarocks(
        origin: Origin,
        path: String,
    ) = LuaRegisteredTool(
        "id",
        "luarocks",
        path,
        null,
        null,
        null,
        origin,
        null,
        LuaToolHealth(true, true, null, null, null),
    )

    @Test
    fun testInstallActionOnlyForProvisionedLuarocks() {
        val linux = LuaHostPlatform(LuaOs.LINUX, LuaArch.X86_64)
        val managed = LuaDebugSocketGuidance.installArgv(luarocks(Origin.PROVISIONED, "/p/.lua/bin/luarocks"), linux)
        assertEquals(listOf("/p/.lua/bin/luarocks", "install", "luasocket"), managed)
        assertNull(LuaDebugSocketGuidance.installArgv(luarocks(Origin.DISCOVERED, "/usr/bin/luarocks"), linux))
        assertNull(LuaDebugSocketGuidance.installArgv(luarocks(Origin.MANUAL, "/opt/bin/luarocks"), linux))
        assertNull(LuaDebugSocketGuidance.installArgv(null, linux))
    }

    @Test
    fun testWindowsInstallTargetsTheEnvironmentTree() {
        val windows = LuaHostPlatform(LuaOs.WINDOWS, LuaArch.X86_64)
        val argv = LuaDebugSocketGuidance.installArgv(luarocks(Origin.PROVISIONED, "/p/.lua/bin/luarocks.exe"), windows)
        assertEquals(listOf("--tree", "/p/.lua"), argv?.filterIndexed { i, _ -> i in 3..4 })
    }
}
