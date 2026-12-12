package net.internetisalie.lunar.lang.psi.types.link

import com.intellij.openapi.diagnostic.logger
import com.intellij.openapi.progress.ProgressManager

/** An SCC's members, by URL. */
internal class LuaLinkScc(
    val files: List<LuaLinkFile>,
)

/** What an SCC's link reads: the session's summaries and its cells. */
internal class LuaLinkInputs(
    val files: LuaLinkFiles,
    val cells: LuaLinkCellStore,
)

/** One union pass: the cells it changed, and whether `compute(cell)` equalled the cell's value for every cell. */
internal class LuaLinkPass(
    val changed: List<LuaLinkCell>,
    val exact: Boolean,
)

/** A settle's rounds, whether it settled, and its time; skipped is 0 rounds, settled. */
internal class LuaSettle(
    val rounds: Int,
    val settled: Boolean,
    val nanos: Long,
) {
    companion object {
        val SKIPPED = LuaSettle(0, true, 0L)
    }
}

/** A union fixpoint's passes, whether it hit [LuaSccLinker.MAX_PASSES], and each cell's last reads by key. */
internal class LuaLinkFixpoint(
    val passes: Int,
    val capped: Boolean,
    val reads: Map<Long, LongArray>,
)

/** A linked SCC's final cells, its fixpoint, and its settle (design §3.3, Settling an SCC). */
internal class LuaLinkedScc(
    val cells: List<LuaLinkCells>,
    private val fixpoint: LuaLinkFixpoint,
    private val settle: LuaSettle,
) {
    val passes: Int get() = fixpoint.passes
    val capped: Boolean get() = fixpoint.capped
    val settled: Boolean get() = settle.settled
    val settleRounds: Int get() = settle.rounds
    val settleNs: Long get() = settle.nanos

    /** Each cell's reads in its last kept evaluation, by cell key (design §3.5 Recorded reads). */
    val reads: Map<Long, LongArray> get() = fixpoint.reads
}

/** One SCC's link in progress: its canonical cell order, its evaluator, and each cell's reads so far by key. */
private class LuaSccRun(
    val order: List<LuaLinkCell>,
    val eval: LuaLinkEval,
) {
    val reads = HashMap<Long, LongArray>()
    private val recorder: LuaLinkReadRecorder? = eval.recorder

    /** `compute(cell)`, its reads recorded by the cell's key. */
    fun compute(cell: LuaLinkCell): LuaLinkValue {
        val active = recorder ?: return eval.compute(cell)
        val key = LuaLinkCells.keyOf(cell, active.names)
        active.begin()
        try {
            return eval.compute(cell)
        } finally {
            reads[key] = active.end()
        }
    }
}

/**
 * Links one SCC from scratch to its fixpoint (design §3.3, Linking an SCC); cells hold raw values, never read out.
 * [withSettle] is false only in tests that search for the settle's falsifier (TYPE-25-04 Phase 3).
 */
internal class LuaSccLinker(
    private val withSettle: Boolean = true,
) {
    fun link(
        scc: LuaLinkScc,
        inputs: LuaLinkInputs,
    ): LuaLinkedScc {
        val working = inputs.cells.begin(scc.files)
        val run = LuaSccRun(working.flatMap { it.cellsOf() }, LuaLinkEval(inputs, readOut = false))
        val (last, passes) = fixpoint(run, 0)
        val capped = last.changed.isNotEmpty()
        val settle = if (capped || last.exact || !withSettle) LuaSettle.SKIPPED else settle(run, scc)
        last.changed.forEach { it.cells.write(it, it.cells.read(it).union(LINK_CAP)) }
        inputs.cells.publish()
        return LuaLinkedScc(working, LuaLinkFixpoint(passes, capped, run.reads), settle)
    }

    /** Union passes until one changes nothing or [MAX_PASSES] have run; the last pass and the pass count. */
    private tailrec fun fixpoint(
        run: LuaSccRun,
        done: Int,
    ): Pair<LuaLinkPass, Int> {
        ProgressManager.checkCanceled()
        val pass = pass(run)
        val passes = done + 1
        return if (pass.changed.isEmpty() || passes >= MAX_PASSES) pass to passes else fixpoint(run, passes)
    }

    /**
     * One pass in canonical order, setting each cell to `old ∪ compute(cell)`; the cells it changed. It
     * checks for cancellation per cell, as one pass over a large SCC runs for hundreds of milliseconds.
     */
    private fun pass(run: LuaSccRun): LuaLinkPass {
        val changed = mutableListOf<LuaLinkCell>()
        val exact =
            run.order.fold(true) { exact, cell ->
                ProgressManager.checkCanceled()
                val old = cell.cells.read(cell)
                val computed = run.compute(cell)
                val new = old.union(computed)
                if (new != old) {
                    cell.cells.write(cell, new)
                    changed += cell
                }
                exact && computed == old
            }
        return LuaLinkPass(changed, exact)
    }

    /**
     * Design §3.3, Settling an SCC: rounds setting each cell to `compute(cell)` until one changes nothing, at
     * most [MAX_SETTLE_ROUNDS]; unsettled restores the union values and the reads saved before it.
     */
    private fun settle(
        run: LuaSccRun,
        scc: LuaLinkScc,
    ): LuaSettle {
        val startNs = System.nanoTime()
        val values = run.order.map { it.cells.read(it) }
        val reads = HashMap(run.reads)
        val quiet = (1..MAX_SETTLE_ROUNDS).firstOrNull { !settleRound(run) }
        if (quiet == null) {
            run.order.forEachIndexed { i, cell -> cell.cells.write(cell, values[i]) }
            run.reads.clear()
            run.reads.putAll(reads)
            LOG.warn("TYPE-25 link: SCC of ${scc.files.firstOrNull()?.url} did not settle")
        }
        return LuaSettle(quiet ?: MAX_SETTLE_ROUNDS, quiet != null, System.nanoTime() - startNs)
    }

    /** One settle round in canonical order; whether it changed a cell. */
    private fun settleRound(run: LuaSccRun): Boolean =
        run.order.fold(false) { changed, cell ->
            ProgressManager.checkCanceled()
            val computed = run.compute(cell)
            val differs = computed != cell.cells.read(cell)
            if (differs) cell.cells.write(cell, computed)
            changed || differs
        }

    companion object {
        const val MAX_PASSES = 64
        const val MAX_SETTLE_ROUNDS = 8
        private val LINK_CAP = LuaLinkValue.of(LuaLinkAtom.Unknown("link-cap"))
        private val LOG = logger<LuaSccLinker>()
    }
}
