package net.internetisalie.lunar.lang.psi.types.link

/** Test and sweep hook (design §2): called with an SCC's file ids each time that SCC is linked. */
internal object LuaLinkMeter {
    @Volatile
    var sink: ((IntArray) -> Unit)? = null
}
