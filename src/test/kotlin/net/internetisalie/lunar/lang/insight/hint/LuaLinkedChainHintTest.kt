package net.internetisalie.lunar.lang.insight.hint

import com.intellij.codeInsight.hints.InlayDumpUtil
import com.intellij.openapi.util.registry.Registry
import com.intellij.testFramework.IndexingTestUtil
import net.internetisalie.lunar.lang.psi.types.LuaSnapshotBuildMeter
import net.internetisalie.lunar.lang.psi.types.LuaTypeEngineSwitch
import net.internetisalie.lunar.lang.psi.types.link.LuaLinkService
import java.util.Collections

/** TYPE-25-05 Phase 4: a chain step's inferred return, declared in another file, read through the linked engine. */
class LuaLinkedChainHintTest : LuaInlayHintsTestCase() {
    private val records = Collections.synchronizedList(mutableListOf<LuaSnapshotBuildMeter.BuildRecord>())

    override fun setUp() {
        super.setUp()
        setOptionEnabled(
            LuaTypeInlayHintProvider.LOCAL_VARIABLE_TYPE_OPTION_ID,
            LuaTypeInlayHintProvider.PROVIDER_ID,
            false,
        )
        setOptionEnabled(LuaTypeInlayHintProvider.RETURN_TYPE_OPTION_ID, LuaTypeInlayHintProvider.PROVIDER_ID, false)
        setProviderEnabled(LuaParameterInlayHintsProvider.PROVIDER_ID, false)
        setOptionEnabled(
            LuaMethodChainInlayHintProvider.METHOD_CHAIN_OPTION_ID,
            LuaMethodChainInlayHintProvider.PROVIDER_ID,
            true,
        )
        setLinked(true)
        LuaLinkService.getInstance(project).resetForTest()
    }

    override fun tearDown() {
        try {
            LuaSnapshotBuildMeter.sink = null
            enableIsolatedHints()
        } catch (failure: Throwable) {
            addSuppressedException(failure)
        } finally {
            super.tearDown()
        }
    }

    /**
     * The base restores only settings that held a value at its `setUp`, and an unset one reads as enabled, so the
     * hints this class turned off are turned back on, or every later inlay test in the JVM runs without them.
     */
    private fun enableIsolatedHints() {
        setOptionEnabled(
            LuaTypeInlayHintProvider.LOCAL_VARIABLE_TYPE_OPTION_ID,
            LuaTypeInlayHintProvider.PROVIDER_ID,
            true,
        )
        setOptionEnabled(LuaTypeInlayHintProvider.RETURN_TYPE_OPTION_ID, LuaTypeInlayHintProvider.PROVIDER_ID, true)
        setProviderEnabled(LuaParameterInlayHintsProvider.PROVIDER_ID, true)
    }

    fun testChainInferredCrossFile() {
        val files = runChain(HINTED)
        assertFalse(files.toString(), "lib.lua" in files)
    }

    /**
     * The recursive engine reads `setName`'s inferred return as the union `{  } | Builder`, which names no class,
     * so no step after it is hinted: the switch-off answer, unchanged by the linked branch.
     */
    fun testChainInferredCrossFileSwitchOff() {
        setLinked(false)
        runChain(InlayDumpUtil.removeInlays(HINTED))
    }

    private fun setLinked(value: Boolean) = Registry.get(LuaTypeEngineSwitch.KEY).setValue(value, testRootDisposable)

    /** The chain fixture's dump checked; the files whose snapshots were built while collecting its hints. */
    private fun runChain(expected: String): List<String> {
        myFixture.addFileToProject(
            "lib.lua",
            """
            ---@class Builder
            ---@field setName any
            local Builder = {}
            function Builder:setName(n) return self end
            function Builder:setAge(a) return self end
            return Builder
            """.trimIndent(),
        )
        IndexingTestUtil.waitUntilIndexesAreReady(project)
        records.clear()
        LuaSnapshotBuildMeter.sink = { records += it }
        doLuaTestProvider("test.lua", expected, LuaMethodChainInlayHintProvider())
        return records.map { it.path.substringAfterLast('/') }
    }

    private companion object {
        val HINTED =
            """
            local B = require("lib")
            local b = B
            b:setName("x")
                :setName("y")/*<# : Builder #>*/
                :setAge(3)/*<# : Builder #>*/
            """.trimIndent()
    }
}
