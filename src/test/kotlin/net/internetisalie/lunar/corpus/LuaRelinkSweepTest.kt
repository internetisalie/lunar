package net.internetisalie.lunar.corpus

import com.google.gson.Gson
import com.intellij.openapi.application.runReadAction
import com.intellij.openapi.editor.Document
import com.intellij.openapi.fileEditor.FileDocumentManager
import com.intellij.openapi.progress.ProgressManager
import com.intellij.psi.PsiDocumentManager
import com.intellij.psi.search.GlobalSearchScope
import com.intellij.util.indexing.FileBasedIndex
import net.internetisalie.lunar.lang.indexing.LuaSummaryIndex
import net.internetisalie.lunar.lang.path.PathConfiguration
import net.internetisalie.lunar.lang.psi.types.link.LuaFileSummaryExternalizer
import net.internetisalie.lunar.lang.psi.types.link.LuaLinkCellKind
import net.internetisalie.lunar.lang.psi.types.link.LuaLinkKeys
import net.internetisalie.lunar.lang.psi.types.link.LuaLinkService
import net.internetisalie.lunar.lang.psi.types.link.LuaLinkValue
import net.internetisalie.lunar.lang.psi.types.link.LuaRelinkKind
import net.internetisalie.lunar.lang.psi.types.link.LuaRelinkReport
import net.internetisalie.lunar.lang.psi.types.link.LuaSummaries
import net.internetisalie.lunar.rocks.RockspecSourcePathProvider
import net.internetisalie.lunar.type.link.LuaFuzzCounts
import net.internetisalie.lunar.type.link.LuaRelinkChecks
import net.internetisalie.lunar.type.link.LuaRelinkTestCase
import org.junit.FixMethodOrder
import org.junit.Test
import org.junit.runner.RunWith
import org.junit.runners.JUnit4
import org.junit.runners.MethodSorters
import java.io.File

/** A timed relink: the refresh's report, its time, the first query's after a REBUILT, and the cached read's. */
private class RelinkTiming(
    val report: LuaRelinkReport?,
    val relinkMs: Double,
    val firstQueryMs: Double,
    val cachedMs: Double,
)

/** A revert's cells that differ from those before the edit, and its refresh's outcome. */
private class RelinkReverted(
    val cells: Int,
    val outcome: String,
)

/**
 * TYPE-25-04 Phase 5, the relink sweep (design §3.5): per member of `tooling/corpus/type-corpus.json`, one live
 * [LuaLinkService] answers every export and declared global, then takes every export, swap and sweep edit
 * ([RelinkSweepEdits]), each timed, compared with a fresh session when the file's summary digest changed, and
 * reverted. **Gates**, per run: 0 raw, export, answer, stale-watch and revert mismatches in every member; REBUILT
 * on at most 1% of edits; relink p99 at most 25 ms pooled and in differ and in gitsigns, and cached-read p99
 * under 2 ms ([testZzTotal]).
 *
 * Opt-in only (`build.gradle.kts`): `test -PwithRelinkSweep [-PnoSettle] --rerun --no-build-cache --tests
 * '*RelinkSweep*'`, after `tooling/corpus/fetch-corpus.py --manifest tooling/corpus/type-corpus.json`.
 */
@RunWith(JUnit4::class)
@FixMethodOrder(MethodSorters.NAME_ASCENDING)
class LuaRelinkSweepTest : LuaRelinkTestCase() {
    private var memberFixture: CorpusMemberFixture? = null

    private val repoRoot: File get() = File(testDataPath)
    private val outputDir: File get() = File(repoRoot, OUTPUT_DIR).also { it.mkdirs() }

    override fun getTestDataPath(): String = System.getProperty("user.dir")

    override fun setUp() {
        super.setUp()
        memberFixture = CorpusMemberFixture.forLinkSweep(project, testRootDisposable, repoRoot)
        RockspecSourcePathProvider.testForceReadLockGuard = true
    }

    override fun tearDown() {
        try {
            RockspecSourcePathProvider.testForceReadLockGuard = false
            RockspecSourcePathProvider.invalidateCache(project)
            memberFixture?.restoreMember()
        } finally {
            super.tearDown()
        }
    }

    @Test
    fun testM00aLuals() = sweepMember("luals")

    @Test
    fun testM00bFallo() = sweepMember("fallo")

    @Test
    fun testM01Telescope() = sweepMember("telescope")

    @Test
    fun testM02Gitsigns() = sweepMember("gitsigns")

    @Test
    fun testM03Blinkcmp() = sweepMember("blinkcmp")

    @Test
    fun testM04Differ() = sweepMember("differ")

