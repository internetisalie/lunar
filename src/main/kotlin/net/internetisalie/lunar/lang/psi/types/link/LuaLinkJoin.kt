package net.internetisalie.lunar.lang.psi.types.link

/** Design §3.3, Joining contributors: a known value absorbs `Unknown`. */
internal object LuaLinkJoin {
    /**
     * The union of [contributions], except that a contribution whose atoms are all `Unknown` is dropped
     * when another holds a known atom. A known contribution keeps its own `Unknown` atoms.
     */
    fun join(contributions: List<LuaLinkValue>): LuaLinkValue {
        val known = contributions.filter { value -> value.atoms.any { it !is LuaLinkAtom.Unknown } }
        val used = known.ifEmpty { contributions }
        return used.fold(LuaLinkValue.EMPTY) { joined, value -> joined.union(value) }
    }
}
