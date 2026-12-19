package net.internetisalie.lunar.lang.psi.types

import com.intellij.ide.startup.ServiceNotReadyException
import com.intellij.openapi.components.service
import com.intellij.openapi.progress.ProgressManager
import com.intellij.openapi.project.DumbService
import com.intellij.openapi.project.IndexNotReadyException
import com.intellij.openapi.project.Project
import com.intellij.openapi.util.ModificationTracker
import com.intellij.openapi.util.SimpleModificationTracker
import com.intellij.openapi.vfs.VirtualFileManager
import com.intellij.psi.PsiFile
import com.intellij.psi.PsiManager
import com.intellij.psi.stubs.StubUpdatingIndex
import com.intellij.psi.util.PsiModificationTracker
import com.intellij.util.indexing.FileBasedIndex
import com.intellij.util.indexing.ID
import net.internetisalie.lunar.lang.indexing.LuaCatsTypeNameIndex
import net.internetisalie.lunar.lang.indexing.LuaGlobalAssignmentIndex
import net.internetisalie.lunar.lang.indexing.LuaMemberFieldIndex
import net.internetisalie.lunar.lang.indexing.LuaReceiverMemberIndex
import java.util.Collections
import java.util.IdentityHashMap
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicLong
import java.util.concurrent.atomic.AtomicReference

internal const val INDEX_COUNT = 5

internal const val DUMB_OFFSET = 1L shl 62

/**
 * MAINT-63 design §2.1 — per-URL change counters, a structure epoch and per-lookup answers, from
 * which an unpinned type snapshot's churn dependency is built ([trackerFor]). The index stamps are
 * not a count term: they are the epoch that decides when lookups are re-checked (MAINT-69 §3.3).
 *
 * Holds URL strings and longs only. [fileChanged] and [structureChanged] are lock-free and safe from
 * any thread; [LuaSourceChangePreprocessor] calls them. The counting reads run in read actions.
 */
