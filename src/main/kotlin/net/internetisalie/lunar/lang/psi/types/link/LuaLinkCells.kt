package net.internetisalie.lunar.lang.psi.types.link

import com.intellij.openapi.diagnostic.logger
import com.intellij.openapi.vfs.VirtualFile
import com.intellij.util.indexing.FileBasedIndex

/** The five kinds of cell, in design §3.3's per-file order. */
internal enum class LuaLinkCellKind { VAR, EXPORT, GLOBAL, HOLE, PATCH }

/** One cell of [cells]: variable, hole entry, patch, or global by its position in [LuaLinkCells.globalNames]. */
internal data class LuaLinkCell(
    val cells: LuaLinkCells,
    val kind: LuaLinkCellKind,
    val index: Int,
)

/** One file's cells, written only while its SCC links (design §3.3 Cells). */
internal class LuaLinkCells(
    val file: LuaLinkFile,
) {
    private val vars = Array(file.summary.vars.size) { LuaLinkValue.EMPTY }
    private val holes = Array(file.summary.terms.size) { LuaLinkValue.EMPTY }
    val globalNames: List<String> =
        file.summary.globals.keys
            .sorted()
    private val globals = Array(globalNames.size) { LuaLinkValue.EMPTY }
    private val patches = Array(file.summary.patches.size) { LuaLinkValue.EMPTY }
    private var export = LuaLinkValue.EMPTY

    /** Variables by canonical id, the export, globals by name, hole entries in term order, then patches. */
    fun cellsOf(): List<LuaLinkCell> {
        val summary = file.summary
        val cells = mutableListOf<LuaLinkCell>()
        summary.vars.indices.forEach { cells += LuaLinkCell(this, LuaLinkCellKind.VAR, it) }
        cells += LuaLinkCell(this, LuaLinkCellKind.EXPORT, 0)
        globalNames.indices.forEach { cells += LuaLinkCell(this, LuaLinkCellKind.GLOBAL, it) }
        summary.terms.indices.filter { isHole(summary.terms[it]) }.forEach {
            cells +=
                LuaLinkCell(this, LuaLinkCellKind.HOLE, it)
        }
        summary.patches.indices.forEach { cells += LuaLinkCell(this, LuaLinkCellKind.PATCH, it) }
        return cells
    }

    fun read(cell: LuaLinkCell): LuaLinkValue =
        when (cell.kind) {
            LuaLinkCellKind.VAR -> vars.getOrElse(cell.index) { LuaLinkValue.EMPTY }
            LuaLinkCellKind.EXPORT -> export
            LuaLinkCellKind.GLOBAL -> globals.getOrElse(cell.index) { LuaLinkValue.EMPTY }
            LuaLinkCellKind.HOLE -> holes.getOrElse(cell.index) { LuaLinkValue.EMPTY }
            LuaLinkCellKind.PATCH -> patches.getOrElse(cell.index) { LuaLinkValue.EMPTY }
        }

    fun write(
        cell: LuaLinkCell,
        value: LuaLinkValue,
    ) {
        when (cell.kind) {
            LuaLinkCellKind.VAR -> vars[cell.index] = value
            LuaLinkCellKind.EXPORT -> export = value
            LuaLinkCellKind.GLOBAL -> globals[cell.index] = value
            LuaLinkCellKind.HOLE -> holes[cell.index] = value
            LuaLinkCellKind.PATCH -> patches[cell.index] = value
        }
    }

    /**
     * A copy whose values can be written without touching this one (design §3.5 State, copy-on-write), over
     * [file], which must hold this summary: a renamed file keeps its cells under its new URL.
     */
    fun copy(file: LuaLinkFile = this.file): LuaLinkCells {
        check(file.summary === this.file.summary) { "TYPE-25 link: cells copied onto another summary" }
        val copied = LuaLinkCells(file)
        vars.copyInto(copied.vars)
        holes.copyInto(copied.holes)
        globals.copyInto(copied.globals)
        patches.copyInto(copied.patches)
        copied.export = export
        return copied
    }

    /** The cell [key] names in this summary, or null when the summary no longer has it. */
    fun cellOf(
        key: Long,
        names: LuaLinkNames,
    ): LuaLinkCell? {
        val kind = LuaLinkCellKind.entries.getOrNull(LuaLinkKeys.kindOf(key)) ?: return null
        val index = LuaLinkKeys.indexOf(key)
        val position =
            when (kind) {
                LuaLinkCellKind.VAR -> index.takeIf { it < vars.size }
                LuaLinkCellKind.EXPORT -> index.takeIf { it == 0 }
                LuaLinkCellKind.GLOBAL -> globalNames.binarySearch(names.name(index)).takeIf { it >= 0 }
                LuaLinkCellKind.HOLE -> file.entryOfHole(index, names)
                LuaLinkCellKind.PATCH -> index.takeIf { it < patches.size }
            }
        return position?.let { LuaLinkCell(this, kind, it) }
    }

    /** Copies from [from] the value of each key in [kept] that both summaries have. */
    fun carry(
        from: LuaLinkCells,
        kept: Set<Long>,
        names: LuaLinkNames,
    ) {
        kept.forEach { key ->
            val source = from.cellOf(key, names) ?: return@forEach
            cellOf(key, names)?.let { write(it, from.read(source)) }
        }
    }

    companion object {
        /** [cell]'s key (design §3.5 Keys): a GLOBAL by its name's id, a HOLE by its hole text's id. */
        fun keyOf(
            cell: LuaLinkCell,
            names: LuaLinkNames,
        ): Long {
            val file = cell.cells.file
            val index =
                when (cell.kind) {
                    LuaLinkCellKind.GLOBAL -> names.id(cell.cells.globalNames[cell.index])
                    LuaLinkCellKind.HOLE -> file.holeIds(names)[cell.index]
                    else -> cell.index
                }
            return LuaLinkKeys.cell(cell.kind, file.fileId, index)
        }

        fun isHole(term: LuaSymType): Boolean =
            term is LuaSymType.Require ||
                term is LuaSymType.Global ||
                term is LuaSymType.Field ||
                term is LuaSymType.Index ||
                term is LuaSymType.Call ||
                term is LuaSymType.MethodCall
    }
}

