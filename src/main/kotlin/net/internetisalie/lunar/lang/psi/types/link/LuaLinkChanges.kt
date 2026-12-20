package net.internetisalie.lunar.lang.psi.types.link

import com.intellij.openapi.project.Project
import com.intellij.openapi.roots.ProjectFileIndex
import com.intellij.openapi.vfs.VirtualFile
import com.intellij.openapi.vfs.VirtualFileManager
import com.intellij.openapi.vfs.newvfs.ManagingFS

/**
 * What design §3.5 steps 2 and 3 found: the cells to seed, the cells removed, the dirty entries, and how many
 * changed state files passed cutoff 1.
 */
internal class LuaRelinkSeeds(
    val seeds: LongArray,
    val removed: LongArray,
    val dirtyEntries: LongArray,
    val changedFiles: Int,
)

/** A drop decided while finding changes (design §3.5 steps 2 and 3). */
private class LuaChangeDrop(
    val dropCause: LuaDropCause,
) : RuntimeException(dropCause.name, null, false, false)

/** What steps 2 and 3 collect while they walk the changed files. */
private class LuaChangeSet(
    val structureMoved: Boolean,
) {
    val seeds = HashSet<Long>()
    val removed = HashSet<Long>()
    val dirty = HashSet<Long>()
    val suspect = HashSet<Long>()
    val changedIds = HashSet<Int>()
    val newWants = mutableListOf<LuaLinkWants>()
    var changedFiles = 0
}

/**
 * Design §3.5 steps 2 and 3 over [builder], whose `seen` is already the new stamp: finds the changed files,
 * applies cutoff 1, replaces or deletes changed state files, checks changed files outside the state against
 * `wanted`, `named` and `filed`, takes the suspect lookups again, checks the changed files' new wants, and collects the
 * seeds. [seeds] returns null on a drop, whose cause is then [drop].
 */
