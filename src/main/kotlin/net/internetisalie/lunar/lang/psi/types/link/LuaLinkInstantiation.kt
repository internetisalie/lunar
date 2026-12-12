package net.internetisalie.lunar.lang.psi.types.link

/**
 * Design §3.3 R5, Monotone instantiation: a returned term is evaluated once per combination of single
 * atoms of the bound names it mentions, and a `ClassRef` gives the bare class plus one atom per
 * combination of single argument atoms, both up to [LuaLinkCalls.combinationCap], [MAX_COMBINATIONS] outside tests.
 */
internal object LuaLinkInstantiation {
    const val MAX_COMBINATIONS = 256

    /** One binding per combination of single atoms of [bound]; [bound] itself when it has one, or past the cap. */
    fun combinations(bound: Map<String, LuaLinkValue>): List<Map<String, LuaLinkValue>> {
        val size = product(bound.values)
        if (size == 1L || size > LuaLinkCalls.combinationCap) return listOf(bound)
        return bound.entries.sortedBy { it.key }.fold(listOf(emptyMap())) { rows, (name, value) ->
            rows.flatMap { row -> value.atoms.map { row + (name to LuaLinkValue.of(it)) } }
        }
    }

    /**
     * The bare `Class(name, [])`, plus one `Class` per combination of single atoms of [args], and one joint
     * `Class(name, args)` past the cap. When an argument is empty only the bare atom is emitted.
     */
    fun classAtoms(
        name: String,
        args: List<LuaLinkValue>,
    ): List<LuaLinkAtom> {
        val bare = LuaLinkAtom.Class(name, emptyList())
        if (args.isEmpty() || args.any { it.isEmpty() }) return listOf(bare)
        if (classCapped(args)) return listOf(bare, LuaLinkAtom.Class(name, args))
        val rows =
            args.fold(listOf(emptyList<LuaLinkValue>())) { rows, value ->
                rows.flatMap { row -> value.atoms.map { row + LuaLinkValue.of(it) } }
            }
        return listOf(bare) + rows.map { LuaLinkAtom.Class(name, it) }
    }

    /** Whether [bound]'s combinations pass the cap, so the returned term is evaluated once under the union env. */
    fun bindingCapped(bound: Map<String, LuaLinkValue>): Boolean = product(bound.values) > LuaLinkCalls.combinationCap

    /** Whether [args]'s combinations pass the cap, so [classAtoms] emits one joint atom. */
    fun classCapped(args: List<LuaLinkValue>): Boolean =
        args.isNotEmpty() && args.none { it.isEmpty() } && product(args) > LuaLinkCalls.combinationCap

    /** The number of combinations of [values], counted no further than one past the cap. */
    private fun product(values: Collection<LuaLinkValue>): Long {
        val cap = LuaLinkCalls.combinationCap
        return values.fold(1L) { size, value -> minOf(size * maxOf(1, value.atoms.size), cap + 1L) }
    }
}
