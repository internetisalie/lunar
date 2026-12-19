package net.internetisalie.lunar.lang.psi.types.link

import java.util.Collections
import java.util.IdentityHashMap

/** Where a write goes (rules I5, I7, I11 and I12): an own table, a class part, or a patch. */
internal class LuaSummaryWrites(
    private val state: LuaWalkState,
) {
    private val raw get() = state.raw

    fun fieldWrite(
        base: LuaSymType,
        key: String?,
        value: LuaSymType,
    ) {
        val tables = targetTables(base)
        if (tables.isNotEmpty()) {
            tables.forEach {
                if (key == null) {
                    it.index += value
                } else if (key !in it.declared) {
                    it.field(key) += value
                }
            }
            return
        }
        if (key == null) return
        val className = classOf(base)
        if (className !=
            null
        ) {
            attachToClass(className, LuaSummaryPatch(base, listOf(key), value))
        } else {
            patchOnRoot(base, key, value)
        }
    }

    /** I8: a `---@type` field write into an own table declares [key] there, replacing what was written before. */
    fun declaredFieldWrite(
        base: LuaSymType,
        key: String,
        value: LuaSymType,
    ) {
        val tables = targetTables(base)
        if (tables.isEmpty()) return fieldWrite(base, key, value)
        tables.forEach {
            it.declared += key
            val writes = it.field(key)
            writes.clear()
            writes += value
        }
    }

    /** The own tables a write through [base] lands in: [base]'s tables, else the I11 augmented table. */
    private fun targetTables(base: LuaSymType): List<LuaRawTable> =
        tablesOf(base).ifEmpty { listOfNotNull(augmentedTable(base)) }

    /** I7: a function, or a write through `self`, is a member of the class; any other write is a `pc:` patch. */
    private fun attachToClass(
        className: String,
        write: LuaSummaryPatch,
    ) {
        val throughSelf = write.root is LuaSymType.VarRef && write.root.local in state.selfVars
        if (write.value is LuaSymType.FunctionRef || throughSelf) {
            memberPart(className, write.path.single(), write.value)
        } else {
            raw.patches += write
        }
    }

    fun memberPart(
        className: String,
        key: String,
        value: LuaSymType,
    ) {
        val id = raw.newTable(-1)
        val part = raw.tables[id]
        part.className = className
        part.methodPart = true
        part.field(key) += value
        raw.classParts.getOrPut(className) { mutableListOf() } += id
    }

    /** I12: a write through a `Require`, a global or a class variable, filed as a patch (a direct global write is deferred, I5). */
    private fun patchOnRoot(
        base: LuaSymType,
        key: String,
        value: LuaSymType,
    ) {
        val patch = patchFor(base, key, value) ?: return
        val root = patch.root
        if (root is LuaSymType.Global && patch.path.size == 1) {
            state.pending += LuaPendingPart(root.name, key, value, patch)
        } else {
            raw.patches += patch
        }
    }

    /** The patch a write through [base] is, or `null` when no `Require`, global or class variable roots it. */
    fun patchFor(
        base: LuaSymType,
        key: String,
        value: LuaSymType,
    ): LuaSummaryPatch? {
        val (root, path) = patchRoot(base, 0) ?: return null
        return LuaSummaryPatch(root, path + key, value)
    }

    private fun patchRoot(
        term: LuaSymType,
        depth: Int,
    ): Pair<LuaSymType, List<String>>? =
        when {
            depth > MAX_ROOT_DEPTH -> null
            term is LuaSymType.Require || term is LuaSymType.Global -> term to emptyList()
            term is LuaSymType.VarRef && classOf(term) != null -> term to emptyList()
            term is LuaSymType.VarRef ->
                raw.vars[term.local]
                    .writes
                    .singleOrNull()
                    ?.let { patchRoot(it, depth + 1) }
            term is LuaSymType.Field ->
                patchRoot(term.base, depth + 1)?.let { (root, path) ->
                    root to path + term.name
                }
            else -> null
        }

    fun classOf(term: LuaSymType): String? = LuaPatchKeys.classOf(term) { raw.vars[it].writes }

    /** I11: a field write into an opaque call result held by a local turns the local into a table inheriting the call. */
    private fun augmentedTable(base: LuaSymType): LuaRawTable? {
        val holder = augmentHolder(base, 0) ?: return null
        val id = raw.newTable(-1)
        val table = raw.tables[id]
        table.bases += holder.writes.single()
        table.nameFromBase = 0
        holder.writes.clear()
        holder.writes += LuaSymType.TableRef(id)
        return table
    }

    private fun augmentHolder(
        term: LuaSymType,
        depth: Int,
    ): LuaRawVar? {
        if (depth > MAX_ROOT_DEPTH || term !is LuaSymType.VarRef) return null
        val holder = raw.vars[term.local]
        val only = holder.writes.singleOrNull() ?: return null
        val opaqueCall = (only is LuaSymType.Call && !isSetmetatable(only.callee)) || only is LuaSymType.MethodCall
        return if (opaqueCall) holder else augmentHolder(only, depth + 1)
    }

    fun isSetmetatable(callee: LuaSymType): Boolean = callee is LuaSymType.Global && callee.name == "setmetatable"

    fun tablesOf(term: LuaSymType): List<LuaRawTable> =
        TableSearch()
            .also {
                it.collect(term, 0)
            }.found
            .map { raw.tables[it] }

    private inner class TableSearch {
        val found = LinkedHashSet<Int>()
        private val seenVars = HashSet<Int>()
        private val seenTerms: MutableSet<LuaSymType> = Collections.newSetFromMap(IdentityHashMap())

        fun collect(
            term: LuaSymType,
            depth: Int,
        ) {
            if (depth > MAX_ROOT_DEPTH + 2 || found.size > MAX_TABLES) return
            if (term !is LuaSymType.TableRef && !seenTerms.add(term)) return
            when (term) {
                is LuaSymType.TableRef -> found += term.local
                is LuaSymType.VarRef ->
                    if (seenVars.add(term.local)) {
                        raw.vars[term.local].writes.forEach {
                            collect(
                                it,
                                depth + 1,
                            )
                        }
                    }
                is LuaSymType.Union -> term.members.forEach { collect(it, depth + 1) }
                is LuaSymType.Global -> raw.globals[term.name]?.let { collect(LuaSymType.VarRef(it), depth + 1) }
                is LuaSymType.Field -> collectField(term, depth)
                is LuaSymType.Call ->
                    if (isSetmetatable(term.callee)) {
                        term.args.firstOrNull()?.let {
                            collect(
                                it,
                                depth + 1,
                            )
                        }
                    }
                else -> {}
            }
        }

        private fun collectField(
            term: LuaSymType.Field,
            depth: Int,
        ) {
            val owners = TableSearch().also { it.collect(term.base, depth + 1) }.found
            owners.forEach { owner -> raw.tables[owner].fields[term.name]?.forEach { collect(it, depth + 1) } }
        }
    }

    private companion object {
        const val MAX_ROOT_DEPTH = 8
        const val MAX_TABLES = 16
    }
}
