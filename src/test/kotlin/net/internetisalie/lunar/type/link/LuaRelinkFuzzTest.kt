package net.internetisalie.lunar.type.link

import com.intellij.openapi.application.runReadAction
import com.intellij.openapi.command.WriteCommandAction
import com.intellij.openapi.fileEditor.FileDocumentManager
import com.intellij.openapi.progress.ProcessCanceledException
import com.intellij.openapi.vfs.VfsUtil
import com.intellij.openapi.vfs.VirtualFile
import com.intellij.psi.PsiDocumentManager
import com.intellij.psi.PsiFileFactory
import com.intellij.psi.search.GlobalSearchScope
import com.intellij.util.indexing.FileBasedIndex
import net.internetisalie.lunar.lang.LuaFileType
import net.internetisalie.lunar.lang.indexing.LuaSummaryIndex
import net.internetisalie.lunar.lang.psi.LuaFile
import net.internetisalie.lunar.lang.psi.types.link.LuaExportKey
import net.internetisalie.lunar.lang.psi.types.link.LuaFileSummary
import net.internetisalie.lunar.lang.psi.types.link.LuaLinkService
import net.internetisalie.lunar.lang.psi.types.link.LuaRelinkKind
import net.internetisalie.lunar.lang.psi.types.link.LuaRelinkReport
import net.internetisalie.lunar.lang.psi.types.link.LuaSummaries
import net.internetisalie.lunar.lang.psi.types.link.LuaSummarizer
import java.io.File
import kotlin.random.Random

/** One tie order's service in a case, the generation before the edit, the edit's report, and a crash. */
private class LuaFuzzOrder(
    val name: String,
    val service: LuaLinkService,
) {
    var generation = 0L
    var report: LuaRelinkReport? = null
    var crash: String? = null
}

/** The generator's modes: DR-14's programs, with the generic declarations, and the structure mode's edit forms. */
internal enum class LuaFuzzMode {
    PLAIN,
    GENERIC,
    STRUCTURE,
}

/** A case's files before the edit, by stem, in [root]. */
private class LuaFuzzTree(
    val case: LuaFuzzCase,
    val dir: String,
    val files: Map<String, VirtualFile>,
) {
    val root: VirtualFile = requireNotNull(files.values.first().parent)

    fun afterText(stem: String): String = LuaFuzzText.text(case.after.getValue(stem), dir)

    /** The before file an after stem names, if it existed before the edit. */
    fun beforeFile(stem: String): VirtualFile? =
        files[stem]?.takeIf { case.afterStem(stem) == stem }
            ?: case.moves.renamed.entries
                .firstOrNull { it.value == stem }
                ?.let { files[it.key] }

    fun queried(): List<VirtualFile> = files.filterKeys { it !in case.moves.outside }.values.toList()
}

/** A case's results per order, and the edge cases its edit reached. */
private class LuaFuzzRun(
    val results: Map<String, LuaFuzzResult>,
    val reached: List<String>,
)

/**
 * TYPE-25-04 Phase 4, the relink fuzzer (design §3.5; a port of DR-14's `fine2/src/Dr13FuzzTest.kt`): per seed a
 * tiny generated project in `fs<seed>`, every export, global, class and declaration path queried in each tie
 * order, one generated edit refreshed, and every relinked cell, watched answer and stored watch compared with a
 * fresh session's. `-PrelinkFuzzRuns=<n>` runs [testLongRun]; `-PnoSettle` builds every service with no settle.
 */
class LuaRelinkFuzzTest : LuaRelinkTestCase() {
    fun testFixedSeeds() {
        val seeds = ((1L..FIXED_SEEDS) + PINNED_SEEDS).distinct()
        assertClean("fixed", run("fixed", seeds, LuaFuzzMode.PLAIN))
    }

    fun testGenericSeeds() {
        val seeds = ((1L..GENERIC_SEEDS) + GENERIC_PINNED_SEEDS).distinct()
        assertClean("generic", run("generic", seeds, LuaFuzzMode.GENERIC))
    }