    @Test
    fun testM05Weakauras() = sweepMember("weakauras")

    @Test
    fun testM06Ouf() = sweepMember("ouf")

    @Test
    fun testM07Omniinv() = sweepMember("omniinv")

    @Test
    fun testM08Kristal() = sweepMember("kristal")

    @Test
    fun testM09Prism() = sweepMember("prism")

    @Test
    fun testM10Opensmce() = sweepMember("opensmce")

    @Test
    fun testM11Factoryplanner() = sweepMember("factoryplanner")

    @Test
    fun testM12Rampant() = sweepMember("rampant")

    @Test
    fun testM13Facc() = sweepMember("facc")

    @Test
    fun testM14Awesome() = sweepMember("awesome")

    @Test
    fun testM15Lain() = sweepMember("lain")

    @Test
    fun testM16Somewm() = sweepMember("somewm")

    @Test
    fun testM17Bullmq() = sweepMember("bullmq")

    @Test
    fun testM18Inngest() = sweepMember("inngest")

    @Test
    fun testM19Beequeue() = sweepMember("beequeue")

    @Test
    fun testM20Kong() = sweepMember("kong")

    @Test
    fun testM21Apisix() = sweepMember("apisix")

    @Test
    fun testM22Restyhttp() = sweepMember("restyhttp")

    @Test
    fun testM23Tntmetrics() = sweepMember("tntmetrics")

    @Test
    fun testM24Tntcrud() = sweepMember("tntcrud")

    @Test
    fun testM25Tntqueue() = sweepMember("tntqueue")

    @Test
    fun testM26Pokisample() = sweepMember("pokisample")

    @Test
    fun testM27Druid() = sweepMember("druid")

    @Test
    fun testM28Monarch() = sweepMember("monarch")

    @Test
    fun testM29Ldoc() = sweepMember("ldoc")

    @Test
    fun testM30Lnko() = sweepMember("lnko")

    @Test
    fun testM31Lde() = sweepMember("lde")

    @Test
    fun testM32Snabb() = sweepMember("snabb")

    @Test
    fun testM33Ljtk() = sweepMember("ljtk")

    /** The run's REBUILT share and timing gates, over every member's row. */
    @Test
    fun testZzTotal() {
        val rows = readRows()
        val total = RelinkSweepTotal(rows)
        File(outputDir, "total.txt").writeText(total.text() + "\n")
        println("[relink-sweep${tag()}] ${total.text()}")
        assertTrue("REBUILT ${total.rebuilt} of ${total.edits} edits", total.rebuilt * 100 <= total.edits)
        (listOf<String?>(null) + TIMED_MEMBERS).forEach { member ->
            val p99 = total.relinkP99(member)
            assertTrue("${member ?: "pooled"} relink p99 $p99 ms", p99 != null && p99 <= RELINK_P99_MS)
        }
        assertTrue("cached-read p99 ${total.cachedP99()} ms", total.cachedP99() < CACHED_P99_MS)
    }

    private fun readRows(): List<RelinkSweepRow> {
        val sweep = File(outputDir, "sweep.jsonl")
        if (!sweep.isFile) return emptyList()
        val gson = Gson()
        return sweep.readLines().filter { it.isNotBlank() }.map { gson.fromJson(it, RelinkSweepRow::class.java) }
    }

    private fun sweepMember(name: String) {
        val files = requireNotNull(memberFixture).linkSweepFiles(myFixture, name)
        runReadAction { files.forEach { LuaSummaries.of(it.file.virtualFile, project) } }
        prewarmedPatterns()
        service = LuaLinkService(project, byKey = false, settle = SETTLE)
        queried(files)
        val edits = ordered(name, runReadAction { RelinkSweepEdits.of(files) })
        val warm =
            (
                edits.filter { it.shape == RelinkSweepEdits.EXPORT }.take(WARM_EXPORTS) +
                    edits.filter { it.shape == RelinkSweepEdits.SWEEP }.take(WARM_SWEEPS)
            ).toSet()
        val rows =
            edits.map { edit ->
                ProgressManager.checkCanceled()
                editRow(name, edit, edit !in warm)
            }
        val row = RelinkSweepRow.of(name, rows, memory())
        val gson = Gson()
        File(outputDir, "edits.jsonl").appendText(rows.joinToString("") { gson.toJson(it) + "\n" })
        File(outputDir, "sweep.jsonl").appendText(gson.toJson(row) + "\n")
        println("[relink-sweep${tag()}:$name] ${gson.toJson(row.copy(relinkMs = emptyList(), cachedMs = emptyList()))}")
        if (name == NAMED_MEMBER) assertEquals("gitsigns' named case: raw mismatches", 0, rows.first().raw)
        assertEquals("$name: mismatches (raw, export, answer, stale-watch, revert)", 0, row.mismatches())
    }

