package net.internetisalie.lunar.lang.psi.types.link

/** Design §3.3, Joining contributors: the contributions join by set union, so every cell is monotone in its join. */
internal object LuaLinkJoin {
    fun join(contributions: List<LuaLinkValue>): LuaLinkValue =
        contributions.fold(LuaLinkValue.EMPTY) { joined, value -> joined.union(value) }
}
