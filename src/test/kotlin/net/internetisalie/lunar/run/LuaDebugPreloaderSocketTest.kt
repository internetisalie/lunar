package net.internetisalie.lunar.run

import java.io.File
import java.nio.file.Files
import java.util.concurrent.TimeUnit
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** BUG-538: the debug preloader must name luasocket when `require "socket"` fails. */
class LuaDebugPreloaderSocketTest {
    private val luaBin = File(System.getProperty("user.home"), "bin/lua").absolutePath
    private val pluginLua = File(System.getProperty("user.dir"), "src/main/lua")

    private data class Outcome(
        val exitCode: Int,
        val output: String,
    )

    private fun runPreloader(socketDir: File?): Outcome {
        val emptyDir = Files.createTempDirectory("lunar_nosock").toFile().also { it.deleteOnExit() }
        val script = File(emptyDir, "main.lua").also { it.writeText("print('ran')") }
        val process =
            ProcessBuilder(luaBin, script.absolutePath)
                .redirectErrorStream(true)
                .apply {
                    environment()["LUA_INIT"] = "@${File(pluginLua, "debug.lua").absolutePath}"
                    environment()["LUNAR_DEBUGGER_PACKAGE"] = "mobdebug"
                    environment()["LUNAR_LUA_PATH_TEMPLATE"] =
                        "${pluginLua.absolutePath}/?.lua;${pluginLua.absolutePath}/?/init.lua"
                    environment()["LUA_PATH"] =
                        socketDir?.let { "${it.absolutePath}/?.lua" } ?: "${emptyDir.absolutePath}/?.lua"
                    environment()["LUA_CPATH"] = "${emptyDir.absolutePath}/?.so"
                    environment()["MOBDEBUG_PORT"] = "1"
                }.start()
        val output = process.inputStream.bufferedReader().readText()
        assertTrue(process.waitFor(20, TimeUnit.SECONDS))
        return Outcome(process.exitValue(), output)
    }

    @Test
    fun testMissingSocketReportsLuasocketGuidance() {
        val outcome = runPreloader(null)
        assertEquals(1, outcome.exitCode)
        assertTrue(LuaDebugSocketGuidance.matches(outcome.output), outcome.output)
        assertTrue(outcome.output.contains("luarocks install luasocket"), outcome.output)
        assertFalse(outcome.output.contains("stack traceback"), outcome.output)
    }
}