/**
 * One session's cells (TYPE-25-02 plan, phase 2): a file's final cells once its SCC is linked, and the
 * linking SCC's working cells to its members. Every rule reads along an edge (design §3.4), so a read of
 * any other file is a defect: it is logged, and answers the empty value, or no summary.
 */
internal class LuaLinkCellStore(
    private val files: LuaLinkFiles,
) {
    private val linked = HashMap<Int, LuaLinkCells>()
    private var linking: Map<Int, LuaLinkCells> = emptyMap()

    /** Reads off the edges so far; each was logged as an error. */
    var offEdgeReads: Int = 0
        private set

    fun isLinked(fileId: Int): Boolean = fileId in linked

    /** Makes [adopted], a state's cells, readable as linked; they are never written through this store. */
    fun adopt(adopted: Collection<LuaLinkCells>) {
        adopted.forEach { linked[it.file.fileId] = it }
    }

    /** Starts linking [members]: fresh, empty working cells for each. */
    fun begin(members: List<LuaLinkFile>): List<LuaLinkCells> {
        val working = members.map { LuaLinkCells(it) }
        linking = working.associateBy { it.file.fileId }
        return working
    }

    /** Makes the linking SCC's cells final. */
    fun publish() {
        linked += linking
        linking = emptyMap()
    }

    fun variable(
        file: LuaLinkFile,
        local: Int,
    ): LuaLinkValue = readCell(file, LuaLinkCellKind.VAR, local)

    fun hole(
        file: LuaLinkFile,
        entry: Int,
    ): LuaLinkValue = readCell(file, LuaLinkCellKind.HOLE, entry)

    fun export(file: LuaLinkFile): LuaLinkValue = readCell(file, LuaLinkCellKind.EXPORT, 0)

    fun patch(
        file: LuaLinkFile,
        index: Int,
    ): LuaLinkValue = readCell(file, LuaLinkCellKind.PATCH, index)

    fun global(
        file: LuaLinkFile,
        name: String,
    ): LuaLinkValue {
        val cells = readable(file) ?: return LuaLinkValue.EMPTY
        files.recorder?.global(file.fileId, name)
        val index = cells.globalNames.binarySearch(name)
        return if (index < 0) LuaLinkValue.EMPTY else cells.read(LuaLinkCell(cells, LuaLinkCellKind.GLOBAL, index))
    }

    /** How the rules read another file's summary: only a linked file's, or a linking SCC member's. */
    fun summaryOf(file: VirtualFile): LuaLinkFile? {
        val fileId = FileBasedIndex.getFileId(file)
        if (fileId in linked || fileId in linking) return files.summary(file)
        offEdge(file.url)
        return null
    }

    private fun readCell(
        file: LuaLinkFile,
        kind: LuaLinkCellKind,
        index: Int,
    ): LuaLinkValue {
        val cells = readable(file) ?: return LuaLinkValue.EMPTY
        recordCell(file, kind, index)
        return cells.read(LuaLinkCell(cells, kind, index))
    }

    /** Records a cell read; a HOLE by its hole id, not its entry number (design §3.5 Hole keys). */
    private fun recordCell(
        file: LuaLinkFile,
        kind: LuaLinkCellKind,
        index: Int,
    ) {
        val recorder = files.recorder?.takeIf { it.isOpen } ?: return
        val key = if (kind == LuaLinkCellKind.HOLE) file.holeIds(recorder.names)[index] else index
        recorder.cell(kind, file.fileId, key)
    }

    private fun readable(file: LuaLinkFile): LuaLinkCells? {
        val cells = linked[file.fileId] ?: linking[file.fileId]
        if (cells == null) offEdge(file.url)
        return cells
    }

    private fun offEdge(url: String) {
        offEdgeReads++
        LOG.error("TYPE-25 link: a rule read $url off the file graph's edges")
    }

    private companion object {
        val LOG = logger<LuaLinkCellStore>()
    }
}
