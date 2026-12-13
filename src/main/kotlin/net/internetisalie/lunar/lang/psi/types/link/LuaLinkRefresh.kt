package net.internetisalie.lunar.lang.psi.types.link

import com.intellij.openapi.diagnostic.logger
import com.intellij.openapi.project.Project
import com.intellij.openapi.roots.ProjectFileIndex
import com.intellij.openapi.roots.ProjectRootManager
import com.intellij.openapi.vfs.VirtualFileManager
import net.internetisalie.lunar.lang.path.PathConfiguration
import net.internetisalie.lunar.lang.psi.types.LuaSourceChangeTracker
import net.internetisalie.lunar.settings.LuaProjectSettings

/** How a service links: its project, and whether its links and relinks settle (false only in tests). */
internal class LuaLinkRun(
    val project: Project,
    val settle: Boolean,
) {
    fun session(base: LuaLinkState): LuaLinkSession = LuaLinkSession(project, base, settle)

    /**
     * The stamp of design §3.5 step 1, taken before anything is read: the change total first, so every count it
     * covers is already in the URL counts read later; the URL counts are left empty until step 2 needs them.
     */
    fun stamp(): LuaLinkSeen {
        val tracker = LuaSourceChangeTracker.getInstance(project)
        val total = tracker.totalCount()
        val inputs =
            listOf(
                PathConfiguration.getProjectSourcePathPatterns(project).map { it.spec },
                ProjectRootManager.getInstance(project).modificationCount,
                LuaProjectSettings
                    .getInstance(project)
                    .state.targetModificationTracker.modificationCount,
            )
        return LuaLinkSeen(total, tracker.structureCount(), emptyMap(), inputs)
    }
}

/** The state a refresh leaves to publish ([base] itself when the fast path held), and its report (null then). */
internal class LuaRefreshed(
    val state: LuaLinkState,
    val report: LuaRelinkReport?,
)

/**
 * Design §3.5 steps 1 to 6 over [base], up to the publish: the fast path, the changes and seeds
 * ([LuaLinkChanges]), the relink ([LuaRelinker]), the watches ([LuaLinkWatching.rewatch]), or a drop.
 */
internal class LuaLinkRefresh(
    private val run: LuaLinkRun,
    private val base: LuaLinkState,
) {
    fun refreshed(stamp: LuaLinkSeen): LuaRefreshed {
        val seen = base.seen
        if (seen.total == stamp.total && seen.structure == stamp.structure && seen.inputs == stamp.inputs) {
            return LuaRefreshed(base, null)
        }
        val counted = LuaLinkSeen(stamp.total, stamp.structure, tracker().counts(), stamp.inputs)
        if (isEmpty()) return LuaRefreshed(base.restamped(counted), null)
        if (seen.inputs != counted.inputs) return dropped(LuaDropCause.INPUTS, counted, null)
        return try {
            changed(counted)
        } catch (overflow: LuaLinkKeyOverflow) {
            LOG.info("TYPE-25 link: relink overflowed: ${overflow.message}")
            dropped(LuaDropCause.INDEX_OVERFLOW, counted, null)
        }
    }

    /** No file, no lookup and no watch with reads: nothing a change can reach, so only the stamp moves. */
    private fun isEmpty(): Boolean {
        val lookups = base.lookups
        val noLookups = lookups.owners.all { it.isEmpty() } && lookups.modules.all { it.isEmpty() }
        return base.isBlank() && noLookups && lookups.noSummary.isEmpty()
    }

    /** Steps 2 to 6: changes and seeds, the relink, the watches; the state with its generation and report. */
    private fun changed(counted: LuaLinkSeen): LuaRefreshed {
        val builder = LuaLinkStateBuilder(base).also { it.seen = counted }
        val changes = LuaLinkChanges(run.project, builder)
        val seeds = changes.seeds() ?: return dropped(checkNotNull(changes.drop), counted, null)
        val outcome = relinked(builder, seeds)
        outcome.drop?.let { return dropped(it, counted, outcome) }
        val scope = LuaRewatchScope(run, builder, base.generation + 1)
        val bumped = LuaLinkWatching.rewatch(scope, outcome, seeds) || changes.bumped
        val state = builder.build(base.generation + if (bumped) 1 else 0)
        val kind = if (seeds.changedFiles == 0 && seeds.seeds.isEmpty()) LuaRelinkKind.NONE else LuaRelinkKind.RELINKED
        return LuaRefreshed(state, LuaRelinkReport(kind, outcome.evaluated, outcome.closure, null, outcome.ranks))
    }

    /** Step 4 over the state being built: its files, lookups and cells; the relink's new lookups are added to it. */
    private fun relinked(
        builder: LuaLinkStateBuilder,
        seeds: LuaRelinkSeeds,
    ): LuaRelinkOutcome {
        if (seeds.seeds.isEmpty()) return LuaRelinkOutcome(0, NO_KEYS, NO_KEYS, null, emptyMap())
        val mid = builder.build(base.generation)
        val files = LuaLinkFiles(run.project, LuaLinkReadRecorder(base.names), mid)
        val cells = LuaLinkCellStore(files).also { store -> store.adopt(mid.files.values.map { it.cells }) }
        val order = if (base.byKey) LuaLinkKeyOrder.BY_KEY else LuaLinkKeyOrder(base.names) { builder.fileOf(it)?.file }
        val outcome =
            LuaRelinker(
                builder,
                LuaLinkInputs(files, cells),
                LuaRelinkPolicy(order, run.settle),
            ).relink(seeds)
        builder.putLookups(files.found)
        return outcome
    }

    /** Design §3.5 Drop, reported as REBUILT with [cause]. */
    private fun dropped(
        cause: LuaDropCause,
        counted: LuaLinkSeen,
        outcome: LuaRelinkOutcome?,
    ): LuaRefreshed {
        LOG.info("TYPE-25 link: dropped ($cause)")
        val report = LuaRelinkReport(LuaRelinkKind.REBUILT, outcome?.evaluated ?: 0, outcome?.closure ?: NO_KEYS, cause)
        return LuaRefreshed(base.dropped().restamped(counted), report)
    }

    private fun tracker(): LuaSourceChangeTracker = LuaSourceChangeTracker.getInstance(run.project)

    private companion object {
        val LOG = logger<LuaLinkRefresh>()
        val NO_KEYS = LongArray(0)
    }
}

/** [this] with [stamp] as its seen stamp. */
internal fun LuaLinkState.restamped(stamp: LuaLinkSeen): LuaLinkState =
    LuaLinkStateBuilder(this).also { it.seen = stamp }.build(generation)

/** Builds the [LuaLinkFileState] of each file a session linked (design §3.5 State). */
internal class LuaLinkFileStates(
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
