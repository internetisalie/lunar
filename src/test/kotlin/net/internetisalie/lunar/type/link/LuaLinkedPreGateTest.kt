package net.internetisalie.lunar.type.link

import com.intellij.openapi.application.runReadAction
import com.intellij.openapi.util.registry.Registry
import com.intellij.openapi.vfs.VirtualFile
import com.intellij.psi.PsiDocumentManager
import com.intellij.psi.util.PsiTreeUtil
import net.internetisalie.lunar.lang.psi.LuaLocalVarDecl
import net.internetisalie.lunar.lang.psi.types.ErrorSeverity
import net.internetisalie.lunar.lang.psi.types.LuaLinkedTypes
import net.internetisalie.lunar.lang.psi.types.LuaType
import net.internetisalie.lunar.lang.psi.types.LuaTypeEngineSwitch
import net.internetisalie.lunar.lang.psi.types.LuaTypeReference

/** TYPE-25-06 Phase 1: the pre-gate fixes S-1 to S-4, each read through a cross-file callee or class. */
class LuaLinkedPreGateTest : LuaLinkedTestCase() {
    /** [file]'s reported findings (hypotheses are not reports) as `L<line> SEVERITY:message`, lines 1-based. */
    private fun findings(file: VirtualFile): List<String> =
        runReadAction {
            val document = requireNotNull(PsiDocumentManager.getInstance(project).getDocument(psiOf(file)))
            read(file)
                .getErrors()
                .filter { it.severity != ErrorSeverity.HYPOTHESIS }
                .map { "L${document.getLineNumber(it.element.textRange.startOffset) + 1} ${it.severity}:${it.message}" }
                .distinct()
        }

    private fun messages(file: VirtualFile): List<String> = findings(file).map { it.substringAfter(' ') }

    private fun assertNoneContains(
        file: VirtualFile,
        vararg fragments: String,
    ) {
        val found = messages(file)
        fragments.forEach { fragment -> assertTrue("$fragment in $found", found.none { fragment in it }) }
    }

    private fun optionalCallee(paramTag: String): VirtualFile {
        add("lib.lua", "local M = {}", paramTag, "function M.g(t) end", "return M")
        return add("use.lua", "local M = require(\"lib\")", "M.g(nil)", "M.g()")
    }

    fun testOptionalParamMarkerLetsACrossFileCallOmitIt() {
        val use = optionalCallee("---@param t? table")
        assertNoneContains(use, "Too few arguments", "nil value is not assignable")
    }

    fun testNilArmParamLetsACrossFileCallOmitIt() {
        val use = optionalCallee("---@param t table|nil")
        assertNoneContains(use, "Too few arguments")
    }

    fun testOptionalFunFieldArgumentMayBeOmitted() {
        add("lib.lua", "---@class O", "---@field cb fun(a: number, b?: string)", "local O = {}", "return O")
        val use = add("use.lua", "---@type O", "local o", "o.cb(1)")
        assertNoneContains(use, "Too few arguments")
    }

    /** BUG-146: a `@class` host built by another file's factory is the class, not the factory's class with it. */
    fun testAClassHostBuiltByACrossFileFactoryIsTheClass() {
        add(
            "component.lua",
            "---@class Component",
            "local C = {}",
            "---@param name string|nil",
            "---@return Component",
            "function C.create(name) return {} end",
            "return C",
        )
        val main =
            add(
                "main.lua",
                "local component = require(\"component\")",
                "---@class Progress: Component",
                "local M = component.create(\"p\")",
                "---@return Progress",
                "function M:fill() return self end",
            )
        assertNoneContains(main, "is not assignable to Progress")
    }

    /** BUG-165: `a.__index = a` writes the class's own table into a field the linked engine types as the class. */
    fun testAClassHostTableWrittenToItsOwnFieldIsNotAnInstance() {
        val file = add("a.lua", "---@class A", "local a = {}", "a.__index = a")
        assertEquals(emptyList<String>(), findings(file))
    }

