package net.internetisalie.lunar.lang.psi.types.link

import java.util.Collections
import java.util.IdentityHashMap
import java.util.SortedMap

/** R5's answer for one call: the non-empty bindings, and the names whose argument is still empty. */
internal class LuaBindResult(
    val bound: Map<String, LuaLinkValue>,
    val pending: Set<String>,
) {
    companion object {
        val NONE = LuaBindResult(emptyMap(), emptySet())
    }
}

/** One argument as R5 reads it: its value, and its text when it is a string literal. */
internal data class LuaBindArg(
    val value: LuaLinkValue,
    val literal: String?,
)

/** A called function and the file whose summary holds it. */
internal class LuaBindCallee(
    val file: LuaLinkFile,
    val function: LuaSymFunction,
)

/** The bindings one call collects. */
private class LuaBindings(
    val callee: LuaBindCallee,
) {
    val generics: Set<String> =
        callee.function.generics
            .map { genericKey(it, functionScope(callee.function.local)) }
            .toSet()
    val values: SortedMap<String, LuaLinkValue> = sortedMapOf()
    val entered: MutableSet<LuaSymType> = Collections.newSetFromMap(IdentityHashMap())
    val emptyArguments = HashSet<String>()

    fun add(
        name: String,
        value: LuaLinkValue,
    ) {
        values[name] = (values[name] ?: LuaLinkValue.EMPTY).union(value)
    }

    fun result(): LuaBindResult {
        val bound = values.filterValues { !it.isEmpty() }.toSortedMap()
        return LuaBindResult(bound, (emptyArguments - bound.keys).toSet())
    }
}

/** R5 (design §3.3). */
internal class LuaGenericBinder(
    private val eval: LuaLinkEval,
) {
    fun bind(
        callee: LuaBindCallee,
        args: LuaCallArgs,
    ): LuaBindResult {
        if (callee.function.generics.isEmpty()) return LuaBindResult.NONE
        val bindings = LuaBindings(callee)
        val aligned = aligned(callee.function, values(args))
        callee.function.params.forEachIndexed { i, param ->
            val arg = aligned.getOrNull(i) ?: return@forEachIndexed
            val type = param.type ?: return@forEachIndexed
            if (arg.value.isEmpty()) bindings.emptyArguments += mentioned(callee.file, type)
            match(type, arg, bindings)
        }
        return bindings.result()
    }

    private fun values(args: LuaCallArgs): List<LuaBindArg> {
        val leading = args.leading.map { LuaBindArg(it, null) }
        val file = args.file ?: return leading
        return leading + args.terms.map { LuaBindArg(eval.eval(file, it, args.env), (it as? LuaSymType.Str)?.value) }
    }

    private fun aligned(
        function: LuaSymFunction,
        args: List<LuaBindArg>,
    ): List<LuaBindArg> = if (function.implicitSelf) args.drop(1) else args

    private fun match(
        term: LuaSymType,
        arg: LuaBindArg,
        bindings: LuaBindings,
    ) {
        when (term) {
            is LuaSymType.Generic -> if (term.key in bindings.generics) bindings.add(term.key, arg.value)
            is LuaSymType.Capture -> captureOf(term, arg, bindings)
            is LuaSymType.Union -> term.members.forEach { match(it, arg, bindings) }
            is LuaSymType.TableRef -> if (bindings.entered.add(term)) matchTable(term, arg, bindings)
            is LuaSymType.FunctionRef -> if (bindings.entered.add(term)) matchFunction(term, arg, bindings)
            is LuaSymType.ClassRef -> matchClass(term, arg, bindings)
            else -> Unit
        }
    }

    private fun captureOf(
        term: LuaSymType.Capture,
        arg: LuaBindArg,
        bindings: LuaBindings,
    ) {
        if (term.key !in bindings.generics) return
        val literal = arg.literal ?: return
        bindings.add(term.key, LuaLinkValue.of(LuaLinkAtom.Class(literal, emptyList())))
    }

    private fun matchTable(
        term: LuaSymType.TableRef,
        arg: LuaBindArg,
        bindings: LuaBindings,
    ) {
        eval.recorder?.entry(LuaLinkEntryKind.STRUCT_TABLE, bindings.callee.file.fileId, term.local)
        val table =
            bindings.callee.file.summary.tables
                .getOrNull(term.local) ?: return
        arg.value.atoms.filter { isTable(it) }.forEach { atom ->
            table.indexValue?.let { match(it, LuaBindArg(eval.index(atom), null), bindings) }
            table.fields.forEach { (name, type) ->
                match(type, LuaBindArg(eval.members.member(atom, name), null), bindings)
            }
        }
    }

    private fun matchFunction(
        term: LuaSymType.FunctionRef,
        arg: LuaBindArg,
        bindings: LuaBindings,
    ) {
        eval.recorder?.entry(LuaLinkEntryKind.STRUCT_FUNCTION, bindings.callee.file.fileId, term.local)
        val signature =
            bindings.callee.file.summary.functions
                .getOrNull(term.local) ?: return
        val returns = signature.declaredReturns ?: return
        arg.value.atoms.filter { it is LuaLinkAtom.Node && it.ref.kind == NodeKind.FUNCTION }.forEach { atom ->
            returns.forEachIndexed { slot, type ->
                match(type, LuaBindArg(eval.calls.call(atom, slot, LuaCallArgs.NONE), null), bindings)
            }
        }
    }

    private fun matchClass(
        term: LuaSymType.ClassRef,
        arg: LuaBindArg,
        bindings: LuaBindings,
    ) {
        if (term.name == "table" && term.args.size == 2) return matchDictionary(term, arg, bindings)
        arg.value.atoms.filterIsInstance<LuaLinkAtom.Class>().filter { it.name == term.name }.forEach { atom ->
            term.args.zip(atom.args).forEach { (type, value) -> match(type, LuaBindArg(value, null), bindings) }
        }
    }

    private fun matchDictionary(
        term: LuaSymType.ClassRef,
        arg: LuaBindArg,
        bindings: LuaBindings,
    ) {
        arg.value.atoms.filterIsInstance<LuaLinkAtom.Node>().filter { isTable(it) }.forEach { atom ->
            val table =
                eval
                    .fileOf(atom.ref)
                    ?.summary
                    ?.tables
                    ?.getOrNull(atom.ref.local) ?: return@forEach
            val keys = mutableListOf<LuaLinkAtom>()
            if (table.indexValue != null) keys += LuaLinkAtom.Prim("number")
            if (table.fields.isNotEmpty()) keys += LuaLinkAtom.Prim("string")
            match(term.args[0], LuaBindArg(LuaLinkValue.of(keys), null), bindings)
            val values = table.fields.keys.map { eval.members.member(atom, it) } + eval.index(atom)
            match(term.args[1], LuaBindArg(LuaLinkEval.union(values), null), bindings)
        }
    }

    /**
     * The generic names [term] mentions, through variables, holes, tables and functions of [file]. The walk's
     * STRUCT entries are cached with the answer and replayed on every call, hit or miss (design §3.5 Recorded reads).
     */
    fun mentioned(
        file: LuaLinkFile,
        term: LuaSymType,
    ): Set<String> = replayed(mentionCache.getOrPut(term) { LuaMentions(file, true).walk(term) })

    /** As [mentioned], but a function node is a value: its own signature and body are not walked. */
    fun mentionedByValue(
        file: LuaLinkFile,
        term: LuaSymType,
    ): Set<String> = replayed(valueCache.getOrPut(term) { LuaMentions(file, false).walk(term) })

    private fun replayed(mention: Pair<Set<String>, LongArray>): Set<String> {
        eval.recorder?.replay(mention.second)
        return mention.first
    }

    private val mentionCache = IdentityHashMap<LuaSymType, Pair<Set<String>, LongArray>>()
    private val valueCache = IdentityHashMap<LuaSymType, Pair<Set<String>, LongArray>>()

    private fun isTable(atom: LuaLinkAtom): Boolean = atom is LuaLinkAtom.Node && atom.ref.kind == NodeKind.TABLE
}