    /**
     * The member's rockspec-derived source-path patterns computed off the read lock and published, as a live
     * IDE's read-lock callers get them (`RockspecSourcePathProvider`'s fenced path). Unit-test mode otherwise
     * reruns rockspec discovery synchronously on every PSI change, inside the timed `refresh()`'s stamp.
     */
    private fun prewarmedPatterns() {
        RockspecSourcePathProvider.invalidateCache(project)
        runReadAction { PathConfiguration.getProjectSourcePathPatterns(project) }
        val deadline = System.currentTimeMillis() + PREWARM_TIMEOUT_MS
        while (!RockspecSourcePathProvider.isPrewarmComplete(project)) {
            assertTrue(
                "rockspec patterns not published in $PREWARM_TIMEOUT_MS ms",
                System.currentTimeMillis() < deadline,
            )
            Thread.sleep(PREWARM_POLL_MS)
        }
    }

    /** Every file's export in URL order, then every global the files' summaries declare, by name. */
    private fun queried(files: List<CorpusMemberFile>) {
        runReadAction {
            files.forEach { service.export(it.file.virtualFile) }
            files
                .flatMap {
                    LuaSummaries
                        .of(it.file.virtualFile, project)
                        ?.globals
                        ?.keys
                        .orEmpty()
                }.toSortedSet()
                .forEach { service.global(it) }
        }
    }

    /** [edits] in their order, with gitsigns' named case (DR-14, the man.lua residue) first in that member. */
    private fun ordered(
        member: String,
        edits: List<RelinkSweepEdit>,
    ): List<RelinkSweepEdit> {
        if (member != NAMED_MEMBER) return edits
        val named =
            edits.firstOrNull {
                it.shape == RelinkSweepEdits.EXPORT && it.file.path == NAMED_PATH && it.offset == NAMED_OFFSET
            }
        assertNotNull("gitsigns' named case: no export edit of $NAMED_PATH at $NAMED_OFFSET", named)
        return listOfNotNull(named) + edits.filter { it !== named }
    }

    /** One edit: written, timed, compared when its digest changed, reverted; its row. */
    private fun editRow(
        member: String,
        edit: RelinkSweepEdit,
        pastWarmUp: Boolean,
    ): RelinkEditRow {
        val before = stableCells()
        val generation = runReadAction { service.refresh() }
        val digest = digestOf(edit)
        val document = documentOf(edit)
        val text = document.text
        RelinkSweepEdits.write(project, document, edit.replaces)
        val timing = timedRelink(edit, document)
        val changed = !digest.contentEquals(digestOf(edit))
        val counts = checked(edit, changed, generation)
        val reverted = reverted(document, edit.inverse(text), before)
        assertEquals("${edit.file.path}@${edit.offset}: the revert restores the text", text, document.text)
        return RelinkEditRow(
            member,
            edit.file.path,
            edit.offset,
            edit.shape,
            changed,
            outcomeOf(timing.report),
            timing.report?.closure?.size ?: 0,
            timing.relinkMs,
            timing.firstQueryMs,
            timing.cachedMs,
            pastWarmUp && changed,
            counts.raw,
            counts.export,
            counts.answer,
            counts.stale,
            reverted.cells,
            reverted.outcome,
        )
    }

    /** The edit's refresh timed, then (after a REBUILT) the edited file's export, then a second, cached refresh. */
    private fun timedRelink(
        edit: RelinkSweepEdit,
        document: Document,
    ): RelinkTiming {
        indexed(document)
        val (report, relinkMs) = timedRefresh()
        val rebuilt = report?.outcome == LuaRelinkKind.REBUILT
        val firstQueryMs = if (rebuilt) millis { runReadAction { service.export(edit.file.file.virtualFile) } } else 0.0
        if (rebuilt) requeried()
        val cachedMs = millis { runReadAction { service.refresh() } }
        return RelinkTiming(report, relinkMs + firstQueryMs, firstQueryMs, cachedMs)
    }

    /** `refresh()` timed alone; the report it published, if any. */
    private fun timedRefresh(): Pair<LuaRelinkReport?, Double> {
        synchronized(reports) { reports.clear() }
        val ms = millis { runReadAction { service.refresh() } }
        return synchronized(reports) { reports.lastOrNull() } to ms
    }

