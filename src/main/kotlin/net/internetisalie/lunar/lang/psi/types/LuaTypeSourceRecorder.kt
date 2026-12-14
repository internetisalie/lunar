package net.internetisalie.lunar.lang.psi.types

import com.intellij.openapi.project.Project
import com.intellij.psi.PsiFile
import net.internetisalie.lunar.lang.psi.types.link.LuaExportKey
import java.util.Collections
import java.util.WeakHashMap
import java.util.concurrent.ConcurrentHashMap

/**
 * TYPE-11 §2.1 / §3.1 — records, for the duration of one `buildSnapshot`, every file whose content
 * was consumed to answer a cross-file type question **and every point at which the answer to that
 * question was unknown**.
 *
 * The second half is the whole reason this is not a set of URLs. A frame that is empty because a
 * resolution answered nothing is indistinguishable, to a reader of [SourceFrame.urls] alone, from a
 * frame that is empty because nothing was consumed — and the first was measured shipping a stale
 * type four separate ways (design §1.8 B1/B4, §1.10 V1/V2). Each of the four non-`urls` sets exists
 * for one of those measured shapes, so "sources unknown" can be told apart from "no sources".
 *
 * A frame holds `String` URLs only, never `VirtualFile` or `PsiFile` references (engineering
 * contract §4). [snapshotFrames] is keyed on a [LuaTypes] snapshot — not a framework object —
 * through a [WeakHashMap], so a discarded snapshot takes its frame with it.
 *
 * Threading: the frame **stack** is a [ThreadLocal] and needs no synchronization of its own.
 * [snapshotFrames] does: a read action is *shared*, not exclusive, so any number of pooled threads
 * hold one concurrently, and `WeakHashMap` mutates on lookup while expunging stale entries. It is
 * wrapped in [Collections.synchronizedMap] for exactly the reason the three sibling caches in
 * `LuaTypeManagerImpl` are (`LuaTypeManagerImpl.kt:39`, `:51`, `:63`).
 */