internal class LuaLinkChanges(
    private val project: Project,
    private val builder: LuaLinkStateBuilder,
) {
    private val base = builder.base
    private val names = base.names
    private val set = LuaChangeSet(builder.seen.structure != base.seen.structure)
    private val diff = LuaFileDiff(names, set)
    private val nextGeneration = base.generation + 1

    /** The drop's cause, once [seeds] returned null. */
    var drop: LuaDropCause? = null
        private set

    /** Whether step 2 bumped a watch, so the state moves to the next generation. */
    var bumped: Boolean = false
        private set

    fun seeds(): LuaRelinkSeeds? =
        try {
            detect()
        } catch (dropped: LuaChangeDrop) {
            drop = dropped.dropCause
            null
        }

    private fun detect(): LuaRelinkSeeds {
        val changedUrls = changedUrls()
        stateFiles(changedUrls)
        outsideFiles(changedUrls)
        if (set.structureMoved) outsideSummaryReaders()
        builder.clearNoSummary(set.changedIds, set.structureMoved)
        LuaLookupRetake(project, builder, LuaChangeReaders(builder, set)).run()
        val seeds = set.seeds + (set.removed + set.dirty).flatMap { builder.readersOf(it) }
        return LuaRelinkSeeds(
            seeds.filter { builder.fileOf(LuaLinkKeys.fileOf(it)) != null }.sorted().toLongArray(),
            set.removed.sorted().toLongArray(),
            set.dirty.sorted().toLongArray(),
            set.changedFiles,
        )
    }

    /** The URLs whose count differs from the seen one, absent being 0 (step 2). */
    private fun changedUrls(): Set<String> {
        val seen = base.seen.counts
        return builder.seen.counts
            .filter { (url, count) -> count != (seen[url] ?: 0L) }
            .keys
    }

    /** Every changed state file; on a structure move every state file, after the URL-order check. */
    private fun stateFiles(changedUrls: Set<String>) {
        val states = builder.fileStates()
        if (set.structureMoved) {
            checkUrlOrder(states)
            states.forEach { stateFileChanged(it) }
        } else {
            states.filter { it.file.url in changedUrls }.forEach { stateFileChanged(it) }
        }
    }

    /** Step 2: a structure move that puts the state files in another URL order drops (URL_ORDER). */
    private fun checkUrlOrder(states: List<LuaLinkFileState>) {
        val urls = states.mapNotNull { state -> fileOf(state.file.fileId)?.let { state.file to it.url } }
        val before = urls.sortedBy { it.first.url }.map { it.first.fileId }
        val after = urls.sortedBy { it.second }.map { it.first.fileId }
        if (before != after) throw LuaChangeDrop(LuaDropCause.URL_ORDER)
    }

    /** Steps 2 and 3 for one changed state file: deleted, clean by cutoff 1, or replaced. */
    private fun stateFileChanged(state: LuaLinkFileState) {
        val id = state.file.fileId
        set.changedIds += id
        set.suspect += LuaLinkKeys.entry(LuaLinkEntryKind.SUMMARY, id, 0)
        state.owned.forEach { set.suspect += ownersEntry(it) }
        val file = fileOf(id) ?: return deleted(state)
        LuaSummaries.keysOf(file, project).forEach { set.suspect += ownersEntry(it) }
        if (set.structureMoved && isInContent(file) != state.content) throw LuaChangeDrop(LuaDropCause.CONTENT_ROOTS)
        val summary = LuaSummaries.of(file, project) ?: return deleted(state)
        val digest = LuaFileSummaryExternalizer.digestOf(summary)
        if (digest.contentEquals(state.digest)) clean(state, file) else replaced(state, file, summary)
    }

    /** Cutoff 1: the file keeps its cells; its count and URL are recorded. */
    private fun clean(
        state: LuaLinkFileState,
        file: VirtualFile,
    ) {
        val count = countOf(file.url)
        if (file.url == state.file.url) return builder.recount(state.file.fileId, count)
        val moved = LuaLinkFile(state.file.fileId, file.url, state.file.summary)
        builder.putFile(state.with(file = moved, cells = state.cells.copy(moved), count = count))
    }

    /** Step 3: new file state and cells; a cell whose key and definition are unchanged keeps its value and reads. */
    private fun replaced(
        state: LuaLinkFileState,
        file: VirtualFile,
        summary: LuaFileSummary,
    ) {
        val linkFile = LuaLinkFile(state.file.fileId, file.url, summary)
        val shows = LuaLinkShows(linkFile.fileId, summary, names)
        val kept = shows.definitions.filter { (key, text) -> state.shows.definitions[key] == text }.keys
        val cells = LuaLinkCells(linkFile).also { it.carry(state.cells, kept, names) }
        val digest = LuaFileSummaryExternalizer.digestOf(summary)
        val owned = LuaSummaries.keysOf(file, project)
        val wants = LuaLinkWants.of(summary)
        val next =
            LuaLinkFileState(
                linkFile,
                digest,
                countOf(file.url),
                owned,
                wants,
                shows,
                cells,
                state.content,
                state.exact,
            )
        diff.replaced(state, next)
        builder.putFile(next)
        set.removed.forEach { builder.removeReads(it) }
        set.newWants += wants
        set.changedFiles++
    }

    /** Step 3: a deleted file's cells are removed, and every entry of its last renderings is dirty. */
    private fun deleted(state: LuaLinkFileState) {
        builder.removeFile(state.file.fileId)
        state.shows.definitions.keys.forEach {
            set.removed += it
            builder.removeReads(it)
        }
        diff.deleted(state)
        set.changedFiles++
    }

    /** Step 2 for every changed file outside the state: `wanted` drops; `named` and `filed` bump. */
    private fun outsideFiles(changedUrls: Set<String>) {
        val stateUrls =
            base.files.values
                .map { it.file.url }
                .toSet()
        val outside =
            changedUrls
                .filter { it !in stateUrls }
                .mapNotNull { VirtualFileManager.getInstance().findFileByUrl(it) }
                .filter { file -> linkFileId(file)?.let { builder.fileOf(it) == null } == true }
        outside.forEach { outsideFileChanged(it) }
    }

    private fun outsideFileChanged(file: VirtualFile) {
        val id = linkFileId(file) ?: return
        set.changedIds += id
        val keys = LuaSummaries.keysOf(file, project)
        set.suspect += LuaLinkKeys.entry(LuaLinkEntryKind.SUMMARY, id, 0)
        keys.forEach { set.suspect += ownersEntry(it) }
        if (keys.any { builder.wanted(it) > 0 }) throw LuaChangeDrop(LuaDropCause.OWNER_OUTSIDE)
        bump(keys.flatMap { builder.namedWatches(it) } + builder.filedWatches(id))
    }

    /**
     * Step 2 on a structure move: every watch with a SUMMARY read of a file outside the state is bumped, since a
     * rename can gain or lose a summary without moving the file's count.
     */
    private fun outsideSummaryReaders() {
        val summaryKind = LuaLinkKeys.kindOf(LuaLinkKeys.entry(LuaLinkEntryKind.SUMMARY, 0, 0))
        val readsOutside = { read: Long ->
            LuaLinkKeys.kindOf(read) == summaryKind && builder.fileOf(LuaLinkKeys.fileOf(read)) == null
        }
        bump(builder.watches().filterValues { watch -> watch.reads?.any(readsOutside) == true }.keys)
    }

    /** Bumps each watch of [keys] to the next generation, clearing its reads. */
    private fun bump(keys: Collection<LuaExportKey>) {
        keys.toSet().forEach {
            builder.bumpWatch(it, nextGeneration)
            bumped = true
        }
    }

    private fun ownersEntry(indexKey: String): Long = LuaLinkKeys.entry(LuaLinkEntryKind.OWNERS, 0, names.id(indexKey))

    private fun countOf(url: String): Long = builder.seen.counts[url] ?: 0L

    private fun isInContent(file: VirtualFile): Boolean = ProjectFileIndex.getInstance(project).isInContent(file)

    private fun fileOf(fileId: Int): VirtualFile? = ManagingFS.getInstance().findFileById(fileId)
}

