package net.internetisalie.lunar.corpus

import com.google.gson.Gson
import com.intellij.openapi.application.runReadAction
import com.intellij.openapi.progress.EmptyProgressIndicator
import com.intellij.openapi.progress.ProcessCanceledException
import com.intellij.openapi.progress.ProgressManager
import com.intellij.openapi.util.Computable
import com.intellij.testFramework.fixtures.BasePlatformTestCase
import com.intellij.util.concurrency.AppExecutorUtil
import net.internetisalie.lunar.lang.psi.LuaFile
import net.internetisalie.lunar.lang.psi.types.LuaGraphType
import net.internetisalie.lunar.lang.psi.types.LuaTypesSnapshot
import net.internetisalie.lunar.lang.psi.types.link.LuaFileSummary
import net.internetisalie.lunar.lang.psi.types.link.LuaLinkMeter
import net.internetisalie.lunar.lang.psi.types.link.LuaLinkRendering
import net.internetisalie.lunar.lang.psi.types.link.LuaLinkService
import net.internetisalie.lunar.lang.psi.types.link.LuaLinkSession
import net.internetisalie.lunar.lang.psi.types.link.LuaLinkValue
import net.internetisalie.lunar.lang.psi.types.link.LuaLinkedScc
import net.internetisalie.lunar.lang.psi.types.link.LuaSummaries
import org.junit.FixMethodOrder
import org.junit.Test
import org.junit.runner.RunWith
import org.junit.runners.JUnit4
import org.junit.runners.MethodSorters
import java.io.File
import java.util.concurrent.TimeUnit

/** One member's link-export sweep result, a line of `build/link-sweep/sweep.jsonl`. */
internal data class LinkSweepRow(
    val member: String,
    val files: Int,
    val linkedFiles: Int,
    val sccs: Int,
    val largestScc: Int,
    val maxPasses: Int,
    val cappedSccs: Int,
    val linkMs: Long,
    val reverseLinkMs: Long,
    val renderingsDiffer: Int,
    val offEdgeReads: Int,
    val engineNotRead: Int,
    val engineKnownPaths: Int,
    val engineKnownEqual: Int,
)

/**
 * One timed query, a line of `build/link-sweep/queries.jsonl` (TYPE-25-04 Gate 1): [side] `session` is the
 * baseline, `service` the published-state cold path, whose row adds [inexactFiles].
 */
internal data class LinkQueryRow(
    val side: String,
    val kind: String,
    val member: String,
    val path: String,
    val ms: Double,
    val largestScc: Int,
    val settleNs: Long,
    val inexactFiles: Int?,
)

/** One query of [kind] to time: its row's [path], and the calls that answer it in a session and in a service. */
private class LinkQuery(
    val kind: String,
    val path: String,
    val answer: (LuaLinkSession) -> Unit,
    val serve: (LuaLinkService) -> Unit,
)

/** One member's selected files by URL, and the engine's kinds per file (null: not read in time). */
private class MemberRun(
    val name: String,
    val files: List<CorpusMemberFile>,
    val engine: Map<String, Map<String, String>?>,
)

/** One session's queries of every selected file's export, in one order, and what its links cost. */
private class LinkPass(
    val session: LuaLinkSession,
    val renderings: Map<String, String>,
    val export: LinkExportPass,
)

/**
 * The export pass alone: its time, and a copy of the SCCs it linked. Later reads (coverage's R2
 * `session.global`) link further owners into the session, and must not count toward these.
 */
private class LinkExportPass(
    val millis: Long,
    val sccs: List<LuaLinkedScc>,
)

/**
 * TYPE-25-02 phase 4: the export sweep over `tooling/corpus/type-corpus.json`. Per member, one session
 * queries every selected file's export in URL order and another in reverse URL order. **Gates:** every
 * export renders the same in both, no SCC is capped, and nothing is read off the file graph's edges
 * (a logged error). **Reported**, per member and in total: link statistics and DR-02's coverage.
 *
 * Opt-in only (`build.gradle.kts`): `test -PwithLinkSweep --rerun --no-build-cache --tests
 * '*LinkExportSweep*'`, after `tooling/corpus/fetch-corpus.py --manifest tooling/corpus/type-corpus.json`.
 */
@RunWith(JUnit4::class)
@FixMethodOrder(MethodSorters.NAME_ASCENDING)
class LuaLinkExportSweepTest : BasePlatformTestCase() {
    private var memberFixture: CorpusMemberFixture? = null

