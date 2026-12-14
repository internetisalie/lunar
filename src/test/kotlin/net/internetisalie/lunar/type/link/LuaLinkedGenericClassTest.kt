package net.internetisalie.lunar.type.link

import com.intellij.openapi.application.runReadAction
import com.intellij.psi.PsiElement
import net.internetisalie.lunar.lang.psi.types.LuaClassType
import net.internetisalie.lunar.lang.psi.types.LuaFunctionType
import net.internetisalie.lunar.lang.psi.types.LuaGenericType
import net.internetisalie.lunar.lang.psi.types.LuaLinkedTypes
import net.internetisalie.lunar.lang.psi.types.LuaParameterizedType
import net.internetisalie.lunar.lang.psi.types.LuaType
import net.internetisalie.lunar.lang.psi.types.LuaTypesSnapshot

/**
 * BUG-144: fallo's `Result<T, E>` shape, a generic class whose methods take and return its instantiations. Under
 * the linked engine its own file's check did several times the switch-off engine's work, and fallo's timed out.
 */
class LuaLinkedGenericClassTest : LuaLinkedTestCase() {
    fun testGenericClassFileChecksWithinTheBound() {
        val file = add("result.lua", *resultModule(METHODS))

        val attempts = (read(file) as LuaTypesSnapshot).pairAttemptCount()

        assertTrue("$attempts pair attempts", attempts <= MAX_PAIR_ATTEMPTS)
    }

    fun testMethodSignatureKeepsTheClassArgumentsGeneric() {
        val file = add("result.lua", *resultModule(1))
        val result = runReadAction { LuaLinkedTypes.classType("Result", psiOf(file)) } as LuaClassType
        val step = requireNotNull(result.localMembers["step1"]).type as LuaFunctionType

        val returned = step.returnType as LuaParameterizedType
        assertEquals(listOf("U", "E"), returned.arguments.map { (it as LuaGenericType).name })
    }

    fun testOneBuildResolvesAClassToOneInstance() {
        val file = add("result.lua", *resultModule(1))
        val context = psiOf(file)
        val outside = resultAroundAMiss(context, "NoSuchClass")
        assertFalse("a door miss publishes a state with an empty cache", outside.first === outside.second)

        val (first, second) = LuaLinkedTypes.withinBuild { resultAroundAMiss(context, "NoOtherClass") }

        assertSame(first, second)
    }

    /** `Result` read before and after a first door miss for [undeclared], a name no file declares. */
    private fun resultAroundAMiss(
        context: PsiElement,
        undeclared: String,
    ): Pair<LuaType?, LuaType?> =
        runReadAction {
            val first = LuaLinkedTypes.classType("Result", context)
            LuaLinkedTypes.classType(undeclared, context)
            first to LuaLinkedTypes.classType("Result", context)
        }

    private fun resultModule(methods: Int): Array<String> =
        (RESULT_HEADER + (1..methods).flatMap { step(it) } + listOf("return Result")).toTypedArray()

    private fun step(index: Int): List<String> =
        listOf(
            "---@generic T, E: string|table, U",
            "---@param self Result<T, E>",
            "---@param fn fun(value: T): Result<U, E>",
            "---@return Result<U, E>",
            "function Result.step$index(self, fn)",
            "   if type(self.value) == \"nil\" then error(tostring(self.error)) end",
            "   if self.ok then return fn(self.value) end",
            "   return Result.err(self.error)",
            "end",
        )

    private companion object {
        const val METHODS = 8

        /**
         * About twice the switch-off engine's 51 725 at [METHODS]. A bound, not a comparison: under `-PlinkedEngine`
         * the system property pins the switch on, since the registry drops a `false` override equal to its default.
         */
        const val MAX_PAIR_ATTEMPTS = 100_000L

        val RESULT_HEADER =
            listOf(
                "---@generic T, E: string|table",
                "---@class Result<T, E>",
                "---@field ok boolean",
                "---@field value T",
                "---@field error E",
                "local Result = {}",
                "local mt = { __index = Result }",
                "---@generic T, E: string|table",
                "---@param value T",
                "---@return Result<T, E>",
                "function Result.ok(value)",
                "   local t = setmetatable({}, mt)",
                "   rawset(t, \"ok\", true)",
                "   rawset(t, \"value\", value)",
                "   return t",
                "end",
                "---@generic T, E: string|table",
                "---@param error E",
                "---@return Result<T, E>",
                "function Result.err(error)",
                "   local t = setmetatable({}, mt)",
                "   rawset(t, \"error\", error)",
                "   return t",
                "end",
            )
    }
}
