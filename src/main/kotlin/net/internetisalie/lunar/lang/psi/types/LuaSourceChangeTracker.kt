package net.internetisalie.lunar.lang.psi.types

import com.intellij.ide.startup.ServiceNotReadyException
import com.intellij.openapi.components.service
import com.intellij.openapi.project.DumbService
import com.intellij.openapi.project.IndexNotReadyException
import com.intellij.openapi.project.Project
import com.intellij.openapi.util.ModificationTracker
import com.intellij.openapi.util.SimpleModificationTracker
import com.intellij.psi.PsiFile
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

    fun fileChanged(url: String) {
        fileCounters.computeIfAbsent(url) { AtomicLong() }.incrementAndGet()
    }

    fun structureChanged() {
        structureEpoch.incModificationCount()
    }

    fun countOf(url: String): Long = fileCounters[url]?.get() ?: 0L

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
                lookups.any { answerOf(it.key, epoch).fingerprint != it.fingerprint }
            } catch (_: IndexNotReadyException) {
                return state.drift() + DUMB_OFFSET
            } catch (_: ServiceNotReadyException) {
                return state.drift() + DUMB_OFFSET
            }
        return state.checked(epoch, moved)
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
        val epoch = currentEpoch()
        val lookups = if (epoch == null) frame.lookups.toList() else currentAnswers(frame.lookups, epoch, sources)
        val tracked = LuaTrackedSources(sources, frame.pendingFrames.toList(), lookups)
        return LuaSourceSetTracker(this, tracked, LuaLookupState(epoch ?: Long.MIN_VALUE))
    }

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
            LuaIndexLookup(lookup.key, answer.fingerprint)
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

/** MAINT-69 design §2.3 — what one tracker depends on: source URLs, pending frames and lookups. */
internal class LuaTrackedSources(
    val urls: Set<String>,
    val pending: List<LuaTypeSourceRecorder.SourceFrame>,
    val lookups: List<LuaIndexLookup>,
)

/**
 * Design §2.2 — an unpinned snapshot's churn dependency: the counters of its recorded sources and of
 * every source its pending frames have recorded so far, the structure epoch, and the drift of its
 * index lookups (MAINT-69 design §3.6). A pending frame whose sources cannot be identified adds the
 * PSI modification count, as if it had no tracker.
 */
internal class LuaSourceSetTracker(
    private val owner: LuaSourceChangeTracker,
    private val tracked: LuaTrackedSources,
    private val lookupState: LuaLookupState,
) : ModificationTracker {
    override fun getModificationCount(): Long {
        val live = HashSet(tracked.urls)
        val liveLookups = HashSet(tracked.lookups)
        val degraded = collectPending(live, liveLookups)
        val fallback = if (degraded) owner.psiModificationCount() else 0L
        val lookupTerm = owner.lookupTerm(lookupState, liveLookups)
        return live.sumOf { owner.countOf(it) } + owner.structureCount() + lookupTerm + fallback
    }

    /**
     * Design §3.3 steps 1–3: adds every reachable pending frame's sources, and its lookups (MAINT-69
     * design §3.6 step 2); `true` when degraded.
     */
    private fun collectPending(
        live: MutableSet<String>,
        liveLookups: MutableSet<LuaIndexLookup>,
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
