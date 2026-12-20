package net.internetisalie.lunar.lang.psi.types.link

import java.util.SortedSet

/**
 * What a summary's rules can read from other files (design §3.4 Wants): index keys whose owners it has
 * edges to, and modules whose R1 file it has an edge to. The one place Risk 1.6's narrowing would change.
 */
data class LuaLinkWants(
    val keys: SortedSet<String>,
    val modules: SortedSet<String>,
) {
    companion object {
        /** Every summary wants `c:string`, for R3 on `Prim(string)`. */
        const val STRING_CLASS_KEY = "c:string"

        /**
         * A summary wants a class it declares on its own table by `c:` and `pc:` only: the functions declared on the
         * class's name (BUG-163) are wanted by the summaries that read members, by member name, as `pf:<member>`.
         * A declaring file wanting them made a definition library depend on every file that patches its classes, which
         * merged each patcher's require closure with it into one SCC (BUG-164).
         */
        fun of(summary: LuaFileSummary): LuaLinkWants {
            val keys = sortedSetOf(STRING_CLASS_KEY)
            val modules = sortedSetOf<String>()
            summary.terms.forEach { term -> addTermWants(term, keys, modules) }
            summary.tables.forEach { table ->
                table.className?.let { name ->
                    keys += "c:$name"
                    keys += "pc:$name"
                }
            }
            return LuaLinkWants(keys, modules)
        }

        private fun addTermWants(
            term: LuaSymType,
            keys: MutableSet<String>,
            modules: MutableSet<String>,
        ) {
            when (term) {
                is LuaSymType.Require -> {
                    modules += term.module
                    keys += "p:${term.module}"
                }
                is LuaSymType.Global -> {
                    keys += "g:${term.name}"
                    keys += "pg:${term.name}"
                }
                is LuaSymType.ClassRef -> addClassWants(term.name, keys)
                is LuaSymType.Str -> {
                    keys += "c:${term.value}"
                    keys += "pg:${term.value}"
                }
                is LuaSymType.Field -> keys += LuaPatchKeys.functionKey(term.name)
                is LuaSymType.MethodCall -> keys += LuaPatchKeys.functionKey(term.name)
                else -> Unit
            }
        }

        /** A class's parts, its typed-variable patches, and the functions declared on its global name (BUG-163). */
        private fun addClassWants(
            name: String,
            keys: MutableSet<String>,
        ) {
            keys += "c:$name"
            keys += "pc:$name"
            keys += "pg:$name"
        }
    }
}
