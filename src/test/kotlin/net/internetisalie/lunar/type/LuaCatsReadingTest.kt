package net.internetisalie.lunar.type

import com.intellij.openapi.application.runReadAction
import com.intellij.psi.PsiFile
import com.intellij.psi.util.PsiTreeUtil
import com.intellij.testFramework.fixtures.BasePlatformTestCase
import net.internetisalie.lunar.lang.psi.LuaLocalVarDecl
import net.internetisalie.lunar.lang.psi.types.LuaTypeManager
import net.internetisalie.lunar.lang.psi.types.LuaTypesSnapshot

/**
 * BUG-137 and BUG-138: LuaCATS blocks both engines read, checked through a cross-file read of the class. A
 * field's read type cannot tell BUG-138 apart (a `@type` local's `integer` field reads as `number` either way), so
 * its test reads the class member. The engine is whichever the switch selects, so the default run checks the
 * recursive one and `-PlinkedEngine` the linked one.
 */
class LuaCatsReadingTest : BasePlatformTestCase() {
    /** The type name of [variable], declared in [file] by `local <variable> = ...`. */
    private fun localTypeName(
        file: PsiFile,
        variable: String,
    ): String =
        runReadAction {
            val name =
                PsiTreeUtil
                    .findChildrenOfType(file, LuaLocalVarDecl::class.java)
                    .first { it.text.startsWith("local $variable ") }
                    .attNameList
                    .first()
                    .nameRef
            val snapshot = LuaTypesSnapshot.forFile(file)
            snapshot.graphTypeToLuaType(snapshot.getValueType(name)).name
        }

    fun testFieldPackageDeclaresTheFieldAfterTheKeyword() {
        myFixture.addFileToProject(
            "pkg.lua",
            "---@class Inst\n---@field package _f number\n---@field g number\nlocal M = {}\nreturn M\n",
        )
        val use = myFixture.addFileToProject("use.lua", "local M = require(\"pkg\")\nlocal f = M._f\n")
        assertEquals("number", localTypeName(use, "f"))
    }

    fun testBlockAfterAPlainCommentDeclaresItsFields() {
        myFixture.addFileToProject(
            "al3.lua",
            "-- a plain comment\n--- @class CTrig\n--- @field id integer\n\n--- @type CTrig\n" +
                "local trigger = { id = -1 }\nfunction trigger.go() end\nreturn trigger\n",
        )
        val use = myFixture.addFileToProject("use.lua", "local t = require(\"al3\")\n")
        val id = runReadAction { LuaTypeManager.getInstance(project).resolveType("CTrig", use)?.resolveMember("id") }
        assertEquals("integer", id?.type?.name)
    }
}