object LuaTypeSourceRecorder {
    /**
     * One `buildSnapshot`'s worth of recorded provenance.
     *
     * @property urls files whose content was consumed.
     * @property absences `"global:<name>"` / `"module:<name>"` — a resolution that answered nothing,
     *   so a declaration written later would change the answer (design §1.8 B1, §1.12).
     * @property unreplayedWarm a memoized answer served warm whose recorded frame was gone, so its
     *   sources cannot be replayed (design §1.8 B4, §3.6).
     * @property inProgressHits a nested `forFile` served from a build still in flight on this
     *   thread, whose frame is incomplete by construction (design §1.10 V1).
     * @property rescuedGlobals a global the project scope did not answer and the all-scope fallback
     *   did, which a later project declaration out-ranks (design §1.10 V2).
     * @property pendingFrames the frames of in-progress builds this build read, held by identity
     *   and still filling: what they consume later is consumed by this build too (MAINT-63 §3.2).
     * @property lookups the index lookups made for other files' declarations, each with the
     *   fingerprint of the files that answered (MAINT-69 design §2.2).
     * @property isDoor the frame of a type door (`LuaTypeManagerImpl.resolveType`): what is
     *   reported inside it reaches the frames below as covered (MAINT-67 design §3.1).
     * @property coveredUrls files consumed inside a type door, verified through [doorReads] rather
     *   than by their own counters.
     * @property coveredLookups the index lookups made inside a type door.
     * @property doorReads the type-door answers consumed, each with its fingerprint and the counter
     *   values of the sources it consumed (MAINT-67 design §2.2).
     * @property linkKeys the linker keys a linked door answered (TYPE-25 design §3.7, Snapshot dependencies).
     *
     * Every set is concurrent: a `LuaSourceSetTracker` reads a pending frame while another
     * thread's build may still be adding to it (MAINT-63 design §2.2).
     */
    class SourceFrame(
        val isDoor: Boolean = false,
    ) {
        val urls: MutableSet<String> = ConcurrentHashMap.newKeySet()
        val absences: MutableSet<String> = ConcurrentHashMap.newKeySet()
        val unreplayedWarm: MutableSet<String> = ConcurrentHashMap.newKeySet()
        val inProgressHits: MutableSet<String> = ConcurrentHashMap.newKeySet()
        val rescuedGlobals: MutableSet<String> = ConcurrentHashMap.newKeySet()
        val pendingFrames: MutableSet<SourceFrame> = ConcurrentHashMap.newKeySet()
        val lookups: MutableSet<LuaIndexLookup> = ConcurrentHashMap.newKeySet()
        val coveredUrls: MutableSet<String> = ConcurrentHashMap.newKeySet()
        val coveredLookups: MutableSet<LuaIndexLookup> = ConcurrentHashMap.newKeySet()
        val doorReads: MutableSet<LuaDoorRead> = ConcurrentHashMap.newKeySet()
        val linkKeys: MutableSet<LuaExportKey> = ConcurrentHashMap.newKeySet()

        fun absorb(other: SourceFrame) {
            linkKeys.addAll(other.linkKeys)
            urls.addAll(other.urls)
            lookups.addAll(other.lookups)
            coveredUrls.addAll(other.coveredUrls)
            coveredLookups.addAll(other.coveredLookups)
            doorReads.addAll(other.doorReads)
            absorbMarks(other)
        }

        /**
         * MAINT-67 design §3.1 step 4 — [other] replayed below a door: everything it consumed is
         * covered. Its door reads are not copied; the enclosing door reports its own read instead.
         */
        fun absorbCovered(other: SourceFrame) {
            linkKeys.addAll(other.linkKeys)
            coveredUrls.addAll(other.urls)
            coveredUrls.addAll(other.coveredUrls)
            coveredLookups.addAll(other.lookups)
            coveredLookups.addAll(other.coveredLookups)
            absorbMarks(other)
        }

        private fun absorbMarks(other: SourceFrame) {
            absences.addAll(other.absences)
            unreplayedWarm.addAll(other.unreplayedWarm)
            inProgressHits.addAll(other.inProgressHits)
            rescuedGlobals.addAll(other.rescuedGlobals)
            pendingFrames.addAll(other.pendingFrames)
        }

        /** Nothing was consumed and nothing was unknown — [absorb]ing this frame cannot change one. */
        fun isEmpty(): Boolean =
            urls.isEmpty() &&
                absences.isEmpty() &&
                unreplayedWarm.isEmpty() &&
                inProgressHits.isEmpty() &&
                rescuedGlobals.isEmpty() &&
                pendingFrames.isEmpty() &&
                lookups.isEmpty() &&
                coveredUrls.isEmpty() &&
                coveredLookups.isEmpty() &&
                doorReads.isEmpty() &&
                linkKeys.isEmpty()
    }

    private val openFrames = ThreadLocal.withInitial { ArrayDeque<SourceFrame>() }

    /** The frame of each `forFile` build in flight on this thread, keyed as `inProgressBuilds` is. */
    private val inProgressFrames = ThreadLocal.withInitial { HashMap<PsiFile, SourceFrame>() }

    /**
     * Stands in for a URL that could not be determined, so a mark can still be made.
     *
     * Every one of the three uses obeys one rule: **whenever the loss of a mark yields a pin, the
     * mark is unconditional.** [reportInProgressHit] and [reportWarmSnapshot]'s not-found branch
     * exist to make the frame **non-empty** so §3.3 steps 5 and 6 reject the pin, so a `return`
     * there leaves a clean frame — and a clean frame on a provisioned file clears steps 2–7 and
     * **is pinned**. That is verbatim the inversion design §3.4 names and that §1.8 B1/B4 and
     * §1.10 V1/V2 each measured shipping a stale type. [reportFile] used to be exempt on an
     * undischarged premise; Phase 2 measured the premise true and dropped the exemption anyway,
     * because the measurement also priced the drop at zero (DR-19, see [reportFile]).
     *
     * ⚠ [UNIDENTIFIED_CONSUMED] therefore **is** written into [SourceFrame.urls], and an earlier
     * version of this comment said no sentinel ever would be. §3.3 step 3 hands it to
     * `LuaLibraryProvenance.isProvisionedUrl`, which matches URL prefixes against the provisioned
     * roots and answers `false` — the conservative verdict, and the intended one. The other two
     * sentinels still land in sets that are read for emptiness alone.
     *
     * A sentinel rather than a frame-level `Boolean` because a frame holds `String` only
     * (engineering contract §4).
     */
    private const val UNIDENTIFIED_SOURCE = "unidentified:"