class LuaSourceChangeTracker(
    private val targetProject: Project,
) {
    private val fileCounters = ConcurrentHashMap<String, AtomicLong>()
    private val structureEpoch = SimpleModificationTracker()
    private val stampTotal = LuaStampTotal()
    private val answerMemo = AtomicReference(LuaAnswerMemo(Long.MIN_VALUE))
    private val total = AtomicLong()

    fun fileChanged(url: String) {
        fileCounters.computeIfAbsent(url) { AtomicLong() }.incrementAndGet()
        total.incrementAndGet()
    }

    fun structureChanged() {
        structureEpoch.incModificationCount()
    }

    fun countOf(url: String): Long = fileCounters[url]?.get() ?: 0L

    /** Every [fileChanged] call so far: TYPE-25 design §3.5 step 1's fast path compares it. */
    fun totalCount(): Long = total.get()

    /** A copy of every URL's count (TYPE-25 design §3.5 step 2). */
    fun counts(): Map<String, Long> = fileCounters.mapValues { it.value.get() }

    /** File-less PSI events, file creation, deletion and rename (MAINT-63 design §3.3). */
    fun structureCount(): Long = structureEpoch.modificationCount

    /**
     * MAINT-69 design §3.3 — the stamp epoch: never decreases, and strictly increases when any index
     * stamp changes. `null` while an index is unavailable (dumb mode, or not ready).
     */
    fun currentEpoch(): Long? {
        if (DumbService.isDumb(targetProject)) return null
        return try {
            stampTotal.advance(indexStamps(), 0L)
        } catch (_: IndexNotReadyException) {
            null
        } catch (_: ServiceNotReadyException) {
            null
        }
    }

    /**
     * MAINT-69 design §3.3 — the answer to [lookupKey] at [epoch], queried once per key per epoch
     * however many snapshots recorded it. Losing the memo swap to a newer epoch reads that epoch's
     * map, whose values are the index's answer now.
     */
    fun answerOf(
        lookupKey: LuaLookupKey,
        epoch: Long,
    ): LuaLookupAnswer {
        var memo = answerMemo.get()
        if (memo.epoch != epoch) {
            answerMemo.compareAndSet(memo, LuaAnswerMemo(epoch))
            memo = answerMemo.get()
        }
        memo.values[lookupKey]?.let { return it }
        val value = LuaIndexLookups.answer(targetProject, lookupKey)
        memo.values[lookupKey] = value
        return value
    }

    /**
     * MAINT-69 design §3.4 — the per-key term of one tracker: re-fingerprints [lookups] only when the
     * epoch has moved since [state] last checked, and adds one to its drift when an answer changed.
     * No index query runs under [state]'s monitor. Dumb mode, or an unavailable index, adds
     * [DUMB_OFFSET], which no smart-mode value reaches.
     */
    fun lookupTerm(
        state: LuaLookupState,
        lookups: Collection<LuaIndexLookup>,
    ): Long {
        val epoch = currentEpoch() ?: return state.drift() + DUMB_OFFSET
        if (!state.needsCheck(epoch)) return state.drift()
        val moved =
            try {
                lookups.any { answerOf(it.key, epoch).fileIds != it.fileIds }
            } catch (_: IndexNotReadyException) {
                return state.drift() + DUMB_OFFSET
            } catch (_: ServiceNotReadyException) {
                return state.drift() + DUMB_OFFSET
            }
        return state.checked(epoch, moved)
    }

    /**
     * MAINT-67 design §3.4 — 1 once any of [reads] answers with a different fingerprint, else 0. A
     * read whose sources kept their counts is not re-resolved; one that re-resolves to the same
     * fingerprint is rebaselined, so a later check skips it. Sticky once stale, through [state].
     */
    fun doorTerm(
        state: LuaDoorState,
        reads: Collection<LuaDoorRead>,
        contextUrl: String,
    ): Long {
        if (state.isStale()) return 1L
        for (read in reads) {
            ProgressManager.checkCanceled()
            if (state.baselineOf(read).all { (url, count) -> countOf(url) == count }) continue
            if (DumbService.isDumb(targetProject) || !sameAnswer(contextUrl, read)) {
                state.markStale()
                return 1L
            }
            state.rebaseline(read, read.sources.keys.associateWith { countOf(it) })
        }
        return 0L
    }

    /**
     * MAINT-67 design §3.4 steps 4–5 — re-resolves [read]'s name from the reader's own file, with no
     * frame open, and compares fingerprints. Anything that cannot be re-resolved counts as changed.
     * `ProcessCanceledException` is not caught: the next check repeats the read.
     */
    private fun sameAnswer(
        contextUrl: String,
        read: LuaDoorRead,
    ): Boolean {
        val virtualFile = VirtualFileManager.getInstance().findFileByUrl(contextUrl) ?: return false
        val context = PsiManager.getInstance(targetProject).findFile(virtualFile) ?: return false
        val manager = LuaTypeManager.getInstance(targetProject) as? LuaTypeManagerImpl ?: return false
        val fingerprint =
            try {
                LuaTypeSourceRecorder.isolated { manager.typeFingerprint(read.name, context) }
            } catch (_: IndexNotReadyException) {
                return false
            }
        return fingerprint == read.fingerprint
    }

    fun psiModificationCount(): Long = PsiModificationTracker.getInstance(targetProject).modificationCount

    /**
     * Design §3.1: the per-source tracker for a snapshot of [psiFile] built under [frame], or `null`
     * when its sources cannot be identified, which keeps `MODIFICATION_COUNT`.
     */
    fun trackerFor(
        psiFile: PsiFile,
        frame: LuaTypeSourceRecorder.SourceFrame,
    ): ModificationTracker? {
        val ownUrl = psiFile.originalFile.virtualFile?.url ?: return null
        if (frame.unreplayedWarm.isNotEmpty()) return null
        val sources = HashSet<String>()
        sources.add(ownUrl)
        sources.addAll(frame.urls)
        sources.addAll(frame.inProgressHits)
        if (sources.any { LuaTypeSourceRecorder.isUnidentified(it) }) return null
        if (frame.coveredUrls.any { LuaTypeSourceRecorder.isUnidentified(it) }) return null
        val epoch = currentEpoch()
        val answers = LuaTrackedAnswers(trackedLookups(frame, epoch, sources), frame.doorReads.toList(), ownUrl)
        val tracked = LuaTrackedSources(sources, frame.pendingFrames.toList(), answers)
        return LuaSourceSetTracker(this, tracked, LuaLookupState(epoch ?: Long.MIN_VALUE))
    }

    /**
     * TYPE-25 risks-and-gaps Gap 2.13 — for a linked snapshot, the tracker of the index lookups its
     * build recorded (a callback's callee resolved by name, `LuaExpectedCallbackResolver`), or `null`
     * when it recorded none. It counts the files answering those lookups now and whether the set of
     * answering files moved (MAINT-69 design §3.4), and nothing else the frame recorded: what a door
     * reads is covered by the snapshot's link keys, so it re-resolves no door read and needs no context.
     */
    fun lookupTrackerFor(frame: LuaTypeSourceRecorder.SourceFrame): ModificationTracker? {
        val lookups = frame.lookups + frame.coveredLookups
        if (lookups.isEmpty()) return null
        val epoch = currentEpoch()
        val sources = HashSet<String>()
        val current = if (epoch == null) lookups.toList() else currentAnswers(lookups, epoch, sources)
        val tracked = LuaTrackedSources(sources, emptyList(), LuaTrackedAnswers(current, emptyList(), ""))
        return LuaSourceSetTracker(this, tracked, LuaLookupState(epoch ?: Long.MIN_VALUE))
    }

    /**
     * MAINT-67 design §3.5 — the frame's raw lookups re-taken as MAINT-69 does, and its covered
     * lookups re-taken at [epoch]. A file answering a covered lookup becomes one of [sources] unless
     * a door read lists it, and so does one the lookup did not record, whatever lists it.
     */
    private fun trackedLookups(
        frame: LuaTypeSourceRecorder.SourceFrame,
        epoch: Long?,
        sources: MutableSet<String>,
    ): List<LuaIndexLookup> {
        val covered = frame.coveredLookups - frame.lookups
        if (epoch == null) return frame.lookups.toList() + covered
        val raw = currentAnswers(frame.lookups, epoch, sources)
        val coveredAnswerUrls = HashSet<String>()
        val newlyAnswering = HashSet<String>()
        val coveredNow =
            covered.map { lookup ->
                ProgressManager.checkCanceled()
                val answer = answerOf(lookup.key, epoch)
                coveredAnswerUrls.addAll(answer.urls)
                newlyAnswering.addAll(urlsNotIn(answer, lookup.fileIds))
                LuaIndexLookup(lookup.key, answer.fileIds)
            }
        coveredAnswerUrls.removeAll(frame.coveredUrls)
        sources.addAll(coveredAnswerUrls)
        sources.addAll(newlyAnswering)
        return raw + coveredNow
    }

    /** The answering files whose id the lookup did not record (MAINT-67 design §3.5). */
    private fun urlsNotIn(
        answer: LuaLookupAnswer,
        recorded: List<Int>,
    ): List<String> = answer.urls.filterIndexed { index, _ -> answer.fileIds[index] !in recorded }

    /**
     * MAINT-69 design §3.5 step 2 — every lookup the frame holds, made or replayed, re-taken at
     * [epoch] in the build's own read action, with its answering files added to [sources]. A lookup
     * replayed from a pinned frame can carry a fingerprint from an older epoch; copied, it would
     * differ from the index at every later epoch move.
     */
    private fun currentAnswers(
        lookups: Collection<LuaIndexLookup>,
        epoch: Long,
        sources: MutableSet<String>,
    ): List<LuaIndexLookup> =
        lookups.map { lookup ->
            val answer = answerOf(lookup.key, epoch)
            sources.addAll(answer.urls)
            LuaIndexLookup(lookup.key, answer.fileIds)
        }

    private fun indexStamps(): LongArray =
        longArrayOf(
            stampOf(StubUpdatingIndex.INDEX_ID),
            stampOf(LuaGlobalAssignmentIndex.KEY),
            stampOf(LuaCatsTypeNameIndex.KEY),
            stampOf(LuaReceiverMemberIndex.KEY),
            stampOf(LuaMemberFieldIndex.KEY),
        )

    private fun <K, V> stampOf(id: ID<K, V>): Long =
        FileBasedIndex.getInstance().getIndexModificationStamp(id, targetProject)

    companion object {
        fun getInstance(project: Project): LuaSourceChangeTracker = project.service()
    }
}

