package net.internetisalie.lunar.lang.psi.types.link

import com.intellij.openapi.progress.ProgressManager
import com.intellij.openapi.project.Project
import com.intellij.openapi.vfs.VirtualFile
import com.intellij.openapi.vfs.VirtualFileManager
import org.jetbrains.annotations.TestOnly
import java.util.SortedMap

/** A class's linked members, by name, and its shape (design §3.7, Class shape). */
class LuaLinkedClass(
    val name: String,
    val members: SortedMap<String, LuaLinkValue>,
    val shape: LuaLinkedClassShape,
)

/** A class's bases, cut to a DAG (design §3.7, Cycle cut), its generics, and its alias target when it is an alias. */
class LuaLinkedClassShape(
    val bases: List<String>,
    val generics: LuaLinkedGenerics,
    val alias: LuaLinkValue?,
)

/** A class's generic names, and each field typed by one of them, as field to generic name. */
class LuaLinkedGenerics(
    val names: List<String>,
    val fields: SortedMap<String, String>,
)

/**
 * One query's link (TYPE-25-02 plan, phase 2): the caches of [LuaLinkFiles] and the cells of every SCC
 * it links, over [base]'s cells, which it reads as linked and never writes (design §3.5 State). Nothing
 * survives the session, so no query can publish a partly linked state. Every value it returns is read out
 * (design §3.3, Read-out absorption); the cells stay raw. [settle] false skips every SCC's settle (tests only).
 */
internal class LuaLinkSession(
    project: Project,
    base: LuaLinkState,
    private val settle: Boolean = true,
) {
    /** A from-scratch session: an empty state around [names]. */
    constructor(
        project: Project,
        names: LuaLinkNames = LuaLinkNames(),
    ) : this(project, LuaLinkState.empty(names, byKey = false))

    /** What this session's queries and links read (design §3.5 Recorded reads). */
    val recorder = LuaLinkReadRecorder(base.names)
    private val files = LuaLinkFiles(project, recorder, base)
    private val cells = LuaLinkCellStore(files).also { store -> store.adopt(base.files.values.map { it.cells }) }
    private val inputs = LuaLinkInputs(files, cells)
    private val linked = mutableListOf<LuaLinkedScc>()

    val reader: LuaLinkReader = LuaLinkReader(LuaLinkEval(inputs, readOut = true))

    /** The lookup entries this session resolved that its base did not hold (design §3.5 Lookups). */
    val found: LuaLinkFound get() = files.found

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

    /** Class [name]'s members, after [linkClass]; null when it has no owner of `c:<name>`. */
    fun linkedClass(name: String): LuaLinkedClass? {
        if (files.owners("c:$name").isEmpty()) return null
        linkClass(name)
        return LuaLinkedClass(name, reader.classMembers(name), reader.classShape(name))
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

    /** R1's answer for module [name]: its file id, or -1 for none. */
    fun moduleFileId(name: String): Int = files.module(name)?.let { linkFileId(it) } ?: -1

    /** Every linked cell's raw value, not read out. */
    @TestOnly
    fun cellValues(): Map<LuaLinkCell, LuaLinkValue> =
        linked
            .flatMap { it.cells }
            .flatMap { fileCells -> fileCells.cellsOf().map { it to fileCells.read(it) } }
            .toMap()

    /** Every linked cell's raw value by key (design §3.5 Keys), not read out. */
    @TestOnly
    fun cellValuesByKey(): Map<Long, LuaLinkValue> = cellValues().mapKeys { LuaLinkCells.keyOf(it.key, recorder.names) }

    /** Links the closure [key]'s answer reads, so it can then be answered inside one read level (design §3.5 Watches). */
    fun linkFor(key: LuaExportKey) {
        when (key) {
            is LuaExportKey.Module -> fileOf(key.fileId)?.let { ensureLinked(it) }
            is LuaExportKey.Declaration -> fileOf(key.fileId)?.takeIf { holds(it, key.path) }?.let { ensureLinked(it) }
            is LuaExportKey.Global -> files.owners("g:${key.name}").forEach { ensureLinked(it) }
            is LuaExportKey.Class -> linkClass(key.name)
        }
    }

    /**
     * Links the closure of every owner of `c:<name>`, and of every owner of `pg:<name>`, whose functions the class
     * lists: a file that declares the class does not want them (BUG-164).
     */
    private fun linkClass(name: String) {
        files.owners("c:$name").forEach { ensureLinked(it) }
        files.owners("pg:$name").forEach { ensureLinked(it) }
    }

    /** Whether [file]'s summary holds declaration [path], as [declaration] checks before it links. */
    private fun holds(
        file: VirtualFile,
        path: String,
    ): Boolean =
        files
            .summary(file)
            ?.summary
            ?.declarations
            ?.containsKey(path) == true

    private fun fileOf(fileId: Int): VirtualFile? = VirtualFileManager.getInstance().findFileById(fileId)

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
        val result = LuaSccLinker(settle).link(scc, inputs)
        linked += result
        LuaLinkMeter.sink?.invoke(members)
        LuaLinkMeter.linkedSink?.invoke(result)
    }
}