    fun testRequiredParamStillCountsCrossFile() {
        val use = optionalCallee("---@param t table")
        val found = messages(use)
        assertTrue(found.toString(), "WARNING:Too few arguments: expected at least 1, got 0" in found)
    }

    private fun fieldOfC(vararg cFiles: Pair<String, List<String>>): LuaType {
        cFiles.forEach { (path, lines) -> add(path, *lines.toTypedArray()) }
        val use = add("use.lua", "local C = require(\"c\")", "---@type C", "local o", "local x = o.n")
        return localType(read(use), use, "x")
    }

    fun testADeclaredFieldIsNotWidenedByASelfWrite() {
        val c =
            listOf(
                "---@class C",
                "---@field n number",
                "local C = {}",
                "---@param s string",
                "function C:set(s) self.n = s end",
                "return C",
            )
        assertEquals("number", fieldOfC("c.lua" to c).name)
    }

    fun testADeclaredFieldOutranksAMethodPartInAnotherFile() {
        val c = listOf("---@class C", "---@field n number", "local C = {}", "return C")
        val w = listOf("---@class C", "function C:set2() self.n = \"s\" end")
        assertEquals("number", fieldOfC("c.lua" to c, "w.lua" to w).name)
    }

    fun testATypedFieldWriteDeclaresTheField() {
        val m = add("m.lua", "---@class A", "local m", "---@type integer", "m.x = 1", "m.x = true")
        val type = requireNotNull(runReadAction { LuaLinkedTypes.classType("A", psiOf(m)) })
        val x = requireNotNull(runReadAction { type.resolveMember("x") }) { "no member x in $type" }
        assertEquals("integer", x.type.name)
        assertEquals(setOf("L5"), findings(m).map { it.substringBefore(' ') }.toSet())
    }

    fun testADeclaredFunFieldIsNotJoinedWithItsDefinition() {
        val q =
            add(
                "q.lua",
                "---@class Q",
                "---@field id integer",
                "---@field new fun(a: integer): Q",
                "",
                "---@type Q",
                "local q = {}",
                "function q.new(a) return q end",
                "return q",
            )
        assertEquals(listOf("Missing required field 'id'"), messages(q).map { it.substringAfter(':') })
    }

    fun testAnOverloadedCalleeIsNotCountedCrossFile() {
        add("d.lua", "---@param s string", "---@overload fun(n: number, m: number)", "function over(s) end")
        val caller = add("caller.lua", "over()")
        assertNoneContains(caller, "WARNING:Too few arguments")
    }

    /** The leading statement matters: a `---@type` on a file's first line is not applied to `g` (probed). */
    fun testAFunTypedGlobalIsNotCountedUnderEitherEngine() {
        add("lib.lua", "local _ = 0", "---@type fun(a: number)", "g = function(a) end")
        val main = add("main.lua", "g()", "g(1, 2)")
        Registry.get(LuaTypeEngineSwitch.KEY).setValue(false, testRootDisposable)
        assertNoneContains(main, "Too few arguments", "Too many arguments")
        Registry.get(LuaTypeEngineSwitch.KEY).setValue(true, testRootDisposable)
        assertNoneContains(main, "Too few arguments", "Too many arguments")
    }

    fun testBuiltinClassNamesConvertToClasses() {
        val file = add("b.lua", "---@type thread", "local a", "---@type userdata", "local b")
        assertEquals("thread", (declarationType(file, "a") as LuaTypeReference).name)
        assertEquals("userdata", (declarationType(file, "b") as LuaTypeReference).name)
    }

    private fun declarationType(
        file: VirtualFile,
        variable: String,
    ): LuaType? =
        runReadAction {
            val decl =
                PsiTreeUtil
                    .findChildrenOfType(psiOf(file), LuaLocalVarDecl::class.java)
                    .first { it.text.endsWith("local $variable") }
            LuaLinkedTypes.declarationType(decl.attNameList.first().nameRef)
        }
}