/**
 * Design §3.5 step 3, Lookups: takes every suspect entry again from the index, through a [LuaLinkFiles] over
 * an empty state (no lookups, no `noSummary`), and replaces it. A changed file's SUMMARY entry is suspect, so a
 * module answer that examined it is taken again. Then the changed files' new wants are checked, resolved the
 * same way. [readers] is built after every step 2 bump.
 */
private class LuaLookupRetake(
    project: Project,
    private val builder: LuaLinkStateBuilder,
    private val readers: LuaChangeReaders,
) {
    private val names = builder.base.names
    private val set = readers.set
    private val files =
        LuaLinkFiles(project, LuaLinkReadRecorder(names), LuaLinkState.empty(names, builder.base.byKey))

    fun run() {
        val keys = builder.suspectLookups(set.suspect + set.dirty, set.structureMoved)
        keys.forEach { key ->
            when (key) {
                is LuaLookupKey.Owners -> owners(key.key)
                is LuaLookupKey.Module -> module(key.name)
            }
        }
        set.newWants.forEach { checkWants(it) }
    }

    private fun owners(key: String) {
        val memo = indexedOwners(key)
        val entry = LuaLinkKeys.entry(LuaLinkEntryKind.OWNERS, 0, names.id(key))
        if (memo.ids.any { builder.fileOf(it) == null }) return outside(entry) { builder.replaceOwners(key, null) }
        if (builder.ownersOf(key)?.ids?.contentEquals(memo.ids) != true) set.dirty += entry
        builder.replaceOwners(key, memo)
    }

    private fun module(name: String) {
        val memo = indexedModule(name)
        val entry = LuaLinkKeys.entry(LuaLinkEntryKind.MODULE, 0, names.id(name))
        if (memo.fileId >= 0 && builder.fileOf(memo.fileId) == null) {
            return outside(entry) { builder.replaceModule(name, null) }
        }
        if (builder.moduleOf(name)?.fileId != memo.fileId) set.dirty += entry
        builder.replaceModule(name, memo)
    }

    /** An answer naming a file outside the state drops when its entry has a reader, else it is removed. */
    private fun outside(
        entry: Long,
        remove: () -> Unit,
    ) {
        if (readers.has(entry)) throw LuaChangeDrop(LuaDropCause.OWNER_OUTSIDE)
        remove()
    }

    /** Step 3: a new want naming an owner or a module outside the state drops (OWNER_OUTSIDE). */
    private fun checkWants(wants: LuaLinkWants) {
        val outsideKey = wants.keys.any { key -> indexedOwners(key).ids.any { builder.fileOf(it) == null } }
        val outsideModule =
            wants.modules.any { name -> indexedModule(name).fileId.let { it >= 0 && builder.fileOf(it) == null } }
        if (outsideKey || outsideModule) throw LuaChangeDrop(LuaDropCause.OWNER_OUTSIDE)
    }

    private fun indexedOwners(key: String): LuaOwnersMemo {
        files.owners(key)
        return checkNotNull(files.found.owners[key]) { "TYPE-25 link: no owners entry for $key" }
    }

    private fun indexedModule(name: String): LuaModuleMemo {
        files.module(name)
        return checkNotNull(files.found.modules[name]) { "TYPE-25 link: no modules entry for $name" }
    }
}