    private const val UNIDENTIFIED_IN_PROGRESS = UNIDENTIFIED_SOURCE + "in-progress-hit"

    private const val UNIDENTIFIED_WARM = UNIDENTIFIED_SOURCE + "warm-snapshot"

    private const val UNIDENTIFIED_CONSUMED = UNIDENTIFIED_SOURCE + "consumed-file"

    /** Snapshot instance → the frame recorded when it was built. Weak keys (design §3.7). */
    val snapshotFrames: MutableMap<LuaTypes, SourceFrame> = Collections.synchronizedMap(WeakHashMap())

    /**
     * Runs [body] with a fresh frame open, and returns its result paired with what was recorded.
     * The frame is popped in a `finally`, so a cancelled or failing build leaves no frame behind.
     */
    fun <T> recording(body: () -> T): Pair<T, SourceFrame> = recordingInto(SourceFrame(), body)

    /**
     * [recording] for the build of [psiFile]'s own snapshot: while [body] runs, a nested
     * [reportInProgressHit] on [psiFile] can name this frame as pending (MAINT-63 design §3.2).
     */
    fun <T> recordingFor(
        psiFile: PsiFile,
        body: () -> T,
    ): Pair<T, SourceFrame> {
        val frame = SourceFrame()
        val building = inProgressFrames.get()
        building[psiFile] = frame
        try {
            return recordingInto(frame, body)
        } finally {
            building.remove(psiFile)
        }
    }

    internal fun isUnidentified(url: String): Boolean = url.startsWith(UNIDENTIFIED_SOURCE)

    /**
     * MAINT-67 design §3.2 — runs [body] inside a type door. What [body] consumes reaches the frames
     * below as covered. If [body] does not complete, the door's sources are reported to the frames
     * below as raw sources, since no door read will verify them (steps 1–2).
     */
    fun <T> recordingDoor(body: () -> T): Pair<T, SourceFrame> {
        val door = SourceFrame(isDoor = true)
        var completed = false
        try {
            val result = recordingInto(door, body)
            completed = true
            return result
        } finally {
            if (!completed) report(door.urls + door.coveredUrls)
        }
    }

    /** MAINT-67 design §3.4 step 5 — runs [body] with no frame open, so it records into no build. */
    fun <T> isolated(body: () -> T): T {
        val saved = openFrames.get()
        openFrames.set(ArrayDeque())
        try {
            return body()
        } finally {
            openFrames.set(saved)
        }
    }

    /**
     * MAINT-67 design §3.1 steps 1–2 — the frames at or above the innermost open door take a report
     * raw; the frames below it take it covered. With no door open every frame is raw.
     */
    private inline fun routed(
        raw: (SourceFrame) -> Unit,
        covered: (SourceFrame) -> Unit,
    ) {
        val stack = openFrames.get()
        val innermostDoor = stack.indexOfLast { it.isDoor }
        stack.forEachIndexed { index, frame -> if (index >= innermostDoor) raw(frame) else covered(frame) }
    }

    /** MAINT-67 design §3.1 step 6 — a type-door answer consumed, verified by its fingerprint. */
    fun reportDoorRead(read: LuaDoorRead) {
        routed(
            raw = {
                it.doorReads.add(read)
                it.coveredUrls.addAll(read.sources.keys)
            },
            covered = { it.coveredUrls.addAll(read.sources.keys) },
        )
    }

    /** TYPE-25 design §3.7, Snapshot dependencies: a linked door's key, added to every open frame. */
    fun reportLinkKey(key: LuaExportKey) {
        routed(raw = { it.linkKeys.add(key) }, covered = { it.linkKeys.add(key) })
    }

