package net.internetisalie.lunar.lang.psi.types.link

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

/** A linked SCC's final cells, the passes its fixpoint took, and whether it hit [LuaSccLinker.MAX_PASSES]. */
internal class LuaLinkedScc(
    val cells: List<LuaLinkCells>,
    val passes: Int,
    val capped: Boolean,
)

/** Links one SCC from scratch to its fixpoint (design §3.3, Linking an SCC); cells hold raw values, never read out. */
internal class LuaSccLinker {
    fun link(
        scc: LuaLinkScc,
        inputs: LuaLinkInputs,
    ): LuaLinkedScc {
        val working = inputs.cells.begin(scc.files)
        val order = working.flatMap { it.cellsOf() }
        val eval = LuaLinkEval(inputs, readOut = false)
        var passes = 0
        var changed: List<LuaLinkCell>
        do {
            ProgressManager.checkCanceled()
            changed = pass(order, eval)
            passes++
        } while (changed.isNotEmpty() && passes < MAX_PASSES)
        changed.forEach { it.cells.write(it, it.cells.read(it).union(LINK_CAP)) }
        inputs.cells.publish()
        return LuaLinkedScc(working, passes, changed.isNotEmpty())
    }

    /**
     * One pass in canonical order, setting each cell to `old ∪ compute(cell)`; the cells it changed. It
     * checks for cancellation per cell, as one pass over a large SCC runs for hundreds of milliseconds.
     */
    private fun pass(
        order: List<LuaLinkCell>,
        eval: LuaLinkEval,
    ): List<LuaLinkCell> {
        val changed = mutableListOf<LuaLinkCell>()
        order.forEach { cell ->
            ProgressManager.checkCanceled()
            val old = cell.cells.read(cell)
            val new = old.union(eval.compute(cell))
            if (new != old) {
                cell.cells.write(cell, new)
                changed += cell
            }
        }
        return changed
    }

    companion object {
        const val MAX_PASSES = 64
        private val LINK_CAP = LuaLinkValue.of(LuaLinkAtom.Unknown("link-cap"))
    }
}
