package net.internetisalie.lunar.type.link

import junit.framework.TestCase
import net.internetisalie.lunar.lang.psi.types.link.LuaGenericEnv
import net.internetisalie.lunar.lang.psi.types.link.LuaLinkAtom
import net.internetisalie.lunar.lang.psi.types.link.LuaLinkValue
import net.internetisalie.lunar.lang.psi.types.link.LuaNodeRef
import net.internetisalie.lunar.lang.psi.types.link.NodeKind
import net.internetisalie.lunar.lang.psi.types.link.bounded

/** TYPE-25-02 phase 1: atoms, values and environments (design §3.3 Atoms). */
class LuaLinkValueTest : TestCase() {
    private val number = LuaLinkAtom.Prim("number")
    private val string = LuaLinkAtom.Prim("string")

    fun testValueIsSortedAndDistinct() {
        val value = LuaLinkValue.of(listOf(string, number, LuaLinkAtom.Prim("number")))

        assertEquals("{0:number|0:string}", value.key())
        assertEquals(LuaLinkValue.of(listOf(number, string)), value)
        assertEquals(value, LuaLinkValue.of(string).union(LuaLinkValue.of(number)))
    }

    fun testEmptyUnion() {
        assertTrue(LuaLinkValue.EMPTY.isEmpty())
        assertEquals(LuaLinkValue.of(number), LuaLinkValue.EMPTY.union(LuaLinkValue.of(number)))
        assertEquals(LuaLinkValue.EMPTY, LuaLinkValue.of(emptyList()))
    }

    fun testAtomKeysOrderByKind() {
        val node = LuaLinkAtom.Node(LuaNodeRef(7, NodeKind.FUNCTION, 2), LuaGenericEnv.EMPTY)
        val box = LuaLinkAtom.Class("Box", listOf(LuaLinkValue.of(string)))
        val unknown = LuaLinkAtom.Unknown("generic")

        assertEquals("1:0000000007:F:2", node.key)
        assertEquals("2:Box<{0:string}>", box.key)
        assertEquals(listOf(number, node, box, unknown), LuaLinkValue.of(listOf(unknown, box, node, number)).atoms)
    }

    fun testEnvJoinsAndKeysNodes() {
        val env =
            LuaGenericEnv.EMPTY.plus(mapOf("T" to LuaLinkValue.of(number))).plus(
                mapOf(
                    "T" to LuaLinkValue.of(string),
                ),
            )
        val node = LuaLinkAtom.Node(LuaNodeRef(1, NodeKind.TABLE, 0), env)

        assertEquals(LuaLinkValue.of(listOf(number, string)), env["T"])
        assertNull(env["U"])
        assertEquals("1:0000000001:T:0[T={0:number|0:string}]", node.key)
        assertEquals(1, node.depth)
    }

    fun testDepthIsBounded() {
        val depth3 = nest(3)
        val depth4 = nest(4)

        assertEquals(3, depth3.depth)
        assertSame(depth3, bounded(depth3))
        assertEquals(LuaLinkAtom.Unknown("generic-depth"), bounded(depth4))
    }

    private fun nest(levels: Int): LuaLinkAtom =
        (1..levels).fold<Int, LuaLinkAtom>(
            number,
        ) { inner, _ -> LuaLinkAtom.Class("Box", listOf(LuaLinkValue.of(inner))) }
}
