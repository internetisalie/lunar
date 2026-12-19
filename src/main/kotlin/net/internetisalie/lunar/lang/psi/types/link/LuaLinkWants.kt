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

        /** And `pg:string`, the functions declared on the name `string` (`function string.trim()`, BUG-163). */
        const val STRING_FUNCTIONS_KEY = "pg:string"

        fun of(summary: LuaFileSummary): LuaLinkWants {
            val keys = sortedSetOf(STRING_CLASS_KEY, STRING_FUNCTIONS_KEY)
            val modules = sortedSetOf<String>()
            summary.terms.forEach { term -> addTermWants(term, keys, modules) }
            summary.tables.forEach { table -> table.className?.let { addClassWants(it, keys) } }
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
