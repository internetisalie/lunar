package net.internetisalie.lunar.analysis

import com.intellij.openapi.application.runReadAction
import com.intellij.psi.PsiFile
import com.intellij.psi.util.PsiTreeUtil
import com.intellij.testFramework.fixtures.BasePlatformTestCase
import net.internetisalie.lunar.lang.psi.LuaNameRef
import net.internetisalie.lunar.lang.psi.types.ErrorSeverity
import net.internetisalie.lunar.lang.psi.types.LuaTypesSnapshot

/**
 * BUG-146: a local hosting a `@class` is the class. An initializer that is not a table constructor is checked
 * against the class and adds no union arm to the local, as LuaLS reads it (`script/vm/compiler.lua`,
 * `compileLocal`); a table constructor still is the class's table.
 */
class LuaClassHostLocalTest : BasePlatformTestCase() {
    private fun configure(vararg lines: String): PsiFile = myFixture.configureByText("t.lua", lines.joinToString("\n"))

    private fun messages(file: PsiFile): List<String> =
        runReadAction {
            LuaTypesSnapshot
                .forFile(file)
                .getErrors()
                .filter { it.severity != ErrorSeverity.HYPOTHESIS }
                .map { it.message }
        }

    /** The type of the last name `name` in [file]. */
    private fun typeOf(
        file: PsiFile,
        name: String,
    ): String =
        runReadAction {
            val ref = PsiTreeUtil.findChildrenOfType(file, LuaNameRef::class.java).last { it.text == name }
            LuaTypesSnapshot.forFile(file).getValueType(ref).displayName()
        }

    private val baseAndSubclass =
        arrayOf("---@class A", "local a = {}", "---@class B: A", "local b = a")

    fun testASelfReturningMethodOfABaseValueHostIsNotReported() {
        val file = configure(*baseAndSubclass, "---@return B", "function b:m() return self end")
        assertEquals(emptyList<String>(), messages(file))
    }

    fun testABaseValueHostIsTheClass() {
        val file = configure(*baseAndSubclass, "local c = b")
        assertEquals("B", typeOf(file, "c"))
    }

    fun testABaseCallHostIsTheClass() {
        val file =
            configure(
                "---@class A",
                "---@type fun(): A",
                "local make",
                "---@class B: A",
                "local b = make()",
                "---@return B",
                "function b:m() return self end",
            )
        assertEquals(emptyList<String>(), messages(file))
    }

    fun testATableConstructorHostKeepsItsFields() {
        val file = configure("---@class M", "local M = { a = 1 }", "local v = M.a")
        assertEquals("number", typeOf(file, "v"))
    }

    fun testAFieldWrittenOnABaseValueHostIsRead() {
        val file = configure(*baseAndSubclass, "b.x = 1", "local v = b.x")
        assertEquals("number", typeOf(file, "v"))
        assertEquals(emptyList<String>(), messages(file))
    }

    /** BUG-165: the host's table is the class (BUG-558), not an instance, wherever it flows. */
    fun testTheHostTableWrittenToADeclaredFieldOfItsClassIsNotAnInstance() {
        val file = configure("---@class A", "---@field f A", "local a = {}", "a.f = a")
        assertEquals(emptyList<String>(), messages(file))
    }

    fun testAnInstanceTableOfTheClassStillNeedsItsFields() {
        val file = configure("---@class A", "---@field f A", "local a = {}", "---@type A", "local o = {}")
        assertEquals(listOf("Missing required field 'f'"), messages(file))
    }
}
