package net.internetisalie.lunar.lang.psi.types.link

/** A table as the walk builds it: mutable, with every write to a field kept. */
internal class LuaRawTable(
    val offset: Int,
) {
    var className: String? = null
    val fields = LinkedHashMap<String, MutableList<LuaSymType>>()
    val bases = mutableListOf<LuaSymType>()
    val index = mutableListOf<LuaSymType>()
    var nameFromBase = -1
    var methodPart = false
    val declared = mutableSetOf<String>()

    /** The start offset of the `@field` tag that declared each field, where a tag did (BUG-150). */
    val declaredAt = HashMap<String, Int>()

    fun field(name: String): MutableList<LuaSymType> = fields.getOrPut(name) { mutableListOf() }
}

internal class LuaRawFunction(
    val offset: Int,
) {
    var generics: List<String> = emptyList()
    val params = mutableListOf<LuaSymParam>()
    var declaredReturns: List<LuaSymType>? = null
    val inferred = mutableListOf<MutableList<LuaSymType>>()
    var declaredSignature = false
    var implicitSelf = false
    var paramTagged = false
    var bounds: List<LuaSymType?> = emptyList()

    fun slot(i: Int): MutableList<LuaSymType> {
        while (inferred.size <= i) inferred += mutableListOf<LuaSymType>()
        return inferred[i]
    }
}

internal class LuaRawVar {
    val writes = mutableListOf<LuaSymType>()
}

/**
 * The walk's output before numbering. A `TableRef(i)`, `FunctionRef(i)` or `VarRef(i)` in it holds the
 * node's index in the matching raw list; `LuaCanonicalForm.of` renumbers them by first visit from the roots.
 */
internal class LuaRawSummary {
    val export = mutableListOf<LuaSymType>()

    /** Name to the raw index of its variable. */
    val globals = LinkedHashMap<String, Int>()
    val classParts = LinkedHashMap<String, MutableList<Int>>()
    val classGenerics = LinkedHashMap<String, List<String>>()
    val aliases = LinkedHashMap<String, LuaSymType>()
    val patches = mutableListOf<LuaSummaryPatch>()
    val declarations = LinkedHashMap<String, LuaSymType>()
    val tables = mutableListOf<LuaRawTable>()
    val functions = mutableListOf<LuaRawFunction>()
    val vars = mutableListOf<LuaRawVar>()

    fun newTable(offset: Int): Int = tables.size.also { tables += LuaRawTable(offset) }

    fun newFunction(offset: Int): Int = functions.size.also { functions += LuaRawFunction(offset) }

    fun newVar(): Int = vars.size.also { vars += LuaRawVar() }
}
