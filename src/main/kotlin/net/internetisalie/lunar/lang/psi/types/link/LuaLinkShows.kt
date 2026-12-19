package net.internetisalie.lunar.lang.psi.types.link

import java.util.IdentityHashMap

/**
 * One summary's definition renderings (design §3.5 Definition renderings), what a relink compares to find
 * what changed: per STRUCT, PATCH_KEY and DECL entry key, per class and alias name, the declared globals,
 * and per cell key its definition. Terms render by [LuaLinkTermText], each hole as `h<id>`; a raw name is
 * written `<length>:<name>`.
 */
internal class LuaLinkShows(
    fileId: Int,
    summary: LuaFileSummary,
    names: LuaLinkNames,
) {
    private val text = LuaShowText(summary, names)

    val structs: Map<Long, String> = LuaShowStructs(fileId, summary, text).all()

    val patchKeys: Map<Long, String> =
        summary.patches.indices
            .groupBy { patchKeyOf(summary, it) }
            .filterKeys { it != null }
            .entries
            .associate { (key, indices) ->
                LuaLinkKeys.entry(LuaLinkEntryKind.PATCH_KEY, fileId, names.id(key.orEmpty())) to
                    indices.joinToString("\n") { text.patch(summary.patches[it]) }
            } + nameFunctionKeys(fileId, summary, names)

    val declarations: Map<Long, String> =
        summary.declarations.entries.associate { (path, term) ->
            LuaLinkKeys.entry(LuaLinkEntryKind.DECL, fileId, names.id(path)) to text.ref(term)
        }

    val classes: Map<String, String> =
        summary.classParts.mapValues { (name, parts) ->
            parts.joinToString(",") + "|" + summary.classGenerics[name].orEmpty().joinToString(",") { raw(it) }
        }

    val aliases: Map<String, String> = summary.aliases.mapValues { text.ref(it.value) }

    val globals: Set<String> = summary.globals.keys

    val definitions: Map<Long, String> = LuaShowDefinitions(fileId, summary, text).all()

    /**
     * BUG-163: per patch key, the path-less entry `<key>|` listing the one-step function patches' names, which a
     * class's member enumeration reads (`LuaLinkPatches.classFunctionNames`), so a new `function C.m()` in a file
     * that already owns the key moves it.
     */
    private fun nameFunctionKeys(
        fileId: Int,
        summary: LuaFileSummary,
        names: LuaLinkNames,
    ): Map<Long, String> =
        summary.patches
            .filter { LuaPatchKeys.isNameFunction(it) }
            .groupBy { LuaPatchKeys.keyOf(it) { local -> summary.vars[local] } }
            .filterKeys { it != null }
            .entries
            .associate { (key, patches) ->
                LuaLinkKeys.entry(LuaLinkEntryKind.PATCH_KEY, fileId, names.id("$key|")) to
                    patches.map { it.path.single() }.toSortedSet().joinToString(",")
            }

    private fun patchKeyOf(
        summary: LuaFileSummary,
        index: Int,
    ): String? {
        val key = LuaPatchKeys.keyOf(summary.patches[index]) { summary.vars[it] } ?: return null
        return key + "|" + summary.patches[index].path.joinToString(".")
    }
}

private fun raw(text: String): String = "${text.length}:$text"

/** Term texts of one summary, memoised per term by identity. */
private class LuaShowText(
    summary: LuaFileSummary,
    private val names: LuaLinkNames,
) {
    /** Per term entry, its hole text's name id, or -1 for a term that is not a hole. */
    val holeIds: IntArray = LuaLinkTermText.holeIds(summary, names)
    private val entries =
        IdentityHashMap<LuaSymType, Int>().also { map ->
            summary.terms.forEachIndexed { i, t ->
                map[t] =
                    i
            }
        }
    private val refs = IdentityHashMap<LuaSymType, String>()

    /** [term] as a parent holds it: a hole as `h<id>`. */
    fun ref(term: LuaSymType): String = refs.getOrPut(term) { LuaLinkTermText.refOf(term, holeIds, entries::get) }

    /** A hole's own text. */
    fun own(term: LuaSymType): String = LuaLinkTermText.of(term, holeIds, entries::get)

    fun nameId(name: String): Int = names.id(name)

    fun list(terms: List<LuaSymType>): String = terms.joinToString(",", "${terms.size}[", "]") { ref(it) }

    fun patch(patch: LuaSummaryPatch): String =
        ref(patch.root) + "|" + patch.path.joinToString(",") { raw(it) } + "|" + ref(patch.value)
}

