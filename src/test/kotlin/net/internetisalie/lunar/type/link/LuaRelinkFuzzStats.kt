package net.internetisalie.lunar.type.link

import net.internetisalie.lunar.lang.psi.types.link.LuaDropCause
import net.internetisalie.lunar.lang.psi.types.link.LuaRelinkKind
import net.internetisalie.lunar.lang.psi.types.link.LuaRelinkReport

/** One order's mismatches after a case's edit (TYPE-25-04 Phase 4). */
internal class LuaFuzzCounts {
    /** Cells whose values differ from the fresh session's, or that exist on one side only (DR-08). */
    var raw = 0

    /** Raw mismatches of EXPORT cells. */
    var export = 0

    /** Raw mismatches whose atoms differ by key, not only by order or rendering: an upper bound of DR-08's sound. */
    var sound = 0

    /** Watched keys whose live answer renders differently from the fresh session's. */
    var answer = 0

    /** Watches neither bumped by the edit nor cleared whose digest differs from `freshDigest` (watch freshness). */
    var stale = 0

    fun total(): Int = raw + export + sound + answer + stale

    fun add(other: LuaFuzzCounts) {
        raw += other.raw
        export += other.export
        sound += other.sound
        answer += other.answer
        stale += other.stale
    }

    override fun toString(): String = "raw=$raw export=$export sound=$sound answer=$answer stale=$stale"
}

/** One order's outcome of a case: its mismatches, the relink's report, a crash, and the mismatching cells. */
internal class LuaFuzzResult(
    val counts: LuaFuzzCounts,
    val report: LuaRelinkReport?,
    val crash: String?,
    val details: String,
) {
    val failed: Boolean get() = crash != null || counts.total() > 0

    val kind: LuaRelinkKind get() = report?.outcome ?: LuaRelinkKind.NONE
}

/** A run's totals per order, its failing seeds, REBUILT per cause, closure sizes and the edge cases reached. */
internal class LuaFuzzStats(
    private val orders: List<String>,
) {
    var cases = 0
        private set
    val failingSeeds = mutableListOf<Long>()
    val failures = StringBuilder()
    private val counts = orders.associateWith { LuaFuzzCounts() }
    private val crashes = orders.associateWith { IntArray(1) }
    private val kinds = orders.associateWith { sortedMapOf<String, Int>() }
    private val rebuilt = orders.associateWith { sortedMapOf<String, Int>() }
    private val closures = mutableListOf<Int>()
    private val reached = sortedMapOf<String, Int>()
    private val phaseNanos = sortedMapOf<String, Long>()

    /** [action], its time added to [phase]'s. */
    fun <T> timed(
        phase: String,
        action: () -> T,
    ): T {
        val start = System.nanoTime()
        try {
            return action()
        } finally {
            phaseNanos.merge(phase, System.nanoTime() - start, Long::plus)
        }
    }

    fun reach(edges: Collection<String>) = edges.forEach { reached.merge(it, 1, Int::plus) }

    fun add(
        seed: Long,
        results: Map<String, LuaFuzzResult>,
    ) {
        cases++
        results.forEach { (order, result) -> addOrder(order, result) }
        if (results.values.any { it.failed }) failingSeeds += seed
    }

    private fun addOrder(
        order: String,
        result: LuaFuzzResult,
    ) {
        counts.getValue(order).add(result.counts)
        if (result.crash != null) crashes.getValue(order)[0]++
        kinds.getValue(order).merge(result.kind.name, 1, Int::plus)
        result.report?.drop?.let { cause -> rebuilt.getValue(order).merge(cause.name, 1, Int::plus) }
        result.report?.let { closures += it.closure.size }
    }

    fun mismatches(order: String): Int = counts.getValue(order).total()

    fun crashes(order: String): Int = crashes.getValue(order)[0]

    fun rebuiltCases(order: String): Int = kinds.getValue(order)[LuaRelinkKind.REBUILT.name] ?: 0

    fun evalCapCases(order: String): Int = rebuilt.getValue(order)[LuaDropCause.EVAL_CAP.name] ?: 0

    /** `[relinkFuzz:done] cases, failing seeds, mismatches per order, REBUILT per cause, closure p50/p99/max`. */
    fun summary(
        tag: String,
        millis: Long,
    ): String =
        buildString {
            append("[relinkFuzz:done] tag=$tag cases=$cases ms=$millis failingSeeds=$failingSeeds\n")
            orders.forEach { order ->
                append(
                    "  $order: ${counts.getValue(order)} crashes=${crashes(order)} outcomes=${kinds.getValue(order)}",
                )
                append(" rebuilt=${rebuilt.getValue(order)}\n")
            }
            val sorted = closures.sorted()
            append(
                "  closure p50/p99/max=${percentile(
                    sorted,
                    50,
                )}/${percentile(sorted, 99)}/${sorted.lastOrNull() ?: 0}\n",
            )
            append("  reached=$reached\n")
            append("  phaseMs=${phaseNanos.mapValues { it.value / 1_000_000 }}\n")
        }

    private fun percentile(
        sorted: List<Int>,
        p: Int,
    ): Int = if (sorted.isEmpty()) 0 else sorted[minOf(sorted.size - 1, (p * (sorted.size - 1) + 50) / 100)]
}
