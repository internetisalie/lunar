package net.internetisalie.lunar.lang.psi.types.link

import java.util.SortedMap
import java.util.SortedSet

/**
 * Reads a session's linked cells: members, calls and member names of a linked value. [member], [call],
 * [classMembers] and [evalAt] are read-out sites (design §3.3, Read-out absorption).
 */
class LuaLinkReader internal constructor(
    private val eval: LuaLinkEval,
) {
    /** The union of R3 over the value's table nodes and classes. */
    fun member(
        value: LuaLinkValue,
        name: String,
    ): LuaLinkValue =
        readOut(LuaLinkEval.union(value.atoms.filter { isTableLike(it) }.map { eval.members.member(it, name) }))

    /** The union of R4 over every atom of [value], with no arguments; empty past a function's returns. */
    fun call(
        value: LuaLinkValue,
        slot: Int,
    ): LuaLinkValue = readOut(LuaLinkEval.union(value.atoms.map { eval.calls.call(it, slot, LuaCallArgs.NONE) }))

    /** Every member name of the value's table nodes and classes. */
    fun memberNames(value: LuaLinkValue): SortedSet<String> {
        val names = sortedSetOf<String>()
        value.atoms.filter { isTableLike(it) }.forEach { names += eval.members.memberNames(it, HashSet()) }
        return names
    }

    /** R4's `names(t)` of a table node. */
    fun names(node: LuaLinkAtom.Node): List<String> = eval.members.names(node, HashSet())

    internal fun global(name: String): LuaLinkValue = eval.global(name)

    internal fun classMembers(name: String): SortedMap<String, LuaLinkValue> {
        val atom = LuaLinkAtom.Class(name, emptyList())
        return eval.members
            .memberNames(
                atom,
                HashSet(),
            ).associateWithTo(sortedMapOf()) { readOut(eval.members.member(atom, it)) }
    }

    internal fun evalTerm(
        file: LuaLinkFile,
        term: LuaSymType,
    ): LuaLinkValue = eval.eval(file, term, LuaGenericEnv.EMPTY)

    /** A node's file, and its terms evaluated under the node's env, for rendering. */
    internal fun fileOf(ref: LuaNodeRef): LuaLinkFile? = eval.fileOf(ref)

    internal fun evalAt(
        node: LuaLinkAtom.Node,
        term: LuaSymType,
    ): LuaLinkValue = eval.fileOf(node.ref)?.let { readOut(eval.eval(it, term, node.env)) } ?: LuaLinkValue.EMPTY

    /** [value] as it leaves the linker (design §3.3, Read-out absorption). */
    internal fun readOut(value: LuaLinkValue): LuaLinkValue = eval.readOutOf(value)

    private fun isTableLike(atom: LuaLinkAtom): Boolean =
        (atom is LuaLinkAtom.Node && atom.ref.kind == NodeKind.TABLE) || atom is LuaLinkAtom.Class
}
