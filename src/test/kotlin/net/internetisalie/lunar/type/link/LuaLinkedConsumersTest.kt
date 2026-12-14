package net.internetisalie.lunar.type.link

import com.intellij.openapi.application.runReadAction
import com.intellij.openapi.vfs.VirtualFile
import com.intellij.psi.PsiElement
import com.intellij.psi.util.PsiTreeUtil
import net.internetisalie.lunar.lang.psi.LuaFuncDecl
import net.internetisalie.lunar.lang.psi.LuaFuncDef
import net.internetisalie.lunar.lang.psi.LuaLocalFuncDecl
import net.internetisalie.lunar.lang.psi.LuaMemberResolution
import net.internetisalie.lunar.lang.psi.LuaNameRef
import net.internetisalie.lunar.lang.psi.types.LuaCrossFileTypes
import net.internetisalie.lunar.lang.psi.types.LuaFunctionType
import net.internetisalie.lunar.lang.psi.types.LuaPrimitiveType
import net.internetisalie.lunar.lang.psi.types.LuaSnapshotBuildMeter
import java.util.Collections

/** TYPE-25-05 Phase 4: a consumer's read of another file's declaration goes through the linked engine. */
class LuaLinkedConsumersTest : LuaLinkedTestCase() {
    private val records = Collections.synchronizedList(mutableListOf<LuaSnapshotBuildMeter.BuildRecord>())

    override fun tearDown() {
        try {
            LuaSnapshotBuildMeter.sink = null
        } catch (failure: Throwable) {
            addSuppressedException(failure)
        } finally {
            super.tearDown()
        }
    }

    private fun collect() {
        records.clear()
        LuaSnapshotBuildMeter.sink = { records += it }
    }

    private fun recorded(): List<Pair<String, Int>> = records.map { it.path.substringAfterLast('/') to it.depth }

    private fun recordedFiles(): List<String> = recorded().map { it.first }

    fun testValueTypeOfCrossFile() {
        val lib = add("lib.lua", "local function f(a) return a end", "return f")
        val use = add("use.lua", "return 1")
        collect()
        val type =
            runReadAction {
                val decl = PsiTreeUtil.findChildOfType(psiOf(lib), LuaLocalFuncDecl::class.java)
                LuaCrossFileTypes.valueTypeOf(requireNotNull(decl), psiOf(use))
            }
        assertInstanceOf(type, LuaFunctionType::class.java)
        assertEquals(emptyList<Pair<String, Int>>(), recorded())
    }

    fun testCallbackCrossFile() {
        add("lib.lua", "lib = {}", "---@param cb fun(n: number)", "function lib.each(cb) end")
        val use = add("use.lua", "local lib = require(modname)", "lib.each(function(x) end)")
        collect()
        val types = read(use)
        val x = runReadAction { types.graphTypeToLuaType(types.getValueType(lambdaParameter(use))) }
        assertSame(LuaPrimitiveType.NUMBER, x)
        assertEquals(listOf("use.lua"), recordedFiles())
    }

    fun testRequiredModuleMember() {
        val lib = add("lib.lua", "local M = {}", "function M.run() end", "return M")
        val use = add("use.lua", "local m = require(\"lib\")", "m.run()")
        collect()
        val targets = runReadAction { LuaMemberResolution.typedTargets(runRef(use)) }
        val runDecl = runReadAction { PsiTreeUtil.findChildOfType(psiOf(lib), LuaFuncDecl::class.java) }
        assertEquals(listOf(requireNotNull(runDecl)), targets)
        assertFalse(recorded().toString(), "lib.lua" in recordedFiles())
    }

    private fun lambdaParameter(file: VirtualFile): PsiElement =
        runReadAction {
            val lambda = requireNotNull(PsiTreeUtil.findChildOfType(psiOf(file), LuaFuncDef::class.java))
            requireNotNull(
                lambda.parList
                    ?.nameList
                    ?.nameRefList
                    ?.single(),
            )
        }

    private fun runRef(file: VirtualFile): LuaNameRef =
        PsiTreeUtil.findChildrenOfType(psiOf(file), LuaNameRef::class.java).first { it.text == "run" }
}
