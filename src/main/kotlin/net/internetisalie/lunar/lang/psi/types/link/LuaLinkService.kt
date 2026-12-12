package net.internetisalie.lunar.lang.psi.types.link

import com.intellij.openapi.components.service
import com.intellij.openapi.diagnostic.logger
import com.intellij.openapi.progress.ProgressManager
import com.intellij.openapi.project.DumbService
import com.intellij.openapi.project.IndexNotReadyException
import com.intellij.openapi.project.Project
import com.intellij.openapi.roots.ProjectFileIndex
import com.intellij.openapi.roots.ProjectRootManager
import com.intellij.openapi.util.ModificationTracker
import com.intellij.openapi.vfs.VirtualFile
import com.intellij.openapi.vfs.VirtualFileManager
import com.intellij.util.concurrency.ThreadingAssertions
import net.internetisalie.lunar.lang.path.PathConfiguration
import net.internetisalie.lunar.lang.psi.types.LuaSourceChangeTracker
import net.internetisalie.lunar.settings.LuaProjectSettings
import org.jetbrains.annotations.TestOnly
import java.lang.ref.WeakReference
import java.util.concurrent.atomic.AtomicReference

/** One query: the key it watches (null for a file the index does not number) and how a session answers it. */
private class LuaLinkQuery<T>(
    val key: LuaExportKey?,
    val answer: (LuaLinkSession) -> T?,
)

/** One attempt's answer and the state to publish (null: publish nothing); [retry] repeats the query once published. */
private class LuaLinkAttempt<T>(
    val value: T?,
    val state: LuaLinkState?,
    val retry: Boolean,
)

/**
 * The linker's queries (design §2, §3.5, §3.8). Each runs in the caller's read action as one attempt over the
 * published [LuaLinkState]: link the key's missing closure in a [LuaLinkSession] over the state, answer once
 * (recording the key's watch in the same level), add the new SCCs and lookups to a [LuaLinkStateBuilder], and
 * publish by `compareAndSet`; the loser retries on the winner's state. The state is immutable once built and
 * reached only through [published], so the `compareAndSet` is its only publication and guard. Null is no answer: dumb mode, a file with no
 * summary, a path its summary does not hold, or a class with no owner. Phase 3 adds change detection.
 */
