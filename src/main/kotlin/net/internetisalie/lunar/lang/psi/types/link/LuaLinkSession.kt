package net.internetisalie.lunar.lang.psi.types.link

import com.intellij.openapi.progress.ProgressManager
import com.intellij.openapi.project.Project
import com.intellij.openapi.vfs.VirtualFile
import org.jetbrains.annotations.TestOnly
import java.util.SortedMap

/** A class's linked members, by name. */
class LuaLinkedClass(
    val name: String,
    val members: SortedMap<String, LuaLinkValue>,
)

/**
 * One query's link (TYPE-25-02 plan, phase 2): the caches of [LuaLinkFiles] and the cells of every SCC
 * it links. Nothing survives the session, so no query can publish a partly linked state. Every value it
 * returns is read out (design §3.3, Read-out absorption); the cells stay raw.
 */
internal class LuaLinkSession(
    project: Project,
    names: LuaLinkNames = LuaLinkNames(),
) {
    private val recorder = LuaLinkReadRecorder(names)
    private val files = LuaLinkFiles(project, recorder)
    private val cells = LuaLinkCellStore(files)
    private val inputs = LuaLinkInputs(files, cells)
    private val linked = mutableListOf<LuaLinkedScc>()

    val reader: LuaLinkReader = LuaLinkReader(LuaLinkEval(inputs, readOut = true))

    /** Every SCC this session linked, in link order. */
    val linkedSccs: List<LuaLinkedScc> get() = linked

    /** Reads off the file graph's edges; each was logged as an error. */
    val offEdgeReads: Int get() = cells.offEdgeReads

    /** [file]'s linked export, or null when it has no summary. */
    fun export(file: VirtualFile): LuaLinkValue? {
        recordSummaryRead(file)
        val linkFile = files.summary(file) ?: return null
        ensureLinked(file)
        return reader.readOut(cells.export(linkFile))
    }

    /** R2's value for global [name], after linking the closure of every owner of `g:<name>`. */
    fun global(name: String): LuaLinkValue {
        files.owners("g:$name").forEach { ensureLinked(it) }
        return reader.readOut(reader.global(name))
    }

    /** Class [name]'s members, after linking the closure of every owner of `c:<name>`; null when it has none. */
    fun linkedClass(name: String): LuaLinkedClass? {
        val owners = files.owners("c:$name")
        if (owners.isEmpty()) return null
        owners.forEach { ensureLinked(it) }
        return LuaLinkedClass(name, reader.classMembers(name))
    }

    /** The linked value of declaration [path] of [file], or null when its summary holds no such path. */
    fun declaration(
        file: VirtualFile,
        path: String,
    ): LuaLinkValue? {
        recordSummaryRead(file)
        val linkFile = files.summary(file) ?: return null
        recorder.named(LuaLinkEntryKind.DECL, linkFile.fileId, path)
        val term = linkFile.summary.declarations[path] ?: return null
        ensureLinked(file)
        return reader.readOut(reader.evalTerm(linkFile, term))
    }

    /** The SUMMARY read of [file], recorded only when a level is open and the file has an index id. */
    private fun recordSummaryRead(file: VirtualFile) {
        if (!recorder.isOpen) return
        linkFileId(file)?.let { recorder.entry(LuaLinkEntryKind.SUMMARY, it, 0) }
    }

    /** Every linked cell's raw value, not read out. */
    @TestOnly
    fun cellValues(): Map<LuaLinkCell, LuaLinkValue> =
        linked
            .flatMap { it.cells }
            .flatMap { fileCells -> fileCells.cellsOf().map { it to fileCells.read(it) } }
            .toMap()

    /** Links every SCC of [file]'s closure not yet linked, dependencies first, telling [LuaLinkMeter] of each. */
    fun ensureLinked(file: VirtualFile) {
        val linkFile = files.summary(file) ?: return
        if (cells.isLinked(linkFile.fileId)) return
        LuaLinkGraph.of(file, files).sccs.forEach { members ->
            ProgressManager.checkCanceled()
            if (members.any { !cells.isLinked(it) }) link(members)
        }
    }

    private fun link(members: IntArray) {
        val scc = LuaLinkScc(members.toList().mapNotNull { files.byId(it) })
        linked += LuaSccLinker().link(scc, inputs)
        LuaLinkMeter.sink?.invoke(members)
    }
}