    private fun <T> recordingInto(
        frame: SourceFrame,
        body: () -> T,
    ): Pair<T, SourceFrame> {
        val stack = openFrames.get()
        stack.addLast(frame)
        return try {
            Pair(body(), frame)
        } finally {
            stack.removeLast()
        }
    }

    /**
     * Adds [sourceUrls] to **every** open frame, not only the innermost (design §3.1 step 3): to its
     * `urls`, or to its `coveredUrls` below an open type door (MAINT-67 design §3.1 step 3).
     *
     * That is the whole correctness of nesting: `forFile(libraryA)` can nest inside
     * `forFile(libraryB)`, and filling only the innermost frame would judge `libraryB` pinnable
     * while it transitively depends on a project file through `libraryA`.
     */
    fun report(sourceUrls: Collection<String>) {
        if (sourceUrls.isEmpty()) return
        routed(raw = { it.urls.addAll(sourceUrls) }, covered = { it.coveredUrls.addAll(sourceUrls) })
    }

    /**
     * Reads the file's own URL through `originalFile`, and records [UNIDENTIFIED_CONSUMED] when
     * there is none — a source that cannot be named is still a source.
     *
     * ⚠ **This used to be a `?: return`, and the exemption is dropped — DR-19, settled by
     * measurement in Phase 2.** The governing rule is "whenever the loss of a mark yields a pin, the
     * mark is unconditional", and this loss *could* yield a pin: losing the last URL leaves
     * [SourceFrame.urls] empty, an empty `urls` clears §3.3 step 3 **vacuously**, and on a
     * provisioned file with the other four sets empty every step clears and the file is pinned. The
     * no-op therefore never followed from the rule — it rested on design §3.1 step 4's named
     * premise, *a `PsiFile` reached as a consumed source always has a non-null
     * `originalFile.virtualFile`*, which was reasoned rather than run.
     *
     * The premise was then **run**: with the six §3.5 sites wired, the full suite plus all three
     * corpus sweeps made **47 331** `reportFile` calls and produced **one** null URL — this class's
     * own non-physical `createFileFromText` fixture. Zero from a real call site. So the premise is
     * true as far as anything here can see, *and* the price of not relying on it is zero: a sentinel
     * would never have been written. What the sentinel buys is the failure mode. Unconditional, an
     * unnameable source costs that file its pin — which is exactly today's behaviour, no worse.
     * Exempt, it costs a wrong pin, and a wrong pin is a stale type the user sees (§1.12: a pin must
     * be correct when it is taken; there is no second chance).
     *
     * A `null` [psiFile] is marked for the same reason: none of the six sites passes a deliberate
     * null, so one means a consumed declaration had no containing file — more unknown, not less.
     */
    fun reportFile(psiFile: PsiFile?) {
        report(listOf(psiFile?.originalFile?.virtualFile?.url ?: UNIDENTIFIED_CONSUMED))
    }

    /**
     * MAINT-69 design §3.2 — an index lookup [lookupKey], with the fingerprint of the files that
     * answer it now, into every open frame, and every answering file's URL as a source: a change to
     * what an answering file says then moves that file's counter, so the fingerprint only has to
     * cover which files answer. Called before the query it describes; a no-op outside a build, and
     * while an index is unavailable (such a snapshot takes the dumb term and is rebuilt).
     */
    fun reportLookup(
        targetProject: Project,
        lookupKey: LuaLookupKey,
    ) {
        if (openFrames.get().isEmpty()) return
        val tracker = LuaSourceChangeTracker.getInstance(targetProject)
        val epoch = tracker.currentEpoch() ?: return
        val answer = tracker.answerOf(lookupKey, epoch)
        val lookup = LuaIndexLookup(lookupKey, answer.fileIds)
        routed(raw = { it.lookups.add(lookup) }, covered = { it.coveredLookups.add(lookup) })
        report(answer.urls)
    }

    /** A resolution that answered nothing — design §3.1 step 5 / 5d. */
    fun reportAbsence(resolutionKey: String) {
        openFrames.get().forEach { it.absences.add(resolutionKey) }
    }

