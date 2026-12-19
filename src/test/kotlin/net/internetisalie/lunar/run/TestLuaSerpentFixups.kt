package net.internetisalie.lunar.run

import com.intellij.openapi.application.ApplicationManager
import net.internetisalie.lunar.BaseDocumentTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertSame
import kotlin.test.assertTrue

/**
 * BUG-159: values are read the way serpent writes them, including the trailing `_[...] = _`
 * fixups for shared and self references and the `1/0`, `-1/0`, `0/0` special numbers.
 *
 * `stack-loom-desktop-line9.txt` is a STACK reply recorded from a live MobDebug session with
 * loom-desktop (golua, Lua 5.5), byte for byte after `200 OK `. The inline chunks are what the
 * serpent 0.302 bundled in `src/main/lua/mobdebug/init.lua` emits with STACK's options.
 */
class TestLuaSerpentFixups : BaseDocumentTest() {
    private fun recordedStack(): LuaRemoteStack {
        val text =
            checkNotNull(javaClass.getResourceAsStream("/debug/mobdebug/stack-loom-desktop-line9.txt"))
                .bufferedReader()
                .readText()
        return ApplicationManager.getApplication().runReadAction<LuaRemoteStack> {
            LuaRemoteStack.create(myFixture.project, text.trimEnd('\n'))
        }
    }

    private fun parse(chunk: String): LuaTable =
        ApplicationManager.getApplication().runReadAction<LuaTable> {
            LuaDebugValueParser.parseChunk(myFixture.project, chunk)
        }

    private fun LuaRemoteStack.upvalue(
        frame: Int,
        name: String,
    ): LuaValue = assertNotNull(entries[frame].upvalues.getVariable(name)).value

    private fun LuaValue.field(name: String): LuaValue = assertNotNull(tableValue?.getByName(name)).second

    /** The second frame's `_ENV` is serpent's `nil` placeholder until the trailing fixup shares the first frame's. */
    @Test
    fun testSharedReferenceFixupIsApplied() {
        val stack = recordedStack()

        val mainEnv = stack.upvalue(1, "_ENV")

        assertEquals(LuaValueKind.Table, mainEnv.kind)
        assertSame(stack.upvalue(0, "_ENV").tableValue, mainEnv.tableValue)
    }

    /** `_ENV._G = _ENV` is a self reference, written as a fixup after the body. */
    @Test
    fun testSelfReferenceFixupIsApplied() {
        val env = recordedStack().upvalue(0, "_ENV")

        assertSame(env.tableValue, env.field("_G").tableValue)
    }

    /** `math.huge` is written `1/0 --[[math.huge]]` and shows as Lua prints it. */
    @Test
    fun testMathHugeIsInfinity() {
        val huge = recordedStack().upvalue(0, "_ENV").field("math").field("huge")

        assertEquals(Double.POSITIVE_INFINITY, huge.numberValue)
        assertEquals("inf", huge.toDisplayString())
    }

    @Test
    fun testNegativeInfinityAndNaN() {
        val table = parse("do local _={h=1/0 --[[math.huge]],z=0/0,n=-1/0 --[[-math.huge]]};return _;end")

        val negative = assertNotNull(table.getByName("n")).second
        val nan = assertNotNull(table.getByName("z")).second
        assertEquals(Double.NEGATIVE_INFINITY, negative.numberValue)
        assertEquals("-inf", negative.toDisplayString())
        assertTrue(nan.numberValue?.isNaN() == true)
        assertEquals("nan", nan.toDisplayString())
    }

    @Test
    fun testStockSerpentSelfReference() {
        val table = parse("do local _={{me=nil}};local __={};_[1].me=_[1];return _;end")

        val element = table.indexed[0]
        assertSame(element.tableValue, element.field("me").tableValue)
    }

    @Test
    fun testStockSerpentSharedReference() {
        val table = parse("do local _={{a={k=1}},{b=nil}};local __={};_[2].b=_[1].a;return _;end")

        assertSame(table.indexed[0].field("a").tableValue, table.indexed[1].field("b").tableValue)
    }

    /** A fixup whose target does not exist is skipped, and the rest still apply. */
    @Test
    fun testUnresolvableFixupIsSkipped() {
        val table = parse("do local _={{a={k=1}},{b=nil}};local __={};_[3].x.y=_[1].a;_[2].b=_[1].a;return _;end")

        assertEquals(LuaValueKind.Table, table.indexed[1].field("b").kind)
    }
}