class LuaLinkService(
    private val project: Project,
) {
    private val published = AtomicReference(LuaLinkState.empty())

    /** A service ordering its ranks by plain key value (the fuzzer's second order). */
    @TestOnly
    internal constructor(project: Project, byKey: Boolean) : this(project, LuaLinkState.empty(LuaLinkNames(), byKey))

    /** A service starting from [initial]. */
    @TestOnly
    internal constructor(project: Project, initial: LuaLinkState) : this(project) {
        published.set(initial)
    }

    fun export(file: VirtualFile): LuaLinkValue? {
        val key = linkFileId(file)?.let { LuaExportKey.Module(it) }
        return query(LuaLinkQuery(key) { it.export(file) })
    }

    fun global(name: String): LuaLinkValue? = query(LuaLinkQuery(LuaExportKey.Global(name)) { it.global(name) })

    fun linkedClass(name: String): LuaLinkedClass? =
        query(LuaLinkQuery(LuaExportKey.Class(name)) { it.linkedClass(name) })

    fun declaration(
        file: VirtualFile,
        path: String,
    ): LuaLinkValue? {
        val key = linkFileId(file)?.let { LuaExportKey.Declaration(it, path) }
        return query(LuaLinkQuery(key) { it.declaration(file, path) })
    }

    /** The published generation; Phase 3 adds design §3.5's change steps. */
    fun refresh(): Long {
        ThreadingAssertions.assertReadAccess()
        return published.get().generation
    }

    /** A snapshot's dependency on [keys], made with the generation [refresh] returned before its build. */
    fun readTracker(
        keys: Set<LuaExportKey>,
        generation: Long,
    ): ModificationTracker = LuaLinkReadTracker(WeakReference(this), keys.toSet(), generation)

    internal fun watchOf(key: LuaExportKey): LuaLinkWatch? = published.get().watches[key]

    /** [LuaLinkReadTracker]'s count: -1 when a key is unwatched or bumped past [generation]; never throws. */
    internal fun trackedCount(
        keys: Set<LuaExportKey>,
        generation: Long,
    ): Long {
        val watches = published.get().watches
        if (project.isDisposed ||
            keys.any { key -> watches[key].let { it == null || it.bumpedAt > generation } }
        ) {
            return -1L
        }
        val dumbCount = DumbService.getInstance(project).modificationTracker.modificationCount
        return LuaSourceChangeTracker.getInstance(project).structureCount() + dumbCount
    }

    private fun <T> query(query: LuaLinkQuery<T>): T? {
        ThreadingAssertions.assertReadAccess()
        if (DumbService.isDumb(project)) return null
        return try {
            attempts(query, overflowed = false)
        } catch (_: IndexNotReadyException) {
            null
        }
    }

    /** Attempts until one publishes or needs no publish; a lost `compareAndSet` retries after `checkCanceled()`. */
    private tailrec fun <T> attempts(
        query: LuaLinkQuery<T>,
        overflowed: Boolean,
    ): T? {
        val base = published.get()
        val attempt = LuaLinkAttempts(project, base, overflowed).run(query)
        val state = attempt.state ?: return attempt.value
        val won = published.compareAndSet(base, state)
        if (won && !attempt.retry) return attempt.value
        ProgressManager.checkCanceled()
        return attempts(query, overflowed || (won && attempt.retry))
    }

    @TestOnly
    internal fun linkedFileIds(): IntArray =
        published
            .get()
            .files.keys
            .sorted()
            .toIntArray()

    /** Every state cell's raw value, by key. */
    @TestOnly
    internal fun cellValues(): Map<Long, LuaLinkValue> {
        val state = published.get()
        return state.files.values
            .flatMap { file -> file.cells.cellsOf().map { LuaLinkCells.keyOf(it, state.names) to file.cells.read(it) } }
            .toMap()
    }

    @TestOnly
    internal fun inexactFiles(): Int =
        published
            .get()
            .files.values
            .count { !it.exact }

    /** A from-scratch session over an empty state sharing the published names, so its cell keys match [cellValues]. */
    @TestOnly
    internal fun freshSession(): LuaLinkSession {
        val state = published.get()
        return LuaLinkSession(project, LuaLinkState.empty(state.names, state.byKey))
    }

    /** The time to rank the published state's cells (design §3.5 Ranks), which Phase 2 computes only on use. */
    @TestOnly
    internal fun rankNanos(): Long {
        val state = published.get()
        val startNs = System.nanoTime()
        LuaLinkRanking.of(state.graph, state.keyOrder())
        return System.nanoTime() - startNs
    }

    /** The read graph's reads of file [fileId]'s cells, by cell key. */
    @TestOnly
    internal fun cellReads(fileId: Int): Map<Long, LongArray> =
        published
            .get()
            .graph.reads[fileId]
            .orEmpty()

    @TestOnly
    internal fun lookups(): LuaLinkLookups = published.get().lookups

    @TestOnly
    internal fun watches(): Map<LuaExportKey, LuaLinkWatch> = published.get().watches.all()

    /** The digest [LuaLinkWatching.watch] gives for [key] in a new [freshSession] that linked every state file first. */
    @TestOnly
    internal fun freshDigest(key: LuaExportKey): ByteArray {
        val session = freshSession()
        published.get().files.keys.forEach { id ->
            VirtualFileManager.getInstance().findFileById(id)?.let { session.ensureLinked(it) }
        }
        return LuaLinkWatching(session, session.recorder, 0L).watch(key).digest
    }

    companion object {
        fun getInstance(project: Project): LuaLinkService = project.service()
    }
}

/**
 * One attempt over [base] (design §3.5, the cold path): drop when the link inputs moved, link the query's
 * missing closure, add it to a builder, record the key's watch, and build the state to publish.
 */
