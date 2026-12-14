package net.internetisalie.lunar.lang.psi.types.link

import com.intellij.openapi.components.service
import com.intellij.openapi.diagnostic.logger
import com.intellij.openapi.progress.ProgressManager
import com.intellij.openapi.project.DumbService
import com.intellij.openapi.project.IndexNotReadyException
import com.intellij.openapi.project.Project
import com.intellij.openapi.util.ModificationTracker
import com.intellij.openapi.vfs.VirtualFile
import com.intellij.openapi.vfs.VirtualFileManager
import com.intellij.util.concurrency.ThreadingAssertions
import net.internetisalie.lunar.lang.psi.types.LuaSourceChangeTracker
import org.jetbrains.annotations.TestOnly
import java.lang.ref.WeakReference
import java.util.concurrent.atomic.AtomicReference

/** One query: the key it watches (null for a file the index does not number) and how a session answers it. */
private class LuaLinkQuery<T>(
    val key: LuaExportKey?,
    val answer: (LuaLinkSession) -> T?,
)

/** A query's answer and the state it was answered over: the state it published, else the one it started from. */
private class LuaQueryResult<T>(
    val value: T?,
    val state: LuaLinkState,
)

/**
 * One attempt's answer and the state to publish (null: publish nothing); [retry] repeats the query once
 * published; [report] is the refresh's, told to [LuaLinkMeter.relinkSink] once the state is published.
 */
private class LuaLinkAttempt<T>(
    val value: T?,
    val state: LuaLinkState?,
    val retry: Boolean,
    val report: LuaRelinkReport? = null,
) {
    /** This attempt with [report], the refresh's that preceded it. */
    fun reported(report: LuaRelinkReport?): LuaLinkAttempt<T> = LuaLinkAttempt(value, state, retry, report)
}

/**
 * The linker's queries (design §2, §3.5, §3.8). Each runs in the caller's read action as one attempt over the
 * published [LuaLinkState]: link the key's missing closure in a [LuaLinkSession] over the state, answer once
 * (recording the key's watch in the same level), add the new SCCs and lookups to a [LuaLinkStateBuilder], and
 * publish by `compareAndSet`; the loser retries on the winner's state. The state is immutable once built and
 * reached only through [published], so the `compareAndSet` is its only publication and guard. Null is no answer: dumb mode, a file with no
 * summary, a path its summary does not hold, or a class with no owner. Every query and [refresh] first runs
 * design §3.5's change steps ([LuaLinkRefresh]), published with the query's own additions.
 */
