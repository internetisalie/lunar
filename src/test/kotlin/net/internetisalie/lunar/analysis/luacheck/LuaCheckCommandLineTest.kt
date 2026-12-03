package net.internetisalie.lunar.analysis.luacheck

import net.internetisalie.lunar.toolchain.model.LuaRegisteredTool
import net.internetisalie.lunar.toolchain.model.LuaToolHealth
import net.internetisalie.lunar.toolchain.model.Origin
import net.internetisalie.lunar.toolchain.registry.LuaKindOptionKeys
import net.internetisalie.lunar.toolchain.registry.ToolchainSettingsTestCase
import java.util.UUID

/**
 * TOOLING-05 Phase 1 — TC 1/2. `newLuaCheckCommandLine` resolves the binary via the
 * [net.internetisalie.lunar.toolchain.resolve.LuaToolResolver] and reads arguments from the
 * TOOLING-02 kind-scoped option; an empty registry yields `null` (no hardcoded default path).
 */
class LuaCheckCommandLineTest : ToolchainSettingsTestCase() {
    fun `test TC1 resolves bound tool and merges configured plus default arguments`() {
        val luaCheck = seedToolAt("luacheck", "/tmp/tools/luacheck")
        settings.setBinding("luacheck", luaCheck.id)
        settings.setKindOption(LuaKindOptionKeys.LUACHECK_ARGUMENTS, "--std max")

        val workDir = myFixture.tempDirFixture.getFile(".")!!
        val cmd = newLuaCheckCommandLine(project, "a.lua", workDir)!!

        assertEquals("/tmp/tools/luacheck", cmd.exePath)
        val params = cmd.parametersList.list
        assertTrue(params.containsAll(listOf("--std", "max", "--codes", "--ranges", "a.lua")))
        assertEquals("a.lua", params.last())
    }

    fun `test BUG-451 target std is sent when no luacheckrc exists`() {
        assertEquals(listOf("--std"), stdFlags(configuredArgs = "", rcPresent = false).take(1))
    }

    fun `test BUG-451 target std is omitted when luacheckrc is discoverable`() {
        assertEquals(emptyList<String>(), stdFlags(configuredArgs = "", rcPresent = true))
    }

    fun `test BUG-451 explicit std in settings is the only std sent`() {
        assertEquals(listOf("--std", "max"), stdFlags(configuredArgs = "--std max", rcPresent = false))
    }

    fun `test BUG-451 explicit std in equals form suppresses the target std`() {
        assertEquals(emptyList<String>(), stdFlags(configuredArgs = "--std=max", rcPresent = false))
    }

    fun `test BUG-451 no-config sends the target std despite a luacheckrc`() {
        assertEquals(listOf("--std"), stdFlags(configuredArgs = "--no-config", rcPresent = true).take(1))
    }

    private fun stdFlags(
        configuredArgs: String,
        rcPresent: Boolean,
    ): List<String> {
        val luaCheck = seedToolAt("luacheck", "/tmp/tools/luacheck")
        settings.setBinding("luacheck", luaCheck.id)
        settings.setKindOption(LuaKindOptionKeys.LUACHECK_ARGUMENTS, configuredArgs)
        val root = myFixture.tempDirFixture.getFile(".")!!
        if (rcPresent) myFixture.addFileToProject(".luacheckrc", "std = 'min'")
        val params = newLuaCheckCommandLine(project, "a.lua", root)!!.parametersList.list
        val at = params.indexOf("--std")
        return if (at < 0) emptyList() else params.subList(at, at + 2)
    }

    fun `test TC2 empty registry yields null without default path`() {
        val workDir = myFixture.tempDirFixture.getFile(".")!!
        assertNull(newLuaCheckCommandLine(project, "a.lua", workDir))
    }

    fun `test dedupePairs keeps repeated value tokens across distinct pairs`() {
        val input = listOf("--ignore", "611", "--max-line-length", "611", "--codes", "--ranges")
        assertEquals(input, dedupePairs(input))
    }

    fun `test dedupePairs collapses duplicate lone flag and duplicate pair`() {
        val input = listOf("--codes", "--codes", "--std", "max", "--std", "max")
        assertEquals(listOf("--codes", "--std", "max"), dedupePairs(input))
    }

    private fun seedToolAt(
        kindId: String,
        path: String,
    ): LuaRegisteredTool {
        val model =
            LuaRegisteredTool(
                id = UUID.randomUUID().toString(),
                kindId = kindId,
                path = path,
                version = "1.0.0",
                luaVersion = null,
                runtime = null,
                origin = Origin.MANUAL,
                environmentId = null,
                health =
                    LuaToolHealth(
                        fileExists = true,
                        executable = true,
                        probeOk = true,
                        probedAtMtime = 1L,
                        reason = null,
                    ),
            )
        registry.registerProvisioned(model)
        return model
    }
}
