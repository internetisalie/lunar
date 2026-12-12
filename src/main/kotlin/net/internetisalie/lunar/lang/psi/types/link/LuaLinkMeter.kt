package net.internetisalie.lunar.lang.psi.types.link

/** Test and sweep hook (design §2): called with an SCC's file ids each time that SCC is linked. */
internal object LuaLinkMeter {
    @Volatile
    var sink: ((IntArray) -> Unit)? = null

    /** The sweep's hook: called with each linked SCC, for its size and settle time (TYPE-25-04 Gate 1). */
    @Volatile
    var linkedSink: ((LuaLinkedScc) -> Unit)? = null
}