/** One walk over the terms [summary] reaches from a start term, collecting `Generic` and `Capture` names. */
private class LuaMentions(
    private val file: LuaLinkFile,
    private val throughFunctions: Boolean,
) {
    private val summary: LuaFileSummary get() = file.summary
    private val seen: MutableSet<LuaSymType> = Collections.newSetFromMap(IdentityHashMap())
    private val visited = LinkedHashSet<Long>()

    /** The names [term] mentions, and the STRUCT entry of every variable, table and function the walk visited. */
    fun walk(term: LuaSymType): Pair<Set<String>, LongArray> = of(term) to visited.toLongArray()

    private fun visit(
        kind: LuaLinkEntryKind,
        local: Int,
    ) {
        visited += LuaLinkKeys.entry(kind, file.fileId, local)
    }

    private fun of(term: LuaSymType): Set<String> {
        if (!seen.add(term)) return emptySet()
        return when (term) {
            is LuaSymType.Generic -> setOf(term.key)
            is LuaSymType.Capture -> setOf(term.key)
            else -> children(term).flatMap { of(it) }.toSet()
        }
    }

    private fun children(term: LuaSymType): List<LuaSymType> =
        when (term) {
            is LuaSymType.VarRef -> {
                visit(LuaLinkEntryKind.STRUCT_VAR, term.local)
                summary.vars.getOrNull(term.local).orEmpty()
            }
            is LuaSymType.Union -> term.members
            is LuaSymType.ClassRef -> term.args
            is LuaSymType.Field -> listOf(term.base)
            is LuaSymType.Index -> listOf(term.base)
            is LuaSymType.Call -> listOf(term.callee) + term.args
            is LuaSymType.MethodCall -> listOf(term.recv) + term.args
            is LuaSymType.TableRef ->
                summary.tables
                    .also { visit(LuaLinkEntryKind.STRUCT_TABLE, term.local) }
                    .getOrNull(term.local)
                    ?.let { tableTerms(it) }
                    .orEmpty()
            is LuaSymType.FunctionRef -> if (throughFunctions) functionTerms(term) else emptyList()
            else -> emptyList()
        }

    private fun tableTerms(table: LuaSymTable): List<LuaSymType> =
        table.fields.values + table.bases + listOfNotNull(table.indexValue)

    private fun functionTerms(term: LuaSymType.FunctionRef): List<LuaSymType> {
        visit(LuaLinkEntryKind.STRUCT_FUNCTION, term.local)
        val function = summary.functions.getOrNull(term.local) ?: return emptyList()
        return function.params.mapNotNull { it.type } + (function.declaredReturns ?: function.inferredReturns)
    }
}
