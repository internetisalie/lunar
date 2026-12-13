package net.internetisalie.lunar.lang.psi.types.link

/** Test and sweep hook (design §2): called with an SCC's file ids each time that SCC is linked. */
internal object LuaLinkMeter {
    @Volatile
    var sink: ((IntArray) -> Unit)? = null

    /** The sweep's hook: called with each linked SCC, for its size and settle time (TYPE-25-04 Gate 1). */
    @Volatile
    var linkedSink: ((LuaLinkedScc) -> Unit)? = null

    /** Called after each publish whose refresh went past design §3.5 step 1's fast path. */
    @Volatile
    var relinkSink: ((LuaRelinkReport) -> Unit)? = null
}

/** What a refresh past the fast path did: nothing to relink, a relink, or a drop. */
internal enum class LuaRelinkKind { NONE, RELINKED, REBUILT }

/**
 * One refresh's outcome, the cells it evaluated, its closure's keys, the drop's cause when it dropped, and each
 * closure cell's rank (design §3.5 Ranks), empty with no relink.
 */
internal class LuaRelinkReport(
    val outcome: LuaRelinkKind,
    val evaluated: Int,
    val closure: LongArray,
    val drop: LuaDropCause?,
    val ranks: Map<Long, Int> = emptyMap(),
)