    fun testStructureSeeds() {
        assertClean("structure", run("structure", (1L..STRUCTURE_SEEDS).toList(), LuaFuzzMode.STRUCTURE))
    }

    fun testLongRun() {
        val runs = System.getProperty("lunar.relinkFuzz.runs")?.toIntOrNull() ?: return
        val first = System.getProperty("lunar.relinkFuzz.seed")?.toLongOrNull() ?: 1L
        val mode =
            when {
                System.getProperty("lunar.relinkFuzz.structure")?.toBoolean() == true -> LuaFuzzMode.STRUCTURE
                System.getProperty("lunar.relinkFuzz.generic")?.toBoolean() == true -> LuaFuzzMode.GENERIC
                else -> LuaFuzzMode.PLAIN
            }
        val tag = if (mode == LuaFuzzMode.PLAIN) "long" else "long-${mode.name.lowercase()}"
        val stats = run(tag, (first until first + runs).toList(), mode)
        assertClean(tag, stats)
        if (mode == LuaFuzzMode.STRUCTURE) return
        ORDERS.keys.forEach { order ->
            assertTrue(
                "$order REBUILT ${stats.rebuiltCases(order)} of ${stats.cases}",
                stats.rebuiltCases(order) * 100 <= stats.cases,
            )
        }
    }

    private fun assertClean(
        tag: String,
        stats: LuaFuzzStats,
    ) {
        val failed = ORDERS.keys.filter { stats.mismatches(it) > 0 || stats.crashes(it) > 0 }
        assertTrue("$tag failing seeds ${stats.failingSeeds}\n${stats.failures.take(MAX_MESSAGE)}", failed.isEmpty())
    }

    private fun run(
        tag: String,
        seeds: List<Long>,
        mode: LuaFuzzMode,
    ): LuaFuzzStats {
        val stats = LuaFuzzStats(ORDERS.keys.toList())
        current = stats
        val start = System.nanoTime()
        seeds.forEach { seed -> runSeed(seed, mode, stats) }
        val summary = stats.summary(if (SETTLE) tag else "$tag-noSettle", (System.nanoTime() - start) / 1_000_000)
        println(summary)
        val out = File(System.getProperty("user.dir"), "build/relink-fuzz").also { it.mkdirs() }
        val name = if (SETTLE) tag else "$tag-noSettle"
        File(out, "$name-summary.txt").writeText(summary)
        File(out, "$name-failures.txt").writeText(stats.failures.toString())
        return stats
    }

    private fun runSeed(
        seed: Long,
        mode: LuaFuzzMode,
        stats: LuaFuzzStats,
    ) {
        val case = caseOf(seed, mode)
        val dir = "fs$seed"
        val run = runCase(case, dir)
        stats.add(seed, run.results)
        val shape = case.shape.substringBefore('(')
        val outcomes =
            run.results.values
                .map { "outcome:$shape:${it.kind}" }
                .distinct()
        stats.reach(run.reached + "shape:$shape" + if (mode == LuaFuzzMode.STRUCTURE) outcomes else emptyList())
        if (run.results.values.none { it.failed }) return
        stats.failures.append("[relinkFuzz:FAIL] seed=$seed shape=${case.shape} mode=$mode\n")
        stats.failures.append(LuaFuzzText.describe(case, dir))
        run.results.forEach { (order, result) -> stats.failures.append(resultText(order, result)) }
        if (stats.failingSeeds.size <= MAX_SHRUNK) stats.failures.append(timed("shrink") { shrunk(case, dir, run) })
    }

    /** The run's stats, which time each phase of a case. */
    private var current: LuaFuzzStats? = null

    private fun <T> timed(
        phase: String,
        action: () -> T,
    ): T = current?.timed(phase, action) ?: action()

    private fun resultText(
        order: String,
        result: LuaFuzzResult,
    ): String = "  $order: ${result.counts} kind=${result.kind} crash=${result.crash}\n${result.details}"