/**
 * MAINT-69 design §2.3 — what one tracker depends on: source URLs, pending frames, and the answers
 * it re-checks (MAINT-67 design §2.4).
 */
internal class LuaTrackedSources(
    val urls: Set<String>,
    val pending: List<LuaTypeSourceRecorder.SourceFrame>,
    val answers: LuaTrackedAnswers,
)

/**
 * MAINT-67 design §2.4 — the answers one tracker re-checks: index lookups, and type-door reads,
 * re-resolved from the file at [contextUrl].
 */
internal class LuaTrackedAnswers(
    val lookups: List<LuaIndexLookup>,
    val doorReads: List<LuaDoorRead>,
    val contextUrl: String,
)

/**
 * Design §2.2 — an unpinned snapshot's churn dependency: the counters of its recorded sources and of
 * every source its pending frames have recorded so far, the structure epoch, the drift of its
 * index lookups (MAINT-69 design §3.6), and whether a door read changed (MAINT-67 design §3.4). A
 * pending frame whose sources cannot be identified adds the PSI modification count, as if it had no
 * tracker.
 */
internal class LuaSourceSetTracker(
    private val owner: LuaSourceChangeTracker,
    private val tracked: LuaTrackedSources,
    private val lookupState: LuaLookupState,
) : ModificationTracker {
    private val doorState = LuaDoorState()

    override fun getModificationCount(): Long {
        val live = HashSet(tracked.urls)
        val liveLookups = HashSet(tracked.answers.lookups)
        val liveDoorReads = HashSet(tracked.answers.doorReads)
        val degraded = collectPending(live, liveLookups, liveDoorReads)
        val fallback = if (degraded) owner.psiModificationCount() else 0L
        val lookupTerm = owner.lookupTerm(lookupState, liveLookups)
        val doorTerm = owner.doorTerm(doorState, liveDoorReads, tracked.answers.contextUrl)
        return live.sumOf { owner.countOf(it) } + owner.structureCount() + lookupTerm + doorTerm + fallback
    }

    /**
     * Design §3.3 steps 1–3: adds every reachable pending frame's sources, and its lookups (MAINT-69
     * design §3.6 step 2) and door reads (MAINT-67 design §3.4); `true` when degraded.
     */
    private fun collectPending(
        live: MutableSet<String>,
        liveLookups: MutableSet<LuaIndexLookup>,
        liveDoorReads: MutableSet<LuaDoorRead>,
    ): Boolean {
        val visited = Collections.newSetFromMap(IdentityHashMap<LuaTypeSourceRecorder.SourceFrame, Boolean>())
        val work = ArrayDeque(tracked.pending)
        var degraded = false
        while (work.isNotEmpty()) {
            val frame = work.removeLast()
            if (!visited.add(frame)) continue
            if (frame.unreplayedWarm.isNotEmpty()) degraded = true
            live.addAll(frame.urls)
            live.addAll(frame.inProgressHits)
            liveLookups.addAll(frame.lookups)
            liveLookups.addAll(frame.coveredLookups)
            liveDoorReads.addAll(frame.doorReads)
            if (frame.coveredUrls.any { LuaTypeSourceRecorder.isUnidentified(it) }) degraded = true
            work.addAll(frame.pendingFrames.toList())
        }
        return degraded || live.any { LuaTypeSourceRecorder.isUnidentified(it) }
    }
}