    /** Every watched key asked again, untimed: a drop cleared the state, and the comparisons need it rebuilt. */
    private fun requeried() {
        runReadAction {
            LuaRelinkChecks.queryOrder(service.watches().keys.toList()).forEach { LuaRelinkChecks.ask(service, it) }
        }
    }

    /** When the digest changed: cells, watched answers and stored watches against a fresh session (Phase 4's rule). */
    private fun checked(
        edit: RelinkSweepEdit,
        changed: Boolean,
        generation: Long,
    ): LuaFuzzCounts {
        val counts = LuaFuzzCounts()
        if (!changed) return counts
        val checks = LuaRelinkChecks(service)
        val fresh = checks.scratch()
        val details = StringBuilder()
        checks.cellMismatches(fresh, counts, details)
        counts.stale += checks.staleWatches(fresh, generation)
        counts.answer += checks.answerMismatches(fresh)
        if (counts.total() > 0) failure("${edit.shape} ${edit.file.path}@${edit.offset} $counts\n$details")
        return counts
    }

    /** [inverse] written and refreshed (every key asked again after a REBUILT); cells that differ from [before]. */
    private fun reverted(
        document: Document,
        inverse: List<SweepReplace>,
        before: Map<String, LuaLinkValue>,
    ): RelinkReverted {
        RelinkSweepEdits.write(project, document, inverse)
        indexed(document)
        val (report, _) = timedRefresh()
        if (report?.outcome == LuaRelinkKind.REBUILT) requeried()
        val after = stableCells()
        val differing = (before.keys + after.keys).count { before[it] != after[it] }
        if (differing > 0) failure("revert ${inverse.first().start}: $differing cells differ")
        return RelinkReverted(differing, outcomeOf(report))
    }

    /** Every state cell's value, keyed by kind, file and index, with a GLOBAL's or HOLE's name in place of its id. */
    private fun stableCells(): Map<String, LuaLinkValue> =
        service.cellValues().mapKeys { (key, _) ->
            val kind = LuaLinkKeys.kindOf(key)
            val index = LuaLinkKeys.indexOf(key)
            val named = kind == LuaLinkCellKind.GLOBAL.ordinal || kind == LuaLinkCellKind.HOLE.ordinal
            "$kind:${LuaLinkKeys.fileOf(key)}:" + if (named) service.nameOf(index) else index.toString()
        }

    private fun digestOf(edit: RelinkSweepEdit): ByteArray? =
        runReadAction {
            LuaSummaries.of(edit.file.file.virtualFile, project)?.let { LuaFileSummaryExternalizer.digestOf(it) }
        }

    private fun documentOf(edit: RelinkSweepEdit): Document =
        requireNotNull(FileDocumentManager.getInstance().getDocument(edit.file.file.virtualFile))

    /** Commits [document] and brings the summary index up to date. */
    private fun indexed(document: Document) {
        PsiDocumentManager.getInstance(project).commitDocument(document)
        runReadAction {
            FileBasedIndex
                .getInstance()
                .ensureUpToDate(LuaSummaryIndex.NAME, project, GlobalSearchScope.allScope(project))
        }
    }

    private fun memory(): RelinkSweepMemory =
        RelinkSweepMemory(service.cellValues().size, service.recordedReads(), service.nameCount())

    private fun failure(text: String) {
        File(outputDir, "failures${tag()}.txt").appendText(text + "\n")
    }

    private fun tag(): String = if (SETTLE) "" else "-noSettle"

    private companion object {
        const val OUTPUT_DIR = "build/relink-sweep"
        const val WARM_EXPORTS = 20
        const val WARM_SWEEPS = 5
        const val RELINK_P99_MS = 25.0
        const val CACHED_P99_MS = 2.0
        const val PREWARM_TIMEOUT_MS = 60_000L
        const val PREWARM_POLL_MS = 20L
        const val NAMED_MEMBER = "gitsigns"
        const val NAMED_PATH = "lua/gitsigns.lua"
        const val NAMED_OFFSET = 7262
        val TIMED_MEMBERS = listOf("differ", "gitsigns")

        /** False under `-PnoSettle` (TYPE-25-04 Phase 3, The settle's falsifier). */
        val SETTLE = System.getProperty("lunar.link.noSettle")?.toBoolean() != true

        fun outcomeOf(report: LuaRelinkReport?): String =
            when {
                report == null -> "-"
                report.outcome == LuaRelinkKind.REBUILT -> "${RelinkSweepRow.REBUILT}:${report.drop}"
                else -> report.outcome.name
            }

        inline fun millis(action: () -> Unit): Double {
            val startNs = System.nanoTime()
            action()
            return (System.nanoTime() - startNs) / 1_000_000.0
        }
    }
}
