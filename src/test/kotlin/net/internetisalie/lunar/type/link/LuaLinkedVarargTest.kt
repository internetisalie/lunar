package net.internetisalie.lunar.type.link

import com.intellij.openapi.application.runReadAction

/** BUG-142: under the linked engine a function's `...` reaches its summary, so a call may pass extra arguments. */
class LuaLinkedVarargTest : LuaLinkedTestCase() {
    fun testVarargAcceptsTrailingArgumentsCrossFile() {
        add("lib.lua", "local M = {}", "---@param a number", "function M.f(a, ...) end", "return M")
        val use = add("use.lua", "local M = require(\"lib\")", "M.f(1, 2, 3)")

        val errors = runReadAction { read(use).getErrors().map { it.message } }

        assertFalse(errors.toString(), errors.any { it.startsWith("Too many arguments") })
    }

    fun testFixedArityStillReportsTooManyCrossFile() {
        add("lib.lua", "local M = {}", "---@param a number", "function M.f(a) end", "return M")
        val use = add("use.lua", "local M = require(\"lib\")", "M.f(1, 2, 3)")

        val errors = runReadAction { read(use).getErrors().map { it.message } }

        assertTrue(errors.toString(), errors.any { it.startsWith("Too many arguments") })
    }
}