    /** The minimal case, shrunk in the first failing order, and its results in both orders. */
    private fun shrunk(
        case: LuaFuzzCase,
        dir: String,
        run: LuaFuzzRun,
    ): String {
        val order =
            run.results.entries
                .first { it.value.failed }
                .key
        val shrinker = LuaFuzzShrinker { candidate -> runCase(candidate, dir).results.getValue(order).failed }
        val small = shrinker.shrink(case)
        val again = runCase(small, dir)
        return buildString {
            append("  shrink: ${shrinker.steps} steps, ${shrinker.tries} tries; MINIMAL (shrunk in $order):\n")
            append(LuaFuzzText.describe(small, dir))
            again.results.forEach { (name, result) -> append(resultText(name, result)) }
        }
    }

    /** DR-14's case of [seed]: the program, then edits drawn until one changes a file's text; or one move. */
    private fun caseOf(
        seed: Long,
        mode: LuaFuzzMode,
    ): LuaFuzzCase {
        val gen = LuaFuzzGen(Random(seed), mode != LuaFuzzMode.PLAIN)
        val before = gen.program()
        if (mode == LuaFuzzMode.STRUCTURE) return gen.move(before)
        var after = before
        var shape = ""
        repeat(EDIT_DRAWS) {
            if (sameText(before, after)) {
                val (edited, drawn) = gen.edit(before)
                after = edited
                shape = drawn
            }
        }
        return LuaFuzzCase(before, after, shape)
    }

    private fun sameText(
        before: Map<String, List<LuaFuzzStmt>>,
        after: Map<String, List<LuaFuzzStmt>>,
    ): Boolean =
        before.keys.all {
            LuaFuzzText.text(before.getValue(it), "x") ==
                LuaFuzzText.text(after.getValue(it), "x")
        }

    private fun runCase(
        case: LuaFuzzCase,
        dir: String,
    ): LuaFuzzRun {
        val files = LinkedHashMap<String, VirtualFile>()
        timed("add") {
            case.before.forEach { (stem, stmts) ->
                val path = "$dir/${LuaFuzzText.fileName(stem)}"
                files[stem] = hold(myFixture.addFileToProject(path, LuaFuzzText.text(stmts, dir))).virtualFile
            }
            indexed()
        }
        val tree = LuaFuzzTree(case, dir, files)
        try {
            return runFiles(tree)
        } finally {
            timed("remove") { remove(tree.root) }
        }
    }

    /** The case in [tree], which holds the "before" files: keys gathered, each order queried, edited, compared. */
    private fun runFiles(tree: LuaFuzzTree): LuaFuzzRun {
        val beforeKeys = timed("keys") { keysOf(tree.queried()) }
        val afterKeys = timed("keys") { afterKeysOf(tree) }
        val keys = LuaRelinkChecks.queryOrder(beforeKeys + afterKeys)
        val orders = ORDERS.map { (name, byKey) -> LuaFuzzOrder(name, LuaLinkService(project, byKey, SETTLE)) }
        orders.forEach { order ->
            guarded(order) { order.generation = timed("query") { queried(order.service, keys) } }
        }
        val outside = outsideReach(tree, orders)
        timed("edit") { edited(tree) }
        orders.forEach { order -> guarded(order) { order.report = timed("relink") { refreshed(order.service) } } }
        val results = orders.associate { it.name to resultOf(it) }
        val texts =
            tree.case.after.keys
                .map { tree.afterText(it) }
        return LuaFuzzRun(results, reached(beforeKeys, afterKeys, texts) + outside)
    }

    /**
     * The keys the queried files will hold after the edit, from a summary of each new text (not the index), so a
     * declaration path the edit adds is queried, as absent, before it; a created file's globals and classes only.
     */
    private fun afterKeysOf(tree: LuaFuzzTree): List<LuaExportKey> =
        runReadAction {
            tree.case.after.keys
                .filter { it !in tree.case.moves.outside }
                .sorted()
                .flatMap { stem ->
                    val summary = summaryOf(stem, tree.afterText(stem))
                    val file = tree.beforeFile(stem)
                    if (file != null) {
                        keysOf(idOf(file), summary)
                    } else {
                        keysOf(-1, summary).filter { it is LuaExportKey.Global || it is LuaExportKey.Class }
                    }
                }
        }