/**
 * MAINT-69 design §2.3 — when one tracker last checked its lookups, and how often an answer had
 * moved: [drift] never decreases, and goes up by at most one per epoch.
 */
class LuaLookupState(
    private var validatedEpoch: Long,
) {
    private var drift = 0L

    @Synchronized
    fun drift(): Long = drift

    @Synchronized
    fun needsCheck(epoch: Long): Boolean = epoch > validatedEpoch

    /** Design §3.4 step 5. */
    @Synchronized
    fun checked(
        epoch: Long,
        moved: Boolean,
    ): Long {
        if (epoch > validatedEpoch) {
            if (moved) drift += 1
            validatedEpoch = epoch
        }
        return drift
    }
}

/**
 * MAINT-67 design §2.4 — one tracker's door-read baselines, and whether a door read has changed,
 * which is sticky. Every member holds the monitor; no index is queried under it.
 */
class LuaDoorState {
    private val baselines = HashMap<LuaDoorRead, Map<String, Long>>()
    private var stale = false

    @Synchronized
    fun isStale(): Boolean = stale

    @Synchronized
    fun markStale() {
        stale = true
    }

    /** The counts [read] was last verified at: rebaselined, else those it was recorded with. */
    @Synchronized
    fun baselineOf(read: LuaDoorRead): Map<String, Long> = baselines[read] ?: read.sources

    @Synchronized
    fun rebaseline(
        read: LuaDoorRead,
        counts: Map<String, Long>,
    ) {
        baselines[read] = counts
    }
}

/** MAINT-69 design §2.3 — one epoch's memoized lookup answers. */
internal class LuaAnswerMemo(
    val epoch: Long,
) {
    val values: ConcurrentHashMap<LuaLookupKey, LuaLookupAnswer> = ConcurrentHashMap()
}

/**
 * Design §2.2a — turns the index stamps into a total that never repeats an earlier value once any
 * stamp has changed, even when a stamp goes down (risks Risk 1.3).
 */
internal class LuaStampTotal {
    private val lastStamps = LongArray(INDEX_COUNT)
    private var offset = 0L
    private var highWater = Long.MIN_VALUE

    @Synchronized
    fun advance(
        stamps: LongArray,
        shared: Long,
    ): Long {
        val changed = !stamps.contentEquals(lastStamps)
        var total = shared + offset + stamps.sum()
        if (changed && total <= highWater) {
            offset += highWater + 1 - total
            total = highWater + 1
        }
        stamps.copyInto(lastStamps)
        highWater = maxOf(highWater, total)
        return total
    }
}
