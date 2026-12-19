package net.internetisalie.lunar.type.link

import com.intellij.openapi.application.runReadAction
import com.intellij.psi.PsiElement
import net.internetisalie.lunar.lang.psi.LuaFuncNameMethod
import net.internetisalie.lunar.lang.psi.types.LuaArrayType
import net.internetisalie.lunar.lang.psi.types.LuaClassType
import net.internetisalie.lunar.lang.psi.types.LuaFunctionType
import net.internetisalie.lunar.lang.psi.types.LuaGenericType
import net.internetisalie.lunar.lang.psi.types.LuaLinkedTypes
import net.internetisalie.lunar.lang.psi.types.LuaType
import net.internetisalie.lunar.luacats.lang.psi.LuaCatsFieldTag

/** BUG-150 and BUG-151: what the linked conversion carries of a member's source and of a generic's detail. */
class LuaLinkedConversionDetailTest : LuaLinkedTestCase() {
    private fun context(): PsiElement = psiOf(add("ctx.lua", "local x = 1"))

    private fun classNamed(name: String): LuaClassType {
        val context = context()
        return runReadAction { LuaLinkedTypes.classType(name, context) } as LuaClassType
    }

    private fun globalNamed(name: String): LuaType? {
        val context = context()
        return runReadAction { LuaLinkedTypes.globalType(name, context) }
    }

    /** BUG-150: a `@field` member's source is its tag, as Quick Documentation needs. */
    fun testAFieldMemberSourceIsItsTag() {
        add("lib.lua", "---@class Cfg", "--- The save directory.", "---@field identity string", "Cfg = {}")
        val cfg = classNamed("Cfg")
        val source = runReadAction { cfg.resolveMember("identity")?.sourceElement }
        assertTrue("source was $source", source is LuaCatsFieldTag)
        assertEquals("identity", runReadAction { (source as LuaCatsFieldTag).fieldDescriptor.argName?.text })
    }

    /** BUG-150: a method member read through its global lies inside its `LuaFuncName`. */
    fun testAMethodMemberOfAGlobalIsItsName() {
        add("defs.lua", "---@class Box", "Box = {}", "---@param s string", "function Box:m(s) end")
        val box = globalNamed("Box")
        val source = runReadAction { box?.resolveMember("m")?.sourceElement }
        assertTrue("source was $source", source is LuaFuncNameMethod)
    }

    /** BUG-151: a `---@generic T : string` parameter keeps its bound. */
    fun testAGenericParameterKeepsItsBound() {
        add("lib.lua", "---@generic T : string", "---@param p T", "---@return T", "function sf(p) end")
        val function = globalNamed("sf") as LuaFunctionType
        val parameter = function.params.single().type as LuaGenericType
        assertEquals("string", parameter.bound?.name)
        val typeParameter = function.typeParameters.single()
        assertEquals("string", typeParameter.bound?.name)
    }

    /** BUG-151: `T[]` keeps `T`. */
    fun testAnArrayOfAGenericKeepsTheGeneric() {
        add("lib.lua", "---@generic T", "---@param xs T[]", "---@return T", "function first(xs) end")
        val function = globalNamed("first") as LuaFunctionType
        val array = function.params.single().type as LuaArrayType
        assertEquals("T", (array.elementType as? LuaGenericType)?.name)
    }

    /** BUG-151: a parameterized base keeps its arguments, a class generic among them. */
    fun testAParameterizedBaseKeepsItsArguments() {
        add("box.lua", "---@class Box2<T, U>", "---@field a T", "local Box2 = {}", "return Box2")
        add("sub.lua", "---@class Sub2<X> : Box2<X, string>", "local Sub2 = {}", "return Sub2")
        val sub = classNamed("Sub2")
        assertEquals(listOf("Box2<X, string>"), sub.superTypes.map { it.name })
    }
}
