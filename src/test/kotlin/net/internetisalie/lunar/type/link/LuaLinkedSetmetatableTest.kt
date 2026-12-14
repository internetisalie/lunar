package net.internetisalie.lunar.type.link

import com.intellij.openapi.application.runReadAction
import net.internetisalie.lunar.lang.psi.types.LuaFunctionType
import net.internetisalie.lunar.lang.psi.types.LuaLinkedTypes
import net.internetisalie.lunar.lang.psi.types.LuaPrimitiveType
import net.internetisalie.lunar.lang.psi.types.LuaTableLiteralType

/** BUG-143: under the switch, `setmetatable(t, mt)` is `t`, not the library stub's declared `table`. */
class LuaLinkedSetmetatableTest : LuaLinkedTestCase() {
    fun testReturnedSetmetatableExportsFirstArgument() {
        val t =
            add(
                "t.lua",
                "local T = { mt = {} }",
                "function T.new() return 1 end",
                "function T.mt.__call(_, x) return T.new() end",
                "return setmetatable(T, T.mt)",
            )
        val use = add("use.lua", "local T = require(\"t\")", "local a = T.new()", "local b = T(1)")
        val export = runReadAction { LuaLinkedTypes.moduleType("t", psiOf(t)) }
        assertInstanceOf(export, LuaTableLiteralType::class.java)
        val new = runReadAction { export.resolveMember("new") }
        assertInstanceOf(new?.type, LuaFunctionType::class.java)
        assertSame(LuaPrimitiveType.NUMBER, localType(read(use), use, "a"))
    }
}
