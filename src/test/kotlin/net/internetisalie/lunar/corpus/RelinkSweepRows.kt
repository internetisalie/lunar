package net.internetisalie.lunar.corpus

import kotlin.math.ceil

/** One edit's result, a line of `build/relink-sweep/edits.jsonl` (TYPE-25-04 Phase 5). */
internal data class RelinkEditRow(
    val member: String,
    val path: String,
    val offset: Int,
    val shape: String,
    val digestChanged: Boolean,
    /** `NONE`, `RELINKED`, or `REBUILT:<cause>`; `-` when the refresh published no report. */
    val outcome: String,
    val closure: Int,
    /** The timed `refresh()`, plus [firstQueryMs] after a REBUILT. */
    val relinkMs: Double,
    val firstQueryMs: Double,
    val cachedMs: Double,
    /** Past the warm-up (the first 20 export and 5 sweep edits) and digest-changed: in the timing figures. */
    val timed: Boolean,
    val raw: Int,
    val export: Int,
    val answer: Int,
    val stale: Int,
    val revert: Int,
    val revertOutcome: String,
)

/** One member's relink sweep, a line of `build/relink-sweep/sweep.jsonl`. */
internal data class RelinkSweepRow(
    val member: String,
    val edits: Map<String, Int>,
    val digestChanged: Int,
    val raw: Int,
    val export: Int,
    val answer: Int,
    val stale: Int,
    val revert: Int,
    val outcomes: Map<String, Int>,
    val revertOutcomes: Map<String, Int>,
    /** Closure cells of the digest-changed edits: p50, p99, max. */
    val closure: List<Int>,
    val memory: RelinkSweepMemory,
    val relinkMs: List<Double>,
    val cachedMs: List<Double>,
) {
    val rebuilt: Int get() = outcomes.filterKeys { it.startsWith(REBUILT) }.values.sum()

    val editCount: Int get() = edits.values.sum()

    fun mismatches(): Int = raw + export + answer + stale + revert

    companion object {
        const val REBUILT = "REBUILT"

        fun of(
            member: String,
            rows: List<RelinkEditRow>,
            memory: RelinkSweepMemory,
        ): RelinkSweepRow {
            val changed = rows.filter { it.digestChanged }
            val timed = rows.filter { it.timed }
            val closures = changed.map { it.closure }.sorted()
            return RelinkSweepRow(
                member = member,
                edits = rows.groupingBy { it.shape }.eachCount().toSortedMap(),
                digestChanged = changed.size,
                raw = rows.sumOf { it.raw },
                export = rows.sumOf { it.export },
                answer = rows.sumOf { it.answer },
                stale = rows.sumOf { it.stale },
                revert = rows.sumOf { it.revert },
                outcomes = rows.groupingBy { it.outcome }.eachCount().toSortedMap(),
                revertOutcomes = rows.groupingBy { it.revertOutcome }.eachCount().toSortedMap(),
                closure = listOf(rank(closures, P50) ?: 0, rank(closures, P99) ?: 0, closures.lastOrNull() ?: 0),
                memory = memory,
                relinkMs = timed.map { it.relinkMs },
                cachedMs = timed.map { it.cachedMs },
            )
        }
    }
}

/** The state's size after a member's edits: cells, recorded reads and `LuaLinkNames` entries (a memory proxy). */
internal data class RelinkSweepMemory(
    val stateCells: Int,
    val recordedReads: Long,
    val names: Int,
)

internal const val P50 = 0.50
internal const val P99 = 0.99

/** The nearest-rank [p] quantile of [sorted]; null when empty. */
internal fun <T> rank(
    sorted: List<T>,
    p: Double,
): T? = if (sorted.isEmpty()) null else sorted[(ceil(p * sorted.size).toInt() - 1).coerceIn(0, sorted.size - 1)]

/** p50 / p99 / max of [values] in ms, as text. */
internal fun quantiles(values: List<Double>): String {
    val sorted = values.sorted()
    return "%.2f / %.2f / %.2f".format(rank(sorted, P50) ?: 0.0, rank(sorted, P99) ?: 0.0, sorted.lastOrNull() ?: 0.0)
}

/** A run's figures over every member's [rows]: the REBUILT share and the timing gates' p99s. */
internal class RelinkSweepTotal(
    private val rows: List<RelinkSweepRow>,
) {
    val edits: Int get() = rows.sumOf { it.editCount }
    val rebuilt: Int get() = rows.sumOf { it.rebuilt }

    /** The relink p99 pooled over every member, or over [member] alone (null when it has no row). */
    fun relinkP99(member: String? = null): Double? {
        val pool = rows.filter { member == null || it.member == member }
        if (pool.isEmpty()) return null
        return rank(pool.flatMap { it.relinkMs }.sorted(), P99) ?: 0.0
    }

    fun cachedP99(): Double = rank(rows.flatMap { it.cachedMs }.sorted(), P99) ?: 0.0

    fun text(): String =
        listOf(
            "members=${rows.size}",
            "edits=$edits",
            "digestChanged=${rows.sumOf { it.digestChanged }}",
            "rebuilt=$rebuilt",
            "mismatches=${rows.sumOf { it.mismatches() }}",
            "relink=${quantiles(rows.flatMap { it.relinkMs })}",
            "differ=${quantiles(rows.filter { it.member == "differ" }.flatMap { it.relinkMs })}",
            "gitsigns=${quantiles(rows.filter { it.member == "gitsigns" }.flatMap { it.relinkMs })}",
            "cached=${quantiles(rows.flatMap { it.cachedMs })}",
            "timedEdits=${rows.sumOf { it.relinkMs.size }}",
        ).joinToString(" ")
}