    private val repoRoot: File get() = File(testDataPath)
    private val outputDir: File get() = File(repoRoot, OUTPUT_DIR).also { it.mkdirs() }

    override fun getTestDataPath(): String = System.getProperty("user.dir")

    override fun setUp() {
        super.setUp()
        memberFixture = CorpusMemberFixture.forLinkSweep(project, testRootDisposable, repoRoot)
    }

    override fun tearDown() {
        try {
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

    /** The total coverage, reported and not gated: R5 is TYPE-25-03's. */
    @Test
    fun testZzTotal() {
        val total = totalOf(readRows())
        File(outputDir, "total.txt").writeText(total + "\n")
        println("[link-sweep] $total")
    }

    private fun readRows(): List<LinkSweepRow> {
        val sweep = File(outputDir, "sweep.jsonl")
        if (!sweep.isFile) return emptyList()
        val gson = Gson()
        return sweep.readLines().filter { it.isNotBlank() }.map { gson.fromJson(it, LinkSweepRow::class.java) }
    }

    private fun totalOf(rows: List<LinkSweepRow>): String {
        val known = rows.sumOf { it.engineKnownPaths }
        val equal = rows.sumOf { it.engineKnownEqual }
        val coverage = if (known == 0) 0.0 else equal.toDouble() / known
        return listOf(
            "members=${rows.size}",
            "files=${rows.sumOf { it.files }}",
            "engineKnownPaths=$known",
            "engineKnownEqual=$equal",
            "coverage=${"%.4f".format(coverage)}",
            "linkMs=${rows.sumOf { it.linkMs }}",
            "maxLinkMs=${rows.maxOfOrNull { it.linkMs } ?: 0}",
            "largestScc=${rows.maxOfOrNull { it.largestScc } ?: 0}",
            "maxPasses=${rows.maxOfOrNull { it.maxPasses } ?: 0}",
        ).joinToString(" ")
    }

    private fun sweepMember(name: String) {
        val files = requireNotNull(memberFixture).linkSweepFiles(myFixture, name)
        val run = MemberRun(name, files, files.associate { it.path to engineKinds(it.file) })
        runReadAction { files.forEach { LuaSummaries.of(it.file.virtualFile, project) } }
        val forward = linkPass(files)
        val reverse = linkPass(files.reversed())
        val row = rowOf(run, forward, reverse)
        File(outputDir, "sweep.jsonl").appendText(Gson().toJson(row) + "\n")
        println("[link-sweep:$name] ${Gson().toJson(row)}")
        sessionQueries(name, files)
        serviceQueries(name, files)
        assertEquals("$name: exports that render differently in URL and reverse URL order", 0, row.renderingsDiffer)
        assertEquals("$name: capped SCCs", 0, row.cappedSccs)
        assertEquals("$name: reads off the file graph's edges", 0, row.offEdgeReads)
    }

    /**
     * TYPE-25-04 commit A: per kind (`export`, `global`, `class`, `declaration`), a new session answers each of
     * that kind's queries, each timed alone, with the largest SCC it linked; appended to `queries.jsonl`.
     */
    private fun sessionQueries(
        member: String,
        files: List<CorpusMemberFile>,
    ) {
        val queries = runReadAction { queriesOf(files) }
        val gson = Gson()
        val rows =
            queries.groupBy { it.kind }.flatMap { (_, ofKind) ->
                val session = LuaLinkSession(project)
                ofKind.map { timed(session, member, it) }
            }
        File(outputDir, "queries.jsonl").appendText(rows.joinToString("") { gson.toJson(it) + "\n" })
    }

    private fun timed(
        session: LuaLinkSession,
        member: String,
        query: LinkQuery,
    ): LinkQueryRow {
        val before = session.linkedSccs.size
        val startNs = System.nanoTime()
        runReadAction { query.answer(session) }
        val ms = (System.nanoTime() - startNs) / 1_000_000.0
        val linked = session.linkedSccs.drop(before)
        val largest = linked.maxOfOrNull { it.cells.size } ?: 0
        return LinkQueryRow("session", query.kind, member, query.path, ms, largest, linked.sumOf { it.settleNs }, null)
    }

    /**
     * TYPE-25-04 Gate 1's service side: commit A's queries, a new [LuaLinkService] per kind, each timed as
     * `refresh()` and the query in one read action; appended to `queries.jsonl`. After each kind, the time to
     * rank its final state is printed (ranks are computed on first use, and nothing in Phase 2 uses them).
     */
    private fun serviceQueries(
        member: String,
        files: List<CorpusMemberFile>,
    ) {
        val queries = runReadAction { queriesOf(files) }
        val gson = Gson()
        val rows =
            queries.groupBy { it.kind }.flatMap { (kind, ofKind) ->
                val service = LuaLinkService(project)
                ofKind.map { timedService(service, member, it) }
            }
        File(outputDir, "queries.jsonl").appendText(rows.joinToString("") { gson.toJson(it) + "\n" })
    }

    private fun timedService(
        service: LuaLinkService,
        member: String,
        query: LinkQuery,
    ): LinkQueryRow {
        val linked = mutableListOf<LuaLinkedScc>()
        LuaLinkMeter.linkedSink = { linked += it }
        val ms =
            try {
                val startNs = System.nanoTime()
                runReadAction {
                    service.refresh()
                    query.serve(service)
                }
                (System.nanoTime() - startNs) / 1_000_000.0
            } finally {
                LuaLinkMeter.linkedSink = null
            }
        val largest = linked.maxOfOrNull { it.cells.size } ?: 0
        val settleNs = linked.sumOf { it.settleNs }
        return LinkQueryRow("service", query.kind, member, query.path, ms, largest, settleNs, service.inexactFiles())
    }

    /** Every export by URL, then each declared global and class name sorted, then 20 declarations per file. */
    private fun queriesOf(files: List<CorpusMemberFile>): List<LinkQuery> {
        val summaries = files.map { it to LuaSummaries.of(it.file.virtualFile, project) }
        val globals =
            summaries
                .flatMap {
                    it.second
                        ?.globals
                        ?.keys
                        .orEmpty()
                }.toSortedSet()
        val classes =
            summaries
                .flatMap {
                    it.second
                        ?.classParts
                        ?.keys
                        .orEmpty()
                }.toSortedSet()
        return files.map { exportQuery(it) } +
            globals.map { name -> LinkQuery("global", "g:$name", { it.global(name) }, { it.global(name) }) } +
            classes.map { name -> LinkQuery("class", "c:$name", { it.linkedClass(name) }, { it.linkedClass(name) }) } +
            summaries.flatMap { (file, summary) -> declarationQueries(file, summary) }
    }

    private fun exportQuery(file: CorpusMemberFile): LinkQuery {
        val virtualFile = file.file.virtualFile
        return LinkQuery("export", file.path, { it.export(virtualFile) }, { it.export(virtualFile) })
    }

    private fun declarationQueries(
        file: CorpusMemberFile,
        summary: LuaFileSummary?,
    ): List<LinkQuery> {
        val virtualFile = file.file.virtualFile
        return summary?.declarations?.keys.orEmpty().take(DECLARATIONS_PER_FILE).map { path ->
            LinkQuery("declaration", "${file.path}#$path", {
                it.declaration(virtualFile, path)
            }, { it.declaration(virtualFile, path) })
        }
    }

    private fun linkPass(files: List<CorpusMemberFile>): LinkPass {
        val session = LuaLinkSession(project)
        val startNs = System.nanoTime()
        runReadAction { files.forEach { session.export(it.file.virtualFile) } }
        val export = LinkExportPass((System.nanoTime() - startNs) / 1_000_000L, session.linkedSccs.toList())
        val renderings = runReadAction { files.associate { it.path to renderExport(session, it.file) } }
        return LinkPass(session, renderings, export)
    }

    private fun renderExport(
        session: LuaLinkSession,
        file: LuaFile,
    ): String = LuaLinkRendering.render(session.export(file.virtualFile) ?: LuaLinkValue.EMPTY, session.reader)

    private fun rowOf(
        run: MemberRun,
        forward: LinkPass,
        reverse: LinkPass,
    ): LinkSweepRow {
        val files = run.files
        val sccs = forward.export.sccs
        val coverage = coverageOf(run, forward.session)
        return LinkSweepRow(
            member = run.name,
            files = files.size,
            linkedFiles = sccs.sumOf { it.cells.size },
            sccs = sccs.size,
            largestScc = sccs.maxOfOrNull { it.cells.size } ?: 0,
            maxPasses = sccs.maxOfOrNull { it.passes } ?: 0,
            cappedSccs = (forward.session.linkedSccs + reverse.session.linkedSccs).count { it.capped },
            linkMs = forward.export.millis,
            reverseLinkMs = reverse.export.millis,
            renderingsDiffer = files.count { forward.renderings[it.path] != reverse.renderings[it.path] },
            offEdgeReads = forward.session.offEdgeReads + reverse.session.offEdgeReads,
            engineNotRead = coverage.engineNotRead,
            engineKnownPaths = coverage.engineKnownPaths,
            engineKnownEqual = coverage.engineKnownEqual,
        )
    }

    /** DR-02's figure for one member; its mismatches go to `mismatches.tsv` (TYPE-25-06 design 4.2). */
    private fun coverageOf(
        run: MemberRun,
        session: LuaLinkSession,
    ): Coverage {
        val coverage = Coverage()
        run.files.forEach {
            coverage.add(FileKinds(run.name, it.path, run.engine[it.path], linkedKinds(session, it.file)))
        }
        if (coverage.mismatches.isNotEmpty()) {
            File(outputDir, "mismatches.tsv").appendText(coverage.mismatches.joinToString("") { it + "\n" })
        }
        return coverage
    }

    /** `R` from the export, `G:<name>` from R2's value of each global the file's summary declares. */
    private fun linkedKinds(
        session: LuaLinkSession,
        file: LuaFile,
    ): Map<String, String> =
        runReadAction {
            val out = linkedMapOf<String, String>()
            val kinds = LinkedKinds(session.reader, out)
            kinds.walk(session.export(file.virtualFile) ?: LuaLinkValue.EMPTY, "R", 0)
            LuaSummaries.of(file.virtualFile, project)?.globals?.keys?.sorted()?.forEach {
                kinds.walk(session.global(it), "G:$it", 0)
            }
            out
        }

    /** The engine's module type (the file's return type) and its declared globals, in its own read action. */
    private fun engineKinds(file: LuaFile): Map<String, String>? {
        val indicator = EmptyProgressIndicator()
        val deadline =
            AppExecutorUtil.getAppScheduledExecutorService().schedule({
                indicator.cancel()
            }, ENGINE_DEADLINE_MS, TimeUnit.MILLISECONDS)
        return try {
            ProgressManager.getInstance().runProcess(Computable { runReadAction { engineKindsOf(file) } }, indicator)
        } catch (cancelled: ProcessCanceledException) {
            null
        } catch (failure: RuntimeException) {
            println("[link-sweep] engine failed on ${file.virtualFile.path}: $failure")
            null
        } finally {
            deadline.cancel(false)
        }
    }

    private fun engineKindsOf(file: LuaFile): Map<String, String> {
        val snapshot = LuaTypesSnapshot.forFile(file) as LuaTypesSnapshot
        val out = linkedMapOf<String, String>()
        val kinds = EngineKinds(out)
        kinds.walk(snapshot.graphTypeToLuaType(snapshot.getFileReturnType()), "R", 0)
        snapshot.declaredGlobalNames().sorted().forEach { name ->
            val type = snapshot.getGlobalType(name)
            val converted =
                if (type == LuaGraphType.Undefined ||
                    type == LuaGraphType.Any
                ) {
                    null
                } else {
                    snapshot.graphTypeToLuaType(type)
                }
            kinds.walk(converted, "G:$name", 0)
        }
        return out
    }

    private companion object {
        const val OUTPUT_DIR = "build/link-sweep"
        const val ENGINE_DEADLINE_MS = 30_000L
        const val DECLARATIONS_PER_FILE = 20
    }
}

/** One file's engine-known kinds against the linker's, for [Coverage.add] (TYPE-25-06 design 4.2). */
private class FileKinds(
    val member: String,
    val file: String,
    val engine: Map<String, String>?,
    val linked: Map<String, String>,
)

/** DR-02's figure: engine-known paths whose kinds match, over engine-known paths. */
private class Coverage {
    var engineKnownPaths = 0
    var engineKnownEqual = 0
    var engineNotRead = 0
    val mismatches = mutableListOf<String>()

    fun add(kinds: FileKinds) {
        val engine = kinds.engine
        if (engine == null) {
            engineNotRead++
            return
        }
        engine.forEach { (path, kind) ->
            if (kind != "?") {
                engineKnownPaths++
                val linkedKind = kinds.linked[path]
                if (linkedKind == kind) {
                    engineKnownEqual++
                } else {
                    mismatches += "${kinds.member}\t${kinds.file}\t$path\t$kind\t$linkedKind"
                }
            }
        }
    }
}
