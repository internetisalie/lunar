package net.internetisalie.lunar.lang.psi.types.link

import com.intellij.openapi.progress.ProgressManager
import com.intellij.openapi.project.Project
import com.intellij.openapi.vfs.VirtualFile
import java.util.SortedMap

/** A class's linked members, by name. */
class LuaLinkedClass(
    val name: String,
    val members: SortedMap<String, LuaLinkValue>,
)

/**
 * One query's link (TYPE-25-02 plan, phase 2): the caches of [LuaLinkFiles] and the cells of every SCC
 * it links. Nothing survives the session, so no query can publish a partly linked state.
 */
internal class LuaLinkSession(
    project: Project,
) {
    private val files = LuaLinkFiles(project)
    private val cells = LuaLinkCellStore(files)
    private val inputs = LuaLinkInputs(files, cells)
    private val linked = mutableListOf<LuaLinkedScc>()

    val reader: LuaLinkReader = LuaLinkReader(LuaLinkEval(inputs))

    /** Every SCC this session linked, in link order. */
    val linkedSccs: List<LuaLinkedScc> get() = linked

    /** Reads off the file graph's edges; each was logged as an error. */
    val offEdgeReads: Int get() = cells.offEdgeReads

    /** [file]'s linked export, or null when it has no summary. */
    fun export(file: VirtualFile): LuaLinkValue? {
        val linkFile = files.summary(file) ?: return null
        ensureLinked(file)
        return cells.export(linkFile)
    }

    /** R2's value for global [name], after linking the closure of every owner of `g:<name>`. */
    fun global(name: String): LuaLinkValue {
        files.owners("g:$name").forEach { ensureLinked(it) }
        return reader.global(name)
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
        val linkFile = files.summary(file) ?: return null
        val term = linkFile.summary.declarations[path] ?: return null
        ensureLinked(file)
        return reader.evalTerm(linkFile, term)
    }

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
