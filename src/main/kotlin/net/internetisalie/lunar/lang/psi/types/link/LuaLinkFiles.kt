package net.internetisalie.lunar.lang.psi.types.link

import com.intellij.openapi.project.Project
import com.intellij.openapi.vfs.LocalFileSystem
import com.intellij.openapi.vfs.VirtualFile
import com.intellij.openapi.vfs.VirtualFileManager
import com.intellij.util.indexing.FileBasedIndex
import net.internetisalie.lunar.lang.path.PathConfiguration
import net.internetisalie.lunar.lang.path.resolveModuleCandidates
import java.util.IdentityHashMap

/** One file's summary as the linker reads it: its id, URL, term index and patch keys. */
class LuaLinkFile(
    val fileId: Int,
    val url: String,
    val summary: LuaFileSummary,
) {
    private val termIndex: IdentityHashMap<LuaSymType, Int> =
        IdentityHashMap<LuaSymType, Int>().also { index -> summary.terms.forEachIndexed { i, term -> index[term] = i } }

    /** Each patch's index key (design §3.4 Keys), or null for a patch filed under none. */
    val patchKeys: List<String?> = summary.patches.map { patch -> LuaPatchKeys.keyOf(patch) { summary.vars[it] } }

    /** The entry number of [term] in the term table, or null when it is not an entry. */
    fun entryOf(term: LuaSymType): Int? = termIndex[term]
}

/**
 * The summaries, owners and modules one link session reads, each memoized for the session (TYPE-25-02
 * plan, phase 1). Holds files only for the life of the session, which is one query.
 */
internal class LuaLinkFiles(
    private val project: Project,
) {
    private val byFile = HashMap<VirtualFile, LuaLinkFile?>()
    private val byFileId = HashMap<Int, LuaLinkFile>()
    private val ownersByKey = HashMap<String, List<VirtualFile>>()
    private val modules = HashMap<String, VirtualFile?>()

    val targetProject: Project get() = project

    /** [file]'s summary, or null when it has none. */
    fun summary(file: VirtualFile): LuaLinkFile? =
        byFile.getOrPut(file) {
            LuaSummaries.of(file, project)?.let { summary ->
                LuaLinkFile(FileBasedIndex.getFileId(file), file.url, summary).also { byFileId[it.fileId] = it }
            }
        }

    /** The owners of [key], sorted by URL. */
    fun owners(key: String): List<VirtualFile> = ownersByKey.getOrPut(key) { LuaSummaries.owners(key, project) }

    /** The file with id [fileId], with its summary. */
    fun byId(fileId: Int): LuaLinkFile? =
        byFileId[fileId] ?: VirtualFileManager.getInstance().findFileById(fileId)?.let { summary(it) }

    /** R1: the first module candidate with a summary; source-path pattern hits first, the rest by URL. */
    fun module(name: String): VirtualFile? =
        modules.getOrPut(name) {
            val candidates = orderedCandidates(name)
            candidates.firstOrNull { summary(it) != null }
        }

    private fun orderedCandidates(name: String): List<VirtualFile> {
        val patternHits =
            PathConfiguration.getProjectSourcePathPatterns(project).mapNotNull {
                LocalFileSystem.getInstance().findFileByPath(it.interpolate(name))
            }
        val all = resolveModuleCandidates(project, name).mapNotNull { it.virtualFile }.toList()
        val rest = all.filter { it !in patternHits }.sortedBy { it.url }
        return patternHits.filter { it in all } + rest
    }
}
