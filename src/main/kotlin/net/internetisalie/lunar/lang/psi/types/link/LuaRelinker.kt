package net.internetisalie.lunar.lang.psi.types.link

import com.intellij.openapi.progress.ProgressManager
import java.util.PriorityQueue

/** How a relink orders its cells, and whether it settles (false only in tests, TYPE-25-04 Phase 3). */
internal class LuaRelinkPolicy(
    val order: Comparator<Long>,
    val settle: Boolean,
)

/** A relink's evaluations, its closure, the closure cells whose value moved, the drop's cause, if any, and its ranks. */
internal class LuaRelinkOutcome(
    val evaluated: Int,
    val closure: LongArray,
    val changed: LongArray,
    val drop: LuaDropCause?,
    val ranks: Map<Long, Int>,
)

/**
 * Design §3.5 The relink (DR-14's rule): the reader closure of the seeds restarts from empty and is re-derived
 * by a union fixpoint in (rank, key order), then settled; the ranks are the closure's own (§3.5 Ranks). [inputs] reads the state being built: its files, its
 * lookups and every file's cells; the closure's files are written through [builder]'s writable copies. Every
 * evaluation records its reads into [builder]'s read graph.
 */
internal class LuaRelinker(
    private val builder: LuaLinkStateBuilder,
    private val inputs: LuaLinkInputs,
    private val policy: LuaRelinkPolicy,
) {
    private val names = builder.base.names
    private var ranks: Map<Long, Int> = emptyMap()
    private val eval = LuaLinkEval(inputs, readOut = false)
    private val recorder = checkNotNull(inputs.files.recorder) { "TYPE-25 link: a relink records its reads" }
    private val order: Comparator<Long> =
        compareBy<Long> { rankOf(it) }.then(policy.order)
    private val cells = HashMap<Long, LuaLinkCell>()
    private val closureReaders = HashMap<Long, MutableSet<Long>>()
    private val evals = HashMap<Long, Int>()
    private var evaluated = 0

    fun relink(seeds: LuaRelinkSeeds): LuaRelinkOutcome {
        val closure = closureOf(seeds.seeds)
        ranks = LuaLinkRanking.of(closure, builder::readsOf, policy.order).rank
        resolve(closure)
        val before = closure.associateWith { baseValue(it) }
        cells.values.forEach { it.cells.write(it, LuaLinkValue.EMPTY) }
        closure.forEach { key -> indexReads(key, builder.readsOf(key), add = true) }
        val drop = rederive(closure) ?: settle(closure) ?: capsHit()
        val changed = closure.filter { key -> cells[key]?.let { it.cells.read(it) } != before[key] }
        return LuaRelinkOutcome(evaluated, closure.sorted().toLongArray(), changed.sorted().toLongArray(), drop, ranks)
    }

    /** Step 1: the transitive reader closure of [seeds] over cell readers, ignoring values. */
    private fun closureOf(seeds: LongArray): Set<Long> {
        val closure = HashSet<Long>()
        val stack = ArrayDeque<Long>()
        seeds.forEach { if (closure.add(it)) stack.addLast(it) }
        while (stack.isNotEmpty()) {
            builder.readersOf(stack.removeLast()).forEach { if (closure.add(it)) stack.addLast(it) }
        }
        return closure
    }

    /** Each closure key's cell, in a writable copy of its file's cells, which [inputs] then reads. */
    private fun resolve(closure: Set<Long>) {
        val written =
            closure.map { LuaLinkKeys.fileOf(it) }.distinct().mapNotNull { fileId ->
                builder.writableCells(fileId)?.let { fileId to it }
            }
        inputs.cells.adopt(written.map { it.second })
        val byFile = written.toMap()
        closure.forEach { key -> byFile[LuaLinkKeys.fileOf(key)]?.cellOf(key, names)?.let { cells[key] = it } }
    }

    /** The published state's value of [key], or empty for a cell it does not have. */
    private fun baseValue(key: Long): LuaLinkValue {
        val baseCells = builder.base.files[LuaLinkKeys.fileOf(key)]?.cells ?: return LuaLinkValue.EMPTY
        return baseCells.cellOf(key, names)?.let { baseCells.read(it) } ?: LuaLinkValue.EMPTY
    }

    /** Step 2: a priority queue of the closure; each value becomes `old ∪ computed`, a change enqueuing its readers. */
    private fun rederive(closure: Set<Long>): LuaDropCause? {
        val queue = PriorityQueue(order)
        val queued = HashSet<Long>()
        closure.forEach { if (queued.add(it)) queue.add(it) }
        while (queue.isNotEmpty()) {
            val key = queue.poll()
            queued.remove(key)
            val cell = cells[key] ?: continue
            if (builder.fileOf(LuaLinkKeys.fileOf(key))?.exact == false) return LuaDropCause.INEXACT
            val count = (evals[key] ?: 0) + 1
            evals[key] = count
            if (count > MAX_EVALS) return LuaDropCause.EVAL_CAP
            val old = cell.cells.read(cell)
            val new = old.union(compute(key, cell))
            if (new == old) continue
            cell.cells.write(cell, new)
            closureReaders[key]?.forEach { if (queued.add(it)) queue.add(it) }
        }
        return null
    }

    /** Step 3 (`Dr08B.settle`): up to [SETTLE_OUTER] times, rounds until one changes nothing; settled when none did. */
    private fun settle(closure: Set<Long>): LuaDropCause? {
        if (!policy.settle) return null
        val ordered = closure.filter { it in cells }.sortedWith(order)
        repeat(SETTLE_OUTER) { if (!settleRounds(ordered)) return null }
        return LuaDropCause.SETTLE
    }

    /** At most [SETTLE_ROUNDS] rounds setting each cell to `compute(cell)`, until one changes nothing; whether any changed. */
    private fun settleRounds(ordered: List<Long>): Boolean {
        val quiet = (1..SETTLE_ROUNDS).firstOrNull { !settleRound(ordered) }
        return quiet != 1
    }

    private fun settleRound(ordered: List<Long>): Boolean =
        ordered.fold(false) { changed, key ->
            val cell = cells.getValue(key)
            val computed = compute(key, cell)
            val differs = computed != cell.cells.read(cell)
            if (differs) cell.cells.write(cell, computed)
            changed || differs
        }

    /** Step 4's other drops: a combination count past the cap, or a read off the file graph's edges. */
    private fun capsHit(): LuaDropCause? =
        when {
            eval.combinationCapHits > 0 -> LuaDropCause.COMBINATION_CAP
            inputs.cells.offEdgeReads > 0 -> LuaDropCause.OFF_EDGE
            else -> null
        }

    /** `compute(cell)` over the current cells, its reads replacing the cell's old ones. */
    private fun compute(
        key: Long,
        cell: LuaLinkCell,
    ): LuaLinkValue {
        ProgressManager.checkCanceled()
        evaluated++
        recorder.begin()
        var reads = LuaLinkReadRecorder.EMPTY
        val value =
            try {
                eval.compute(cell)
            } finally {
                reads = recorder.end()
            }
        indexReads(key, builder.readsOf(key), add = false)
        indexReads(key, reads, add = true)
        builder.putReads(key, reads)
        return value
    }

    private fun rankOf(key: Long): Int = ranks[key] ?: Int.MAX_VALUE

    /** Adds or removes [key] as a reader of each closure cell in [reads]. */
    private fun indexReads(
        key: Long,
        reads: LongArray?,
        add: Boolean,
    ) {
        reads?.forEach { read ->
            if (read !in cells) return@forEach
            if (add) closureReaders.getOrPut(read) { HashSet() } += key else closureReaders[read]?.remove(key)
        }
    }

    companion object {
        const val MAX_EVALS = 64
        const val SETTLE_OUTER = 4
        const val SETTLE_ROUNDS = 8
    }
}
