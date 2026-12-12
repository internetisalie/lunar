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

/** A session's new lookup entries (design §3.5 Lookups), which its attempt adds to the state it publishes. */
internal class LuaLinkFound(
    val owners: Map<String, LuaOwnersMemo>,
    val modules: Map<String, LuaModuleMemo>,
    val noSummary: Set<Int>,
) {
    fun isEmpty(): Boolean = owners.isEmpty() && modules.isEmpty() && noSummary.isEmpty()
}

/**
 * The summaries, owners and modules one link session reads (TYPE-25-02 plan, phase 1), answered from [base]'s
 * files and lookups first, then from the session's own new entries, then from the index (design §3.5
 * Lookups). Holds files only for the life of the session, which is one query.
 */
internal class LuaLinkFiles(
    private val project: Project,
    val recorder: LuaLinkReadRecorder? = null,
    private val base: LuaLinkState = LuaLinkState.empty(),
) {
    private val byFile = HashMap<VirtualFile, LuaLinkFile?>()
    private val byFileId = HashMap<Int, LuaLinkFile>()
    private val ownersFound = HashMap<String, LuaOwnersMemo>()
    private val modulesFound = HashMap<String, LuaModuleMemo>()
    private val noSummaryFound = HashSet<Int>()

    val targetProject: Project get() = project

    /** The session's new lookup entries. */
    val found: LuaLinkFound get() = LuaLinkFound(ownersFound, modulesFound, noSummaryFound)

    /** [file]'s summary, or null when it has none. */
    fun summary(file: VirtualFile): LuaLinkFile? {
        val id = linkFileId(file)
        id?.let { base.files[it]?.file }?.let { return it }
        return byFile.getOrPut(file) { indexed(file, id) }
    }

    /** [file]'s summary from the index, unless the base knows it has none; a null adds [id] to `noSummary`. */
    private fun indexed(
        file: VirtualFile,
        id: Int?,
    ): LuaLinkFile? {
        if (id != null && id in base.lookups.noSummary) return null
        val summary = LuaSummaries.of(file, project)
        if (summary == null) {
            id?.let { noSummaryFound += it }
            return null
        }
        return LuaLinkFile(FileBasedIndex.getFileId(file), file.url, summary).also { byFileId[it.fileId] = it }
    }

    /** The owners of [key], sorted by URL; records the OWNERS read on every call. */
    fun owners(key: String): List<VirtualFile> {
        recorder?.named(LuaLinkEntryKind.OWNERS, 0, key)
        return filesOf(base.lookups.owners(key)) ?: filesOf(ownersFound[key]) ?: indexedOwners(key)
    }

    private fun indexedOwners(key: String): List<VirtualFile> {
        val owners = LuaSummaries.owners(key, project)
        val reads = recorder?.names?.let { longArrayOf(LuaLinkKeys.entry(LuaLinkEntryKind.OWNERS, 0, it.id(key))) }
        ownersFound[key] = LuaOwnersMemo(owners.mapNotNull { linkFileId(it) }.toIntArray(), reads ?: NO_READS)
        return owners
    }

    /** [memo]'s owners, or null for no entry or one with an id that has no file (a miss). */
    private fun filesOf(memo: LuaOwnersMemo?): List<VirtualFile>? {
        val ids = memo?.ids ?: return null
        val owners = ids.asList().mapNotNull { fileOf(it) }
        return owners.takeIf { it.size == ids.size }
    }

    /** The file with id [fileId], with its summary. */
    fun byId(fileId: Int): LuaLinkFile? =
        base.files[fileId]?.file ?: byFileId[fileId] ?: fileOf(fileId)?.let { summary(it) }

    /**
     * R1: the first module candidate with a summary; source-path pattern hits first, the rest by URL. Every call,
     * hit or miss, replays the answer's reads (design §3.5 Recorded reads).
     */
    fun module(name: String): VirtualFile? {
        val answer = moduleOf(base.lookups.module(name)) ?: moduleOf(modulesFound[name]) ?: indexedModule(name)
        recorder?.replay(answer.memo.reads)
        return answer.file
    }

    /** [memo]'s answer, or null for no entry or one whose id has no file (a miss). */
    private fun moduleOf(memo: LuaModuleMemo?): LuaModuleAnswer? {
        if (memo == null) return null
        if (memo.fileId < 0) return LuaModuleAnswer(memo, null)
        return fileOf(memo.fileId)?.let { LuaModuleAnswer(memo, it) }
    }

    /** The answer, with its MODULE read and the SUMMARY read of each candidate examined, built with no level open. */
    private fun indexedModule(name: String): LuaModuleAnswer {
        val examined = mutableListOf<VirtualFile>()
        val found =
            orderedCandidates(name).firstOrNull { candidate ->
                examined.add(candidate) &&
                    summary(candidate) != null
            }
        val memo = LuaModuleMemo(found?.let { linkFileId(it) } ?: -1, moduleReads(name, examined))
        modulesFound[name] = memo
        return LuaModuleAnswer(memo, found)
    }

    private fun moduleReads(
        name: String,
        examined: List<VirtualFile>,
    ): LongArray {
        val names = recorder?.names ?: return NO_READS
        val moduleRead = LuaLinkKeys.entry(LuaLinkEntryKind.MODULE, 0, names.id(name))
        val summaryReads =
            examined.mapNotNull { file -> linkFileId(file)?.let { LuaLinkKeys.entry(LuaLinkEntryKind.SUMMARY, it, 0) } }
        return (listOf(moduleRead) + summaryReads).toLongArray()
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

    private fun fileOf(fileId: Int): VirtualFile? = VirtualFileManager.getInstance().findFileById(fileId)

    private companion object {
        val NO_READS = LongArray(0)
    }
}

/** One module lookup's entry and the file it resolves to now. */
private class LuaModuleAnswer(
    val memo: LuaModuleMemo,
    val file: VirtualFile?,
)
