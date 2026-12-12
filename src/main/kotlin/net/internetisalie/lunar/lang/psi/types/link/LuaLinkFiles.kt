package net.internetisalie.lunar.lang.psi.types.link

import com.intellij.openapi.project.Project
import com.intellij.openapi.vfs.LocalFileSystem
import com.intellij.openapi.vfs.VirtualFile
import com.intellij.openapi.vfs.VirtualFileManager
import com.intellij.openapi.vfs.VirtualFileWithId
import com.intellij.util.indexing.FileBasedIndex
import net.internetisalie.lunar.lang.path.PathConfiguration
import net.internetisalie.lunar.lang.path.resolveModuleCandidates
import java.util.IdentityHashMap
import java.util.concurrent.atomic.AtomicReference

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

    private val holeIndex = AtomicReference<LuaHoleIndex?>()

    /** The entry number of [term] in the term table, or null when it is not an entry. */
    fun entryOf(term: LuaSymType): Int? = termIndex[term]

    /** Per entry, its hole text's name id under [names], or -1 for a term that is not a hole (design §3.5 Hole keys). */
    internal fun holeIds(names: LuaLinkNames): IntArray = holeIndexOf(names).ids

    /** The entry whose hole text has name id [id] under [names], or null when this summary has none. */
    internal fun entryOfHole(
        id: Int,
        names: LuaLinkNames,
    ): Int? = holeIndexOf(names).entries[id]

    private fun holeIndexOf(names: LuaLinkNames): LuaHoleIndex {
        holeIndex.get()?.takeIf { it.names === names }?.let { return it }
        return LuaHoleIndex(names, LuaLinkTermText.holeIds(summary, names)).also { holeIndex.set(it) }
    }
}

/** One summary's hole ids under one [names] table, and the entry of each id. */
private class LuaHoleIndex(
    val names: LuaLinkNames,
    val ids: IntArray,
) {
    val entries: Map<Int, Int> =
        HashMap<Int, Int>().also { map -> ids.forEachIndexed { entry, id -> if (id >= 0) map.putIfAbsent(id, entry) } }
}

/** [file]'s index id, or null for a file the index does not number (a `LightVirtualFile`), which has no summary. */
internal fun linkFileId(file: VirtualFile): Int? {
    if (file !is VirtualFileWithId) return null
    return FileBasedIndex.getFileId(file)
}

/** R1's memoized answer for one module name, and the MODULE and SUMMARY reads that answer rests on. */
internal class LuaModuleMemo(
    val file: VirtualFile?,
    val reads: LongArray,
)

/**
 * The summaries, owners and modules one link session reads, each memoized for the session (TYPE-25-02
 * plan, phase 1). Holds files only for the life of the session, which is one query.
 */
internal class LuaLinkFiles(
    private val project: Project,
    val recorder: LuaLinkReadRecorder? = null,
) {
    private val byFile = HashMap<VirtualFile, LuaLinkFile?>()
    private val byFileId = HashMap<Int, LuaLinkFile>()
    private val ownersByKey = HashMap<String, List<VirtualFile>>()
    private val modules = HashMap<String, LuaModuleMemo>()

    val targetProject: Project get() = project

    /** [file]'s summary, or null when it has none. */
    fun summary(file: VirtualFile): LuaLinkFile? =
        byFile.getOrPut(file) {
            LuaSummaries.of(file, project)?.let { summary ->
                LuaLinkFile(FileBasedIndex.getFileId(file), file.url, summary).also { byFileId[it.fileId] = it }
            }
        }

    /** The owners of [key], sorted by URL; records the OWNERS read on every call, and its answer. */
    fun owners(key: String): List<VirtualFile> {
        recorder?.named(LuaLinkEntryKind.OWNERS, 0, key)
        return ownersByKey.getOrPut(key) {
            LuaSummaries.owners(key, project).also { owners ->
                recorder?.owners?.put(key, owners.mapNotNull { linkFileId(it) }.sorted().toIntArray())
            }
        }
    }

    /** The file with id [fileId], with its summary. */
    fun byId(fileId: Int): LuaLinkFile? =
        byFileId[fileId] ?: VirtualFileManager.getInstance().findFileById(fileId)?.let { summary(it) }

    /**
     * R1: the first module candidate with a summary; source-path pattern hits first, the rest by URL. Every call,
     * hit or miss, replays the answer's reads and records the answer (design §3.5 Recorded reads).
     */
    fun module(name: String): VirtualFile? {
        val memo = modules.getOrPut(name) { moduleMemo(name) }
        recorder?.let { reads ->
            reads.replay(memo.reads)
            reads.modules[name] = memo.file?.let { linkFileId(it) } ?: -1
        }
        return memo.file
    }

    /** The answer, with its MODULE read and the SUMMARY read of each candidate examined, built with no level open. */
    private fun moduleMemo(name: String): LuaModuleMemo {
        val examined = mutableListOf<VirtualFile>()
        val found =
            orderedCandidates(name).firstOrNull { candidate ->
                examined.add(candidate) &&
                    summary(candidate) != null
            }
        val names = recorder?.names ?: return LuaModuleMemo(found, LongArray(0))
        val moduleRead = LuaLinkKeys.entry(LuaLinkEntryKind.MODULE, 0, names.id(name))
        val summaryReads =
            examined.mapNotNull { file -> linkFileId(file)?.let { LuaLinkKeys.entry(LuaLinkEntryKind.SUMMARY, it, 0) } }
        return LuaModuleMemo(found, (listOf(moduleRead) + summaryReads).toLongArray())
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