class LuaLinkService internal constructor(
    private val project: Project,
    initial: LuaLinkState,
    settle: Boolean,
) {
    private val published = AtomicReference(initial)
    private val run = LuaLinkRun(project, settle)

    constructor(project: Project) : this(project, LuaLinkState.empty(), settle = true)

    /** A service ordering its ranks by plain key value when [byKey] (the fuzzer's second order); [settle] false skips every settle. */
    @TestOnly
    internal constructor(project: Project, byKey: Boolean, settle: Boolean = true) :
        this(project, LuaLinkState.empty(LuaLinkNames(), byKey), settle)

    /** A service starting from [initial]. */
    @TestOnly
    internal constructor(project: Project, initial: LuaLinkState) : this(project, initial, settle = true)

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

    /**
     * Design §3.5 steps 1 to 6, published by `compareAndSet`; the published generation. Dumb mode, or an index
     * not ready, publishes nothing and returns the published generation.
     */
    fun refresh(): Long {
        ThreadingAssertions.assertReadAccess()
        if (DumbService.isDumb(project)) return published.get().generation
        return try {
            refreshAttempts()
        } catch (_: IndexNotReadyException) {
            published.get().generation
        }
    }

    /** Refreshes until a publish wins or nothing changed; a lost `compareAndSet` retries after `checkCanceled()`. */
    private tailrec fun refreshAttempts(): Long {
        val base = published.get()
        val refreshed = LuaLinkRefresh(run, base).refreshed(run.stamp())
        if (refreshed.state === base) return base.generation
        if (published.compareAndSet(base, refreshed.state)) {
            refreshed.report?.let { LuaLinkMeter.relinkSink?.invoke(it) }
            return refreshed.state.generation
        }
        ProgressManager.checkCanceled()
        return refreshAttempts()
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
            attempts(query, overflowed = false).value
        } catch (_: IndexNotReadyException) {
            null
        }
    }

    /**
     * Design §3.7, Conversion and Conversion cache: [key]'s answer converted by [convert] in the session that
     * answered it, cached on the state it was answered over. A hit on the published state's cache, after
     * [refresh], is the answer with no query; null in dumb mode or with the index not ready.
     */
    internal fun converted(
        key: LuaExportKey,
        convert: (Any, LuaLinkReader) -> Any?,
    ): Any? {
        ThreadingAssertions.assertReadAccess()
        if (DumbService.isDumb(project)) return null
        refresh()
        published.get().conversions[key]?.let { return it.value }
        val answer = LuaLinkWatching.answerOf(key)
        val query =
            LuaLinkQuery(key) { session -> answer(session)?.let { LuaLinkMapped(it, convert(it, session.reader)) } }
        val result =
            try {
                attempts(query, overflowed = false)
            } catch (_: IndexNotReadyException) {
                return null
            }
        val fresh = LuaLinkConverted(result.value?.mapped)
        return (result.state.conversions.putIfAbsent(key, fresh) ?: fresh).value
    }

    /** R1's module file for [name], resolved by a query that publishes the lookup; null for none. */
    internal fun moduleFile(name: String): VirtualFile? =
        module(name)?.takeIf { it >= 0 }?.let { VirtualFileManager.getInstance().findFileById(it) }

    /** Attempts until one publishes or needs no publish; a lost `compareAndSet` retries after `checkCanceled()`. */
    private tailrec fun <T> attempts(
        query: LuaLinkQuery<T>,
        overflowed: Boolean,
    ): LuaQueryResult<T> {
        val base = published.get()
        val attempt = LuaLinkAttempts(run, base, overflowed).run(query)
        val state = attempt.state ?: return LuaQueryResult(attempt.value, base)
        val won = published.compareAndSet(base, state)
        if (won) attempt.report?.let { LuaLinkMeter.relinkSink?.invoke(it) }
        if (won && !attempt.retry) return LuaQueryResult(attempt.value, state)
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
        return run.session(LuaLinkState.empty(state.names, state.byKey))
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

    /** The relink's key order over the published state (design §3.5 Key order). */
    @TestOnly
    internal fun keyOrder(): Comparator<Long> {
        val state = published.get()
        return if (state.byKey) LuaLinkKeyOrder.BY_KEY else LuaLinkKeyOrder(state.names) { state.files[it]?.file }
    }

    /** The published name table's name of [id] (a GLOBAL or HOLE cell key's index). */
    @TestOnly
    internal fun nameOf(id: Int): String = published.get().names.name(id)

    /** The published state's recorded reads over every cell (the relink sweep's memory proxy). */
    @TestOnly
    internal fun recordedReads(): Long =
        published
            .get()
            .graph.reads.values
            .sumOf { shard -> shard.values.sumOf { it.size.toLong() } }

    /** The published name table's size (the relink sweep's memory proxy). */
    @TestOnly
    internal fun nameCount(): Int = published.get().names.size()

    /** R1's answer for module [name] (its file id, -1 for none), resolved by a query that publishes the lookup. */
    internal fun module(name: String): Int? = query(LuaLinkQuery(null) { it.moduleFileId(name) })

    @TestOnly
    internal fun publishedState(): LuaLinkState = published.get()

    /** Forgets every link: the project service is shared by the tests of one light project. */
    @TestOnly
    internal fun resetForTest() = published.set(LuaLinkState.empty())

    /** A reader over the published state, to render the service's answers. */
    @TestOnly
    internal fun publishedReader(): LuaLinkReader = run.session(published.get()).reader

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
 * One attempt over [base] (design §3.5): the change steps ([LuaLinkRefresh]), then the query's missing closure
 * linked and added to a builder, the key's watch recorded, and the state to publish built.
 */
private class LuaLinkAttempts(
    private val run: LuaLinkRun,
    private val base: LuaLinkState,
    private val overflowed: Boolean,
) {
    fun <T> run(query: LuaLinkQuery<T>): LuaLinkAttempt<T> {
        val refreshed = LuaLinkRefresh(run, base).refreshed(run.stamp())
        val start = refreshed.state
        val attempt: LuaLinkAttempt<T> =
            try {
                linkAndAnswer(start, query)
            } catch (overflow: LuaLinkKeyOverflow) {
                if (overflowed) throw overflow
                LOG.info("TYPE-25 link: dropped (${LuaDropCause.INDEX_OVERFLOW}): ${overflow.message}")
                LuaLinkAttempt(null, start.dropped(), retry = true)
            }
        return attempt.reported(refreshed.report)
    }

    private fun <T> linkAndAnswer(
        start: LuaLinkState,
        query: LuaLinkQuery<T>,
    ): LuaLinkAttempt<T> {
        val session = run.session(start)
        val (value, watched) = answered(session, start, query)
        val builder = LuaLinkStateBuilder(start)
        LuaLinkFileStates(run.project, start.names).addLinked(builder, session)
        val changed = start !== base || session.linkedSccs.isNotEmpty() || !session.found.isEmpty() || watched != null
        if (!changed) return LuaLinkAttempt(value, null, retry = false)
        val generation = start.generation + if (watched?.bumped == true) 1 else 0
        watched?.let { builder.putWatch(it.key, it.at(generation)) }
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