/** The STRUCT renderings: each variable's term list, each table's and each function's shape. */
private class LuaShowStructs(
    private val fileId: Int,
    private val summary: LuaFileSummary,
    private val text: LuaShowText,
) {
    fun all(): Map<Long, String> {
        val out = HashMap<Long, String>()
        summary.vars.forEachIndexed { i, terms -> out[key(LuaLinkEntryKind.STRUCT_VAR, i)] = text.list(terms) }
        summary.tables.forEach { out[key(LuaLinkEntryKind.STRUCT_TABLE, it.local)] = table(it) }
        summary.functions.forEach { out[key(LuaLinkEntryKind.STRUCT_FUNCTION, it.local)] = function(it) }
        return out
    }

    private fun key(
        kind: LuaLinkEntryKind,
        local: Int,
    ): Long = LuaLinkKeys.entry(kind, fileId, local)

    /**
     * `<className>|<[!]field=term ,>|<bases ,>|<indexValue>|<nameFromBase>|<methodPart>`; `!` marks a declared field
     * (BUG-147: a `---@type` added to a field write changes nothing else).
     */
    private fun table(table: LuaSymTable): String =
        listOf(
            table.className?.let { raw(it) }.orEmpty(),
            table.fields.keys
                .sorted()
                .joinToString(",") { field(table, it) },
            text.list(table.bases),
            table.indexValue?.let { text.ref(it) }.orEmpty(),
            table.nameFromBase.toString(),
            table.methodPart.toString(),
        ).joinToString("|")

    private fun field(
        table: LuaSymTable,
        name: String,
    ): String {
        val declared = if (name in table.declaredFields) "!" else ""
        return declared + raw(name) + "=" + text.ref(table.fields.getValue(name))
    }

    /**
     * `<generics>|<name[?]:type ,>|<declaredReturns ,>|<inferredReturns ,>|<declaredSignature>|<implicitSelf>|
     * <paramTagged>`; `?` marks an optional parameter (BUG-147: `---@param y?` changes nothing else).
     */
    private fun function(function: LuaSymFunction): String =
        listOf(
            function.generics.joinToString(",") { raw(it) },
            function.params.joinToString(",") { param(it) },
            function.declaredReturns?.let { text.list(it) } ?: "-",
            text.list(function.inferredReturns),
            function.declaredSignature.toString(),
            function.implicitSelf.toString(),
            function.paramTagged.toString(),
        ).joinToString("|")

    private fun param(param: LuaSymParam): String {
        val optional = if (param.optional) "?" else ""
        return raw(param.name) + optional + ":" + param.type?.let { text.ref(it) }.orEmpty()
    }
}

/** Each cell's definition, by cell key: a variable's terms, the export, a global's value, a hole's term, a patch. */
private class LuaShowDefinitions(
    private val fileId: Int,
    private val summary: LuaFileSummary,
    private val text: LuaShowText,
) {
    fun all(): Map<Long, String> {
        val out = HashMap<Long, String>()
        summary.vars.forEachIndexed { i, terms -> out[cell(LuaLinkCellKind.VAR, i)] = text.list(terms) }
        out[cell(LuaLinkCellKind.EXPORT, 0)] = text.ref(summary.export)
        summary.globals.forEach { (name, term) ->
            out[cell(LuaLinkCellKind.GLOBAL, text.nameId(name))] = text.ref(term)
        }
        summary.terms.forEachIndexed { entry, term ->
            val id = text.holeIds[entry]
            if (id >= 0) out[cell(LuaLinkCellKind.HOLE, id)] = text.own(term)
        }
        summary.patches.forEachIndexed { i, patch -> out[cell(LuaLinkCellKind.PATCH, i)] = text.patch(patch) }
        return out
    }

    private fun cell(
        kind: LuaLinkCellKind,
        index: Int,
    ): Long = LuaLinkKeys.cell(kind, fileId, index)
}