private class LuaLinkAttempts(
    private val project: Project,
    private val base: LuaLinkState,
    private val overflowed: Boolean,
) {
    private val stamp = stampNow()

    fun <T> run(query: LuaLinkQuery<T>): LuaLinkAttempt<T> {
        val start = startState()
        return try {
            linkAndAnswer(start, query)
        } catch (overflow: LuaLinkKeyOverflow) {
            if (overflowed) throw overflow
            LOG.info("TYPE-25 link: dropped (${LuaDropCause.INDEX_OVERFLOW}): ${overflow.message}")
            LuaLinkAttempt(null, start.dropped().restamped(stamp), retry = true)
        }
    }

    /** [base], or design §3.5 Drop when the link inputs moved; a blank state needs no drop, only the new stamp. */
    private fun startState(): LuaLinkState {
        if (base.seen.inputs == stamp.inputs || base.isBlank()) return base
        LOG.info("TYPE-25 link: dropped (${LuaDropCause.INPUTS})")
        return base.dropped()
    }

    private fun <T> linkAndAnswer(
        start: LuaLinkState,
        query: LuaLinkQuery<T>,
    ): LuaLinkAttempt<T> {
        val session = LuaLinkSession(project, start)
        val (value, watched) = answered(session, start, query)
        val builder = LuaLinkStateBuilder(start)
        LuaLinkFileStates(project, start.names).addLinked(builder, session)
        val moved = start !== base || base.seen.inputs != stamp.inputs
        val changed = moved || session.linkedSccs.isNotEmpty() || !session.found.isEmpty() || watched != null
        if (!changed) return LuaLinkAttempt(value, null, retry = false)
        val generation = start.generation + if (watched?.bumped == true) 1 else 0
        watched?.let { builder.putWatch(it.key, it.at(generation)) }
        builder.seen = LuaLinkSeen(stamp.total, stamp.structure, start.seen.counts, stamp.inputs)
        return LuaLinkAttempt(value, builder.build(generation), retry = false)
    }

    /**
     * Design §3.5 Watches: the query answered once in [session]; inside one recording level, with the key's new
     * watch, when the key has none or its reads were cleared, else with no level.
     */
    private fun <T> answered(
        session: LuaLinkSession,
        start: LuaLinkState,
        query: LuaLinkQuery<T>,
    ): Pair<T?, LuaWatched?> {
        val key = query.key
        val old = key?.let { start.watches[it] }
        if (key == null || old?.reads != null) return query.answer(session) to null
        val answered = LuaLinkWatching(session, session.recorder, start.generation).answer(key, query.answer)
        return answered.value to LuaWatched(key, answered.watch, old)
    }

    private fun stampNow(): LuaLinkSeen {
        val tracker = LuaSourceChangeTracker.getInstance(project)
        val inputs =
            listOf(
                PathConfiguration.getProjectSourcePathPatterns(project).map { it.spec },
                ProjectRootManager.getInstance(project).modificationCount,
                LuaProjectSettings
                    .getInstance(project)
                    .state.targetModificationTracker.modificationCount,
            )
        return LuaLinkSeen(tracker.totalCount(), tracker.structureCount(), emptyMap(), inputs)
    }

    private companion object {
        val LOG = logger<LuaLinkService>()
    }
}

/**
 * A watch just answered for [key]: its digest and reads, and [old], the watch it replaces. It is a bump when
 * [old]'s digest differs; [at] gives it the generation it is published at, unless [old] stands unbumped.
 */
private class LuaWatched(
    val key: LuaExportKey,
    val fresh: LuaLinkWatch,
    val old: LuaLinkWatch?,
) {
    val bumped: Boolean get() = old != null && !old.digest.contentEquals(fresh.digest)

    fun at(generation: Long): LuaLinkWatch {
        val bumpedAt = if (old != null && !bumped) old.bumpedAt else generation
        return LuaLinkWatch(fresh.digest, fresh.reads, bumpedAt)
    }
}

/** [this] with [stamp]'s totals and link inputs, keeping its compared counts. */
private fun LuaLinkState.restamped(stamp: LuaLinkSeen): LuaLinkState =
    LuaLinkStateBuilder(this)
        .also { it.seen = LuaLinkSeen(stamp.total, stamp.structure, seen.counts, stamp.inputs) }
        .build(generation)

/** Builds the [LuaLinkFileState] of each file a session linked (design §3.5 State). */
private class LuaLinkFileStates(
    private val project: Project,
    private val names: LuaLinkNames,
) {
    private val tracker = LuaSourceChangeTracker.getInstance(project)
    private val fileIndex = ProjectFileIndex.getInstance(project)

    /** Adds every SCC [session] linked: its files and their cells' reads; then the session's new lookups. */
    fun addLinked(
        builder: LuaLinkStateBuilder,
        session: LuaLinkSession,
    ) {
        session.linkedSccs.forEach { scc ->
            scc.cells.forEach { builder.putFile(of(it, scc.settled)) }
            scc.reads.forEach { (cell, reads) -> builder.putReads(cell, reads) }
        }
        builder.putLookups(session.found)
    }

    private fun of(
        cells: LuaLinkCells,
        exact: Boolean,
    ): LuaLinkFileState {
        val file = cells.file
        val virtualFile = VirtualFileManager.getInstance().findFileById(file.fileId)
        return LuaLinkFileState(
            file = file,
            digest = LuaFileSummaryExternalizer.digestOf(file.summary),
            count = tracker.countOf(file.url),
            owned = virtualFile?.let { LuaSummaries.keysOf(it, project) }.orEmpty(),
            wants = LuaLinkWants.of(file.summary),
            shows = LuaLinkShows(file.fileId, file.summary, names),
            cells = cells,
            content = virtualFile != null && fileIndex.isInContent(virtualFile),
            exact = exact,
        )
    }
}
