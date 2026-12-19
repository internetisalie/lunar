package net.internetisalie.lunar.lang.psi.types.link

import com.intellij.openapi.progress.ProgressManager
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

    /** Design §3.7, Class shape: class [name]'s bases after the Cycle cut, its generics and its alias target. */
    internal fun classShape(name: String): LuaLinkedClassShape {
        val parts = eval.members.classParts(name)
        val bases = cut(name, basesOf(name, parts))
        return LuaLinkedClassShape(bases, genericsOf(name, parts), aliasOf(name))
    }

    /** The bases bullet of design §3.7's Class shape, before the cut. */
    private fun uncutBases(name: String): List<String> = basesOf(name, eval.members.classParts(name))

    /** Each part's base names, first-seen, without duplicates or [name] itself. */
    private fun basesOf(
        name: String,
        parts: List<Pair<LuaLinkFile, LuaSymTable>>,
    ): List<String> {
        val names = LinkedHashSet<String>()
        parts.forEach { (file, table) ->
            table.bases.forEach { base ->
                readOut(eval.eval(file, base, LuaGenericEnv.EMPTY)).atoms.forEach { names += baseNames(it) }
            }
        }
        names -= name
        return names.toList()
    }

    private fun baseNames(atom: LuaLinkAtom): List<String> =
        when {
            atom is LuaLinkAtom.Class -> listOf(atom.name)
            atom is LuaLinkAtom.Node && atom.ref.kind == NodeKind.TABLE -> names(atom)
            else -> emptyList()
        }

    /** Design §3.7's Cycle cut: drops each base `b < name` that reaches [name]; uncut bases computed once per call. */
    private fun cut(
        name: String,
        bases: List<String>,
    ): List<String> {
        val memo = HashMap<String, List<String>>()
        return bases.filterNot { it < name && reaches(it, name, memo) }
    }

    /** Whether [to] is reachable from [from] over uncut bases: a breadth-first walk with a visited set. */
    private fun reaches(
        from: String,
        to: String,
        memo: MutableMap<String, List<String>>,
    ): Boolean {
        val visited = hashSetOf(from)
        val queue = ArrayDeque(listOf(from))
        while (queue.isNotEmpty()) {
            ProgressManager.checkCanceled()
            val next = queue.removeFirst()
            for (base in memo.getOrPut(next) { uncutBases(next) }) {
                if (base == to) return true
                if (visited.add(base)) queue.addLast(base)
            }
        }
        return false
    }

    private fun genericsOf(
        name: String,
        parts: List<Pair<LuaLinkFile, LuaSymTable>>,
    ): LuaLinkedGenerics {
        val names =
            parts.firstNotNullOfOrNull { (file, _) ->
                file.summary.classGenerics[name]?.takeIf { it.isNotEmpty() }
            }
        val fields = sortedMapOf<String, String>()
        val scope = classScope(name)
        parts.forEach { (_, table) ->
            table.fields.forEach { (field, term) ->
                if (term is LuaSymType.Generic && term.scope == scope) fields.putIfAbsent(field, term.name)
            }
        }
        return LuaLinkedGenerics(names.orEmpty(), fields)
    }

    /**
     * R6's pre-filter as `classRef` runs it: an ALIAS read recorded for every owner of `c:<name>`, so an alias added
     * to an owner bumps the watch; then the first owner holding the alias evaluates the class reference.
     */
    private fun aliasOf(name: String): LuaLinkValue? {
        val owners = eval.inputs.files.owners("c:$name")
        owners.forEach { eval.recordNamed(LuaLinkEntryKind.ALIAS, it, name) }
        val holder =
            owners.mapNotNull { eval.cells.summaryOf(it) }.firstOrNull { name in it.summary.aliases } ?: return null
        return readOut(eval.eval(holder, LuaSymType.ClassRef(name, emptyList()), LuaGenericEnv.EMPTY))
    }

    internal fun evalTerm(
        file: LuaLinkFile,
        term: LuaSymType,
    ): LuaLinkValue = eval.eval(file, term, LuaGenericEnv.EMPTY)

    /** The class's parts (design §3.7, Class shape), for converting its members' sources and its bases' arguments. */
    internal fun classParts(name: String): List<Pair<LuaLinkFile, LuaSymTable>> = eval.members.classParts(name)

    /** [term] of [site]'s file evaluated under [site]'s env, read out. */
    internal fun evalIn(
        site: LuaLinkSite,
        term: LuaSymType,
    ): LuaLinkValue = readOut(eval.eval(site.file, term, site.env))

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
