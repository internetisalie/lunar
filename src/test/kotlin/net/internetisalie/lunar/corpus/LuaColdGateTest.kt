package net.internetisalie.lunar.corpus

import com.google.gson.Gson
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import kotlin.math.ceil

/** One query's baseline and service rows from the same run. */
private class ColdGatePair(
    val base: LinkQueryRow,
    val service: LinkQueryRow,
)

/**
 * TYPE-25-04 Gate 1: the patch goal's absolute bound on the service's cold path. Reads
 * `<dir>/session/run<n>.jsonl` and `<dir>/service/run<n>.jsonl` and judges each run on its own, pairing rows
 * by `(kind, member, path)`. A run **passes** when no query has `b` ≤ 250 ms and `s` > 250 ms, each kind's
 * nearest-rank P99 of `s` is at most 250 ms, and every service row's `inexactFiles` is 0. Both sides' P99s,
 * the queries over 250 ms with their deltas, and the `ms` and `settleNs` totals are reported, ungated.
 *
 * Opt-in only (`build.gradle.kts`): `test -PcoldGateDir=<dir> --tests '*ColdGate*'`.
 */
class LuaColdGateTest {
    @Test
    fun testColdGate() {
        val dir = File(System.getProperty(DIR_PROPERTY).orEmpty())
        assertTrue("$DIR_PROPERTY must name a directory: $dir", dir.isDirectory)
        val runs = runFiles(File(dir, "service")).map { it.name }
        assertTrue("no service run files under $dir", runs.isNotEmpty())
        val results = runs.map { run -> judge(run, rows(File(dir, "session/$run")), rows(File(dir, "service/$run"))) }
        val report = results.flatMap { it.first }
        val failures = results.flatMap { it.second }
        File(dir, "cold-gate.txt").writeText((report + failures.map { "FAIL $it" }).joinToString("\n", postfix = "\n"))
        report.forEach { println("[cold-gate] $it") }
        assertTrue(failures.joinToString("\n"), failures.isEmpty())
    }

    /** One run's report lines and failures. */
    private fun judge(
        run: String,
        baseRows: List<LinkQueryRow>,
        serviceRows: List<LinkQueryRow>,
    ): Pair<List<String>, List<String>> {
        val base = baseRows.associateBy { Triple(it.kind, it.member, it.path) }
        val pairs =
            serviceRows.mapNotNull { service ->
                base[Triple(service.kind, service.member, service.path)]?.let { ColdGatePair(it, service) }
            }
        val failures = kindFailures(pairs) + crossFailures(pairs) + inexactFailures(serviceRows)
        return report(pairs).map { "$run $it" } to failures.map { "$run $it" }
    }

    private fun rows(file: File): List<LinkQueryRow> {
        val gson = Gson()
        if (!file.isFile) return emptyList()
        return file.readLines().filter { it.isNotBlank() }.map { gson.fromJson(it, LinkQueryRow::class.java) }
    }

    private fun runFiles(sideDir: File): List<File> =
        sideDir
            .listFiles { file -> file.name.startsWith("run") && file.name.endsWith(".jsonl") }
            .orEmpty()
            .sortedBy { it.name }

    private fun kindFailures(pairs: List<ColdGatePair>): List<String> =
        pairs.groupBy { it.service.kind }.mapNotNull { (kind, ofKind) ->
            val s = p99(ofKind.map { it.service.ms })
            if (s <= LIMIT_MS) null else "$kind: service P99 $s ms over $LIMIT_MS ms"
        }

    private fun crossFailures(pairs: List<ColdGatePair>): List<String> =
        pairs
            .filter { it.base.ms <= LIMIT_MS && it.service.ms > LIMIT_MS }
            .map { "${describe(it)}: crossed $LIMIT_MS ms" }

    private fun inexactFailures(serviceRows: List<LinkQueryRow>): List<String> =
        serviceRows
            .filter { (it.inexactFiles ?: 0) != 0 }
            .map { "${it.kind} ${it.member} ${it.path}: inexactFiles ${it.inexactFiles}" }

    /** Per kind both P99s; the queries over 250 ms on either side with their delta; both sides' totals. */
    private fun report(pairs: List<ColdGatePair>): List<String> {
        val kinds =
            pairs.groupBy { it.service.kind }.map { (kind, ofKind) ->
                val b = p99(ofKind.map { it.base.ms })
                "kind=$kind queries=${ofKind.size} p99Session=$b p99Service=${p99(ofKind.map { it.service.ms })}"
            }
        val slow =
            pairs
                .filter { maxOf(it.base.ms, it.service.ms) > LIMIT_MS }
                .map { "over ${describe(it)} delta=${it.service.ms - it.base.ms} largestScc=${it.base.largestScc}" }
        return kinds + slow + totals(pairs)
    }

    private fun totals(pairs: List<ColdGatePair>): String {
        val baseMs = pairs.sumOf { it.base.ms }
        val serviceMs = pairs.sumOf { it.service.ms }
        val baseSettle = pairs.sumOf { it.base.settleNs } / NANOS_PER_MS
        val serviceSettle = pairs.sumOf { it.service.settleNs } / NANOS_PER_MS
        return "totals msSession=$baseMs msService=$serviceMs settleMsSession=$baseSettle " +
            "settleMsService=$serviceSettle"
    }

    private fun describe(pair: ColdGatePair): String =
        "${pair.base.kind} ${pair.base.member} ${pair.base.path} b=${pair.base.ms} s=${pair.service.ms}"

    /** The nearest-rank 99th percentile. */
    private fun p99(values: List<Double>): Double {
        val sorted = values.sorted()
        return sorted[(ceil(P99 * sorted.size).toInt() - 1).coerceIn(0, sorted.lastIndex)]
    }

    private companion object {
        const val DIR_PROPERTY = "lunar.coldGate.dir"
        const val P99 = 0.99
        const val LIMIT_MS = 250.0
        const val NANOS_PER_MS = 1_000_000.0
    }
}