    /** The summary of [text] as file [stem]; none off Lua. */
    private fun summaryOf(
        stem: String,
        text: String,
    ): LuaFileSummary? {
        if ('.' in stem) return null
        val psi = PsiFileFactory.getInstance(project).createFileFromText("$stem.lua", LuaFileType, text)
        return (psi as? LuaFile)?.let { LuaSummarizer().summarize(it) }
    }

    /** Whether the case's files never queried were linked by any order's queries. */
    private fun outsideReach(
        tree: LuaFuzzTree,
        orders: List<LuaFuzzOrder>,
    ): List<String> {
        val ids =
            tree.case.moves.outside
                .mapNotNull { tree.files[it] }
                .map { idOf(it) }
        if (ids.isEmpty()) return emptyList()
        val linked = orders.any { order -> ids.any { it in order.service.linkedFileIds() } }
        return listOf(if (linked) "outside:linked" else "outside:unlinked")
    }

    /** The edit in one write command, no refresh: renames, deletions and creations, and every text, in case order. */
    private fun edited(tree: LuaFuzzTree) {
        WriteCommandAction.runWriteCommandAction(project) {
            if (tree.case.moves.movesFirst) {
                moved(tree)
                retexted(tree)
            } else {
                retexted(tree)
                moved(tree)
            }
        }
    }

    private fun moved(tree: LuaFuzzTree) {
        tree.case.moves.renamed.forEach { (from, to) ->
            tree.files.getValue(from).rename(this, LuaFuzzText.fileName(to))
        }
        tree.case.deleted().forEach { tree.files.getValue(it).delete(this) }
        tree.case.created().forEach { stem ->
            VfsUtil.saveText(tree.root.createChildData(this, LuaFuzzText.fileName(stem)), tree.afterText(stem))
        }
    }

    /** Every surviving file's new text, set even when unchanged, as the plain mode always has (a full update). */
    private fun retexted(tree: LuaFuzzTree) {
        tree.files.forEach { (stem, file) ->
            val text = tree.case.afterStem(stem)?.let { tree.afterText(it) } ?: return@forEach
            requireNotNull(FileDocumentManager.getInstance().getDocument(file)).setText(text)
        }
    }

    /** Every export of [files], and every global, class and declaration path their summaries hold. */
    private fun keysOf(files: Collection<VirtualFile>): List<LuaExportKey> =
        runReadAction { files.sortedBy { it.url }.flatMap { keysOf(idOf(it), LuaSummaries.of(it, project)) } }

    private fun keysOf(
        id: Int,
        summary: LuaFileSummary?,
    ): List<LuaExportKey> =
        listOf(LuaExportKey.Module(id)) +
            summary
                ?.globals
                ?.keys
                .orEmpty()
                .map { LuaExportKey.Global(it) } +
            summary
                ?.classParts
                ?.keys
                .orEmpty()
                .map { LuaExportKey.Class(it) } +
            summary
                ?.declarations
                ?.keys
                .orEmpty()
                .map { LuaExportKey.Declaration(id, it) }

    /** Every key asked of [target]; then the generation `refresh()` returns, the one before the edit. */
    private fun queried(
        target: LuaLinkService,
        keys: List<LuaExportKey>,
    ): Long =
        runReadAction {
            keys.forEach { LuaRelinkChecks.ask(target, it) }
            target.refresh()
        }

    /** `refreshNow()` (commit, index, `refresh()`) on [target]; the report it published, if any. */
    private fun refreshed(target: LuaLinkService): LuaRelinkReport? {
        service = target
        synchronized(reports) { reports.clear() }
        refreshNow()
        return synchronized(reports) { reports.lastOrNull() }
    }

