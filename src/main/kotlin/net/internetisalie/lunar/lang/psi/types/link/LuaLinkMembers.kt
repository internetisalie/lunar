package net.internetisalie.lunar.lang.psi.types.link

import java.util.SortedSet

/** A table's bases as one of its file's rules reads them: the file, and the env its atom carries. */
internal data class LuaLinkSite(
    val file: LuaLinkFile,
    val env: LuaGenericEnv,
)

/**
 * R3, member lookup (design §3.3), with a recursion stack of `(atom key, member)`: a lookup already on
 * the stack is the empty value, and leaves the stack when it returns, so the stack is empty between
 * cells and between reader calls.
 */
internal class LuaLinkMembers(
    private val eval: LuaLinkEval,
) {
    private val stack = HashSet<String>()

    fun member(
        atom: LuaLinkAtom,
        name: String,
    ): LuaLinkValue {
        val guard = "${atom.key}\u0000$name"
        if (!stack.add(guard)) return LuaLinkValue.EMPTY
        try {
            return memberUncached(atom, name)
        } finally {
            stack -= guard
        }
    }

    private fun memberUncached(
        atom: LuaLinkAtom,
        name: String,
    ): LuaLinkValue =
        when {
            atom is LuaLinkAtom.Node && atom.ref.kind == NodeKind.TABLE -> tableMember(atom, name)
            atom is LuaLinkAtom.Class -> classMember(atom, name)
            atom is LuaLinkAtom.Prim && atom.kind == "string" -> member(LuaLinkAtom.Class("string", emptyList()), name)
            atom is LuaLinkAtom.Prim -> unknown("field-of-${atom.kind}")
            atom is LuaLinkAtom.Node -> unknown("field-of-function")
            else -> unknown("field-of-unknown")
        }

    private fun tableMember(
        atom: LuaLinkAtom.Node,
        name: String,
    ): LuaLinkValue {
        val file = eval.fileOf(atom.ref) ?: return LuaLinkValue.EMPTY
        val table = file.summary.tables.getOrNull(atom.ref.local) ?: return LuaLinkValue.EMPTY
        table.fields[name]?.let { return eval.eval(file, it, atom.env) }
        table.className?.let { return member(LuaLinkAtom.Class(it, emptyList()), name) }
        return viaBases(LuaLinkSite(file, atom.env), table.bases, name)
    }

    /** The join over [bases], one contribution per base: the union of the member over its atoms. */
    private fun viaBases(
        site: LuaLinkSite,
        bases: List<LuaSymType>,
        name: String,
    ): LuaLinkValue =
        eval.join(
            bases.map { base ->
                LuaLinkEval.union(eval.eval(site.file, base, site.env).atoms.map { member(it, name) })
            },
        )

    /**
     * The parts that hold the member, one contribution each, only the parts declaring it when any does (design §3.2
     * I4, I5); else the functions declared on the class's global name in files without its `@class` (BUG-163), which
     * the recursive engine's class door ranks above the declaring local's own writes; else every part's bases.
     */
    private fun classMember(
        atom: LuaLinkAtom.Class,
        name: String,
    ): LuaLinkValue {
        val parts = classParts(atom.name)
        val holding = parts.filter { (_, table) -> name in table.fields }
        val declared = holding.filter { (_, table) -> name in table.declaredFields }
        if (declared.isEmpty()) {
            val functions = eval.patches.classFunctions(atom.name, name)
            if (functions.atoms.isNotEmpty()) return functions
        }
        val own = declared.ifEmpty { holding }
        if (own.isNotEmpty()) {
            return eval.join(
                own.mapNotNull { (file, table) ->
                    table.fields[name]?.let { eval.eval(file, it, classEnv(file, atom)) }
                },
            )
        }
        return eval.join(
            parts.map { (file, table) ->
                viaBases(LuaLinkSite(file, classEnv(file, atom)), table.bases, name)
            },
        )
    }

    /** Every `classParts[name]` table of every owner of `c:<name>`, owners by URL; records CLASS and each part's STRUCT_TABLE. */
    fun classParts(name: String): List<Pair<LuaLinkFile, LuaSymTable>> =
        eval.inputs.files
            .owners("c:$name")
            .mapNotNull { eval.cells.summaryOf(it) }
            .flatMap { owner ->
                eval.recorder?.named(LuaLinkEntryKind.CLASS, owner.fileId, name)
                owner.summary.classParts[name]
                    .orEmpty()
                    .onEach { eval.recorder?.entry(LuaLinkEntryKind.STRUCT_TABLE, owner.fileId, it) }
                    .mapNotNull { owner.summary.tables.getOrNull(it) }
                    .map { owner to it }
            }

    /** The class's generics, declared in [file], bound to the atom's arguments. */
    private fun classEnv(
        file: LuaLinkFile,
        atom: LuaLinkAtom.Class,
    ): LuaGenericEnv {
        val names = file.summary.classGenerics[atom.name].orEmpty()
        if (names.isEmpty() || atom.args.isEmpty()) return LuaGenericEnv.EMPTY
        return LuaGenericEnv.EMPTY.plus(names.map { genericKey(it, classScope(atom.name)) }.zip(atom.args).toMap())
    }

    /** `names(t)` of R4: the table's class name, else the class names of its `nameFromBase` base. */
    fun names(
        atom: LuaLinkAtom.Node,
        seen: MutableSet<String>,
    ): List<String> {
        if (!seen.add(atom.key)) return emptyList()
        val file = eval.fileOf(atom.ref) ?: return emptyList()
        val table = file.summary.tables.getOrNull(atom.ref.local) ?: return emptyList()
        table.className?.let { return listOf(it) }
        val base = table.bases.getOrNull(table.nameFromBase) ?: return emptyList()
        return eval
            .eval(file, base, atom.env)
            .atoms
            .flatMap { baseNames(it, seen) }
            .distinct()
            .sorted()
    }

    private fun baseNames(
        atom: LuaLinkAtom,
        seen: MutableSet<String>,
    ): List<String> =
        when {
            atom is LuaLinkAtom.Class -> listOf(atom.name)
            atom is LuaLinkAtom.Node && atom.ref.kind == NodeKind.TABLE -> names(atom, seen)
            else -> emptyList()
        }

    /** Every member name a table node or class atom has, its own and its bases'. */
    fun memberNames(
        atom: LuaLinkAtom,
        seen: MutableSet<String>,
    ): SortedSet<String> {
        val names = sortedSetOf<String>()
        if (!seen.add(atom.key)) return names
        when {
            atom is LuaLinkAtom.Node && atom.ref.kind == NodeKind.TABLE -> names += tableMemberNames(atom, seen)
            atom is LuaLinkAtom.Class -> {
                classParts(atom.name).forEach { (file, table) ->
                    names += table.fields.keys
                    names += baseMemberNames(LuaLinkSite(file, classEnv(file, atom)), table.bases, seen)
                }
                names += eval.patches.classFunctionNames(atom.name)
            }
        }
        return names
    }

    private fun tableMemberNames(
        atom: LuaLinkAtom.Node,
        seen: MutableSet<String>,
    ): Set<String> {
        val file = eval.fileOf(atom.ref) ?: return emptySet()
        val table = file.summary.tables.getOrNull(atom.ref.local) ?: return emptySet()
        val inherited =
            table.className?.let { memberNames(LuaLinkAtom.Class(it, emptyList()), seen) }
                ?: baseMemberNames(LuaLinkSite(file, atom.env), table.bases, seen)
        return table.fields.keys + inherited
    }

    private fun baseMemberNames(
        site: LuaLinkSite,
        bases: List<LuaSymType>,
        seen: MutableSet<String>,
    ): Set<String> =
        bases
            .flatMap { base ->
                eval.eval(site.file, base, site.env).atoms.flatMap { memberNames(it, seen) }
            }.toSet()

    private fun unknown(reason: String): LuaLinkValue = LuaLinkValue.of(LuaLinkAtom.Unknown(reason))
}