/**
 * Design §3.5 step 3: a key "has a reader" when a cell's reads, a watch's reads in the builder after step 2's
 * bumps, or a changed file's new wants hold it.
 */
private class LuaChangeReaders(
    private val builder: LuaLinkStateBuilder,
    val set: LuaChangeSet,
) {
    private val watchReads: Set<Long> by lazy(LazyThreadSafetyMode.NONE) {
        builder.watches().values.flatMapTo(HashSet()) { it.reads?.asList().orEmpty() }
    }

    fun has(key: Long): Boolean = builder.readersOf(key).isNotEmpty() || key in watchReads || isWanted(key)

    /** Whether an OWNERS or MODULE entry is named by a changed file's new wants. */
    private fun isWanted(key: Long): Boolean {
        val kind = LuaLinkKeys.kindOf(key)
        if (kind != OWNERS_KIND && kind != MODULE_KIND) return false
        val name = builder.base.names.name(LuaLinkKeys.indexOf(key))
        return set.newWants.any { if (kind == OWNERS_KIND) name in it.keys else name in it.modules }
    }

    private companion object {
        val OWNERS_KIND = LuaLinkKeys.kindOf(LuaLinkKeys.entry(LuaLinkEntryKind.OWNERS, 0, 0))
        val MODULE_KIND = LuaLinkKeys.kindOf(LuaLinkKeys.entry(LuaLinkEntryKind.MODULE, 0, 0))
    }
}

/** Design §3.5 step 3's dirty entries and seeds, from a file's old and new renderings. */
private class LuaFileDiff(
    private val names: LuaLinkNames,
    private val set: LuaChangeSet,
) {
    /** Changed or added cells are seeds, missing ones removed, and every entry whose rendering moved is dirty. */
    fun replaced(
        old: LuaLinkFileState,
        new: LuaLinkFileState,
    ) {
        val id = new.file.fileId
        new.shows.definitions.forEach { (key, text) -> if (old.shows.definitions[key] != text) set.seeds += key }
        set.removed += old.shows.definitions.keys - new.shows.definitions.keys
        set.dirty += differing(old.shows.structs, new.shows.structs)
        set.dirty += differing(old.shows.patchKeys, new.shows.patchKeys)
        set.dirty += differing(old.shows.declarations, new.shows.declarations)
        set.dirty += differing(old.shows.classes, new.shows.classes).map { named(LuaLinkEntryKind.CLASS, id, it) }
        set.dirty += differing(old.shows.aliases, new.shows.aliases).map { named(LuaLinkEntryKind.ALIAS, id, it) }
        val globals = (old.shows.globals - new.shows.globals) + (new.shows.globals - old.shows.globals)
        set.dirty += globals.map { named(LuaLinkEntryKind.GLOBAL_DECL, id, it) }
        val owned = (old.owned - new.owned) + (new.owned - old.owned)
        set.dirty += owned.map { named(LuaLinkEntryKind.OWNERS, 0, it) }
    }

    /** Every entry of a deleted file's last renderings, OWNERS of each key it owned, and its SUMMARY. */
    fun deleted(old: LuaLinkFileState) {
        val id = old.file.fileId
        set.changedIds += id
        set.dirty += old.shows.structs.keys + old.shows.patchKeys.keys + old.shows.declarations.keys
        set.dirty +=
            old.shows.classes.keys
                .map { named(LuaLinkEntryKind.CLASS, id, it) }
        set.dirty +=
            old.shows.aliases.keys
                .map { named(LuaLinkEntryKind.ALIAS, id, it) }
        set.dirty += old.shows.globals.map { named(LuaLinkEntryKind.GLOBAL_DECL, id, it) }
        set.dirty += old.owned.map { named(LuaLinkEntryKind.OWNERS, 0, it) }
        set.dirty += LuaLinkKeys.entry(LuaLinkEntryKind.SUMMARY, id, 0)
    }

    private fun named(
        kind: LuaLinkEntryKind,
        fileId: Int,
        name: String,
    ): Long = LuaLinkKeys.entry(kind, fileId, names.id(name))

    private fun <K> differing(
        old: Map<K, String>,
        new: Map<K, String>,
    ): Set<K> = (old.keys + new.keys).filterTo(HashSet()) { old[it] != new[it] }
}
