package net.internetisalie.lunar.lang.psi.types.link

/** Which index key a write into a table the file does not own is filed under (design §3.4 Keys). */
internal object LuaPatchKeys {
    private const val MAX_DEPTH = 6

    /** The class a typed variable (or a type) stands for, read through the variables it was written from. */
    fun classOf(
        term: LuaSymType,
        writesOf: (Int) -> List<LuaSymType>,
    ): String? = classOf(term, writesOf, 0)

    private fun classOf(
        term: LuaSymType,
        writesOf: (Int) -> List<LuaSymType>,
        depth: Int,
    ): String? =
        when {
            depth > MAX_DEPTH -> null
            term is LuaSymType.ClassRef -> term.name
            term is LuaSymType.VarRef -> writesOf(term.local).firstNotNullOfOrNull { classOf(it, writesOf, depth + 1) }
            else -> null
        }

    /** `pc:<class>` for a class variable's root, `p:<module>` for a `Require`, `pg:<name>` for a `Global`. */
    fun keyOf(
        patch: LuaSummaryPatch,
        writesOf: (Int) -> List<LuaSymType>,
    ): String? {
        classOf(patch.root, writesOf)?.let { return "pc:$it" }
        return when (val root = patch.root) {
            is LuaSymType.Require -> "p:${root.module}"
            is LuaSymType.Global -> "pg:${root.name}"
            else -> null
        }
    }

    /** A one-step patch whose value is a function: what `function C.m()` writes into a name the file does not declare. */
    fun isNameFunction(patch: LuaSummaryPatch): Boolean = patch.path.size == 1 && patch.value is LuaSymType.FunctionRef
}