    private fun guarded(
        order: LuaFuzzOrder,
        action: () -> Unit,
    ) {
        if (order.crash != null) return
        try {
            action()
        } catch (cancel: ProcessCanceledException) {
            throw cancel
        } catch (failure: Throwable) {
            order.crash =
                "${failure::class.simpleName}: ${failure.message?.take(
                    MAX_CRASH,
                )} @ ${failure.stackTrace.take(4).joinToString(" < ")}"
        }
    }

    /** A case is compared with a fresh session: a REBUILT one by its answers only, as its cells were dropped. */
    private fun resultOf(order: LuaFuzzOrder): LuaFuzzResult {
        val counts = LuaFuzzCounts()
        val details = StringBuilder()
        val rebuilt = order.report?.outcome == LuaRelinkKind.REBUILT
        guarded(order) {
            service = order.service
            val checks = LuaRelinkChecks(order.service)
            val fresh = timed("scratch") { checks.scratch() }
            if (!rebuilt) timed("cells") { checks.cellMismatches(fresh, counts, details) }
            if (!rebuilt) counts.stale += timed("stale") { checks.staleWatches(fresh, order.generation) }
            counts.answer += timed("answers") { checks.answerMismatches(fresh) }
        }
        return LuaFuzzResult(counts, order.report, order.crash, details.toString())
    }

    /** The edge cases this case's edit reached, beyond its shape. */
    private fun reached(
        before: List<LuaExportKey>,
        after: List<LuaExportKey>,
        afterTexts: Collection<String>,
    ): List<String> {
        val edges = mutableListOf<String>()
        val beforeDecls = before.filterIsInstance<LuaExportKey.Declaration>().toSet()
        val afterDecls = after.filterIsInstance<LuaExportKey.Declaration>().toSet()
        if (after.isNotEmpty() && (afterDecls - beforeDecls).isNotEmpty()) edges += "declarationAdded"
        if (after.isNotEmpty() && (beforeDecls - afterDecls).isNotEmpty()) edges += "declarationRemoved"
        val text = afterTexts.joinToString("\n")
        LuaFuzzText.CALLABLES.values.filter { Regex("""(?<!function )\b$it\(""").containsMatchIn(text) }.forEach {
            edges +=
                "call:$it"
        }
        return edges
    }

    private fun remove(root: VirtualFile) {
        FileDocumentManager.getInstance().saveAllDocuments()
        WriteCommandAction.runWriteCommandAction(project) { root.delete(this) }
        indexed()
        releaseHeld()
    }

    /** Commits every document and brings the summary index up to date, refreshing no service. */
    private fun indexed() {
        PsiDocumentManager.getInstance(project).commitAllDocuments()
        runReadAction {
            FileBasedIndex.getInstance().ensureUpToDate(
                LuaSummaryIndex.NAME,
                project,
                GlobalSearchScope.allScope(project),
            )
        }
    }

    private companion object {
        /**
         * The plan's range is 1 to 480; two of three builder runs of the 483 cases took over 45 s (48.8 s and 46.2 s),
         * so only the range is cut, never a pinned seed (TYPE-25-04 Phase 4 result).
         */
        const val FIXED_SEEDS = 400L
        const val GENERIC_SEEDS = 100L
        const val STRUCTURE_SEEDS = 150L

        /** The first generic-mode seed of a 9853-seed run to fail with the union env in place of monotone R5. */
        val GENERIC_PINNED_SEEDS = listOf(547L)

        /**
         * DR-14's seeds 123, 282, 458 and 642 and DR-13's 1882; 2280 is the first seed of a 9853-seed run to fail
         * with the linker absorbing in cells, which the range leaves green (TYPE-25-04 Phase 4 result).
         */
        val PINNED_SEEDS = listOf(123L, 282L, 458L, 642L, 1882L, 2280L)
        const val EDIT_DRAWS = 10
        const val MAX_SHRUNK = 3
        const val MAX_MESSAGE = 20_000
        const val MAX_CRASH = 200

        /** Order name to `byKey`: the history-free key order, and plain key value (design §3.5 Key order). */
        val ORDERS = linkedMapOf("free" to false, "byKey" to true)

        /** False under `-PnoSettle` (TYPE-25-04 Phase 3, The settle's falsifier). */
        val SETTLE = System.getProperty("lunar.link.noSettle")?.toBoolean() != true
    }
}