    /** A global the project scope missed and the all-scope fallback answered — design §3.1 step 5b. */
    fun reportRescuedGlobal(resolutionKey: String) {
        openFrames.get().forEach { it.rescuedGlobals.add(resolutionKey) }
    }

    /**
     * A nested `forFile` served from a build still in flight on this thread — design §3.1 step 5c.
     *
     * Marks with [UNIDENTIFIED_IN_PROGRESS] when the URL is unavailable; §3.7 states the invariant
     * ("whenever it answers non-null at `depth() > 0` … §3.3 step 6 makes the outer file
     * unpinnable") without an escape hatch, and a `return` here would grant the pin instead.
     *
     * Then every other open frame takes [psiFile]'s build frame as pending, so it also depends on
     * what that build consumed before this frame opened and consumes after it closes (MAINT-63
     * design §3.2).
     */
    fun reportInProgressHit(psiFile: PsiFile) {
        val sourceUrl = psiFile.originalFile.virtualFile?.url ?: UNIDENTIFIED_IN_PROGRESS
        openFrames.get().forEach { it.inProgressHits.add(sourceUrl) }
        val building = inProgressFrames.get()[psiFile] ?: return
        openFrames.get().forEach { if (it !== building) it.pendingFrames.add(building) }
    }

    /**
     * A nested `forFile` that came back through `getCachedValue` (design §3.7 step 4). Its recorded
     * frame is replayed when one survives, so the inner file's sources, absences and incompleteness
     * all propagate outward; when it does not, the URL lands in `unreplayedWarm` and the outer file
     * is judged unpinnable — or [UNIDENTIFIED_WARM] does, when the served file cannot be identified
     * at all.
     *
     * ⚠ The name says *warm* because that is the case the [SourceFrame.unreplayedWarm] miss branch
     * is named for and the case §3.3 step 5 was built for, **not** because the caller can tell warm
     * from cold. It cannot: `CachedValuesManager.getCachedValue`'s `PsiElement` overload discards
     * the lambda of every call after the first, so no flag the provider sets is observable to the
     * call that asked (design §3.7, `TypeElevenWarmSignalMechanismTest`). `forFile` therefore calls
     * this for **every** completed `getCachedValue` at `depth() > 0`; on the cold path the frame was
     * registered moments earlier and the replay is a set-wise no-op, because [report] and its
     * siblings already wrote to every open frame.
     */
    fun reportWarmSnapshot(
        psiFile: PsiFile,
        servedTypes: LuaTypes,
    ) {
        val storedFrame = snapshotFrames[servedTypes]
        if (storedFrame != null) {
            replay(storedFrame)
            return
        }
        val sourceUrl = psiFile.originalFile.virtualFile?.url ?: UNIDENTIFIED_WARM
        openFrames.get().forEach { it.unreplayedWarm.add(sourceUrl) }
    }

    /**
     * Absorbs a stored frame — every set — into every open frame (design §3.1 step 6); below an open
     * type door, as covered (MAINT-67 design §3.1 step 4).
     *
     * The empty-frame short-circuit is an optimisation and provably nothing else: [SourceFrame.absorb]
     * is one `addAll` per set, and an `addAll` of an empty collection changes no receiver. It earns its
     * place because BUG-434 made every read of a memoized [LuaTypeReference] a replay, and the great
     * majority of those resolve names that consumed nothing — a primitive, or a type no file declares.
     */
    fun replay(sourceFrame: SourceFrame) {
        if (sourceFrame.isEmpty()) return
        routed(raw = { it.absorb(sourceFrame) }, covered = { it.absorbCovered(sourceFrame) })
    }

    /** How many frames are open on this thread; `0` means no snapshot build is in flight. */
    fun depth(): Int = openFrames.get().size
}

/**
 * MAINT-67 design §2.2 — one type-door answer a build consumed: the resolved [name], the
 * [fingerprint] of the answer, and the counter value of every source it consumed, by URL.
 */
data class LuaDoorRead(
    val name: String,
    val fingerprint: LuaTypeDigest,
    val sources: Map<String, Long>,
)
