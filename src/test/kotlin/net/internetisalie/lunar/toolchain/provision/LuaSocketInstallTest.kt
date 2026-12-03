package net.internetisalie.lunar.toolchain.provision

import com.intellij.execution.configurations.GeneralCommandLine
import com.intellij.execution.process.ProcessOutput
import com.intellij.openapi.progress.EmptyProgressIndicator
import com.intellij.openapi.progress.ProgressIndicator
import com.intellij.testFramework.fixtures.BasePlatformTestCase
import net.internetisalie.lunar.toolchain.exec.LuaExecOutcome
import net.internetisalie.lunar.toolchain.exec.LuaExecResult
import java.nio.file.Path
import kotlin.io.path.createDirectories
import kotlin.io.path.createTempDirectory
import kotlin.io.path.writeText
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** BUG-538: provisioning installs luasocket through the environment's own luarocks, best-effort. */
class LuaSocketInstallTest : BasePlatformTestCase() {
    private val platform = LuaHostPlatform(LuaOs.LINUX, LuaArch.X86_64)
    private val indicator: ProgressIndicator by lazy { EmptyProgressIndicator() }

    private class Recording(
        private val exitCode: Int,
    ) : LuaRockInstaller {
        val commands = mutableListOf<List<String>>()

        override fun run(
            cmd: GeneralCommandLine,
            indicator: ProgressIndicator,
        ): LuaExecResult {
            commands += cmd.getCommandLineList(null)
            return LuaExecResult(ProcessOutput("", "gcc: not found", exitCode, false, false), LuaExecOutcome.COMPLETED)
        }
    }

    private fun envWithLuaRocks(): Path {
        val root = createTempDirectory("lunar_env")
        root.resolve("bin").createDirectories()
        root.resolve("bin/luarocks").writeText("#!/bin/sh")
        return root
    }

    fun testInstallsLuasocketWithTheEnvironmentsLuarocks() {
        val root = envWithLuaRocks()
        val installer = Recording(0)
        assertNull(LuaSocketInstall(installer).installInto(root, platform, indicator))
        assertEquals(listOf(listOf("$root/bin/luarocks", "install", "luasocket")), installer.commands)
    }

    fun testFailureIsReturnedNotThrown() {
        val failure = LuaSocketInstall(Recording(1)).installInto(envWithLuaRocks(), platform, indicator)
        assertNotNull(failure)
        assertTrue(failure.orEmpty().contains("luasocket"), failure)
    }

    fun testNoLuarocksMeansNothingToDo() {
        val installer = Recording(0)
        val root = createTempDirectory("lunar_env_bare")
        assertNull(LuaSocketInstall(installer).installInto(root, platform, indicator))
        assertTrue(installer.commands.isEmpty())
    }
}
