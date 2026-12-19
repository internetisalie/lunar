package net.internetisalie.lunar.corpus

import com.intellij.openapi.application.runReadAction
import com.intellij.openapi.util.registry.Registry
import com.intellij.testFramework.fixtures.BasePlatformTestCase
import net.internetisalie.lunar.lang.psi.LuaFile
import net.internetisalie.lunar.lang.psi.types.ElementError
import net.internetisalie.lunar.lang.psi.types.LuaTypeEngineSwitch
import org.junit.FixMethodOrder
import org.junit.Test
import org.junit.runner.RunWith
import org.junit.runners.JUnit4
import org.junit.runners.MethodSorters
import java.io.File

/** One file's findings under one engine: the read's status and digest, and its sorted finding lines. */
private class Findings(
    val status: String,
    val digest: Int,
    val lines: List<String>,
)

/**
 * TYPE-25-06 Phase 2: the findings detail behind the parity gate (design 4.2). For each `differs <member> <file>`
 * line of `digest_agreement.py`'s output (the file named by `-PlinkParityDiffers`), reads the file's errors with
 * the engine switch off, then on, and writes `build/link-parity/<member>__<file>.{off,on}.txt`: line 1
 * `status=<status> digest=<errorDigest>`, then one sorted `L<line>@<offset> <SEVERITY> <message> [<text>]` per
 * finding. `tooling/corpus/link_parity.py findings` compares the pairs.
 *
 * Opt-in only (`build.gradle.kts`): `test -PwithLinkParity -PlinkParityDiffers=<file> --rerun --no-build-cache
 * --tests '*LinkParityFindings*'`, after `tooling/corpus/fetch-corpus.py --manifest tooling/corpus/type-corpus.json`.
 */
@RunWith(JUnit4::class)
@FixMethodOrder(MethodSorters.NAME_ASCENDING)
class LuaLinkParityFindingsTest : BasePlatformTestCase() {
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
    fun testM00Luals() = parityMember("luals")

    @Test
    fun testM01Fallo() = parityMember("fallo")

    @Test
    fun testM02Telescope() = parityMember("telescope")

    @Test
    fun testM03Gitsigns() = parityMember("gitsigns")

    @Test
    fun testM04Blinkcmp() = parityMember("blinkcmp")

    @Test
    fun testM05Differ() = parityMember("differ")

    @Test
    fun testM06Weakauras() = parityMember("weakauras")

    @Test
    fun testM07Ouf() = parityMember("ouf")

    @Test
    fun testM08Omniinv() = parityMember("omniinv")

    @Test
    fun testM09Kristal() = parityMember("kristal")

    @Test
    fun testM10Prism() = parityMember("prism")

    @Test
    fun testM11Opensmce() = parityMember("opensmce")

    @Test
    fun testM12Factoryplanner() = parityMember("factoryplanner")

    @Test
    fun testM13Rampant() = parityMember("rampant")

    @Test
    fun testM14Facc() = parityMember("facc")

    @Test
    fun testM15Awesome() = parityMember("awesome")

    @Test
    fun testM16Lain() = parityMember("lain")

    @Test
    fun testM17Somewm() = parityMember("somewm")

    @Test
    fun testM18Bullmq() = parityMember("bullmq")

    @Test
    fun testM19Inngest() = parityMember("inngest")

    @Test
    fun testM20Beequeue() = parityMember("beequeue")

    @Test
    fun testM21Kong() = parityMember("kong")

    @Test
    fun testM22Apisix() = parityMember("apisix")

    @Test
    fun testM23Restyhttp() = parityMember("restyhttp")

    @Test
    fun testM24Tntmetrics() = parityMember("tntmetrics")

    @Test
    fun testM25Tntcrud() = parityMember("tntcrud")

    @Test
    fun testM26Tntqueue() = parityMember("tntqueue")

    @Test
    fun testM27Pokisample() = parityMember("pokisample")

    @Test
    fun testM28Druid() = parityMember("druid")

    @Test
    fun testM29Monarch() = parityMember("monarch")

    @Test
    fun testM30Ldoc() = parityMember("ldoc")

    @Test
    fun testM31Lnko() = parityMember("lnko")

    @Test
    fun testM32Lde() = parityMember("lde")

    @Test
    fun testM33Snabb() = parityMember("snabb")

    @Test
    fun testM34Ljtk() = parityMember("ljtk")

    private fun parityMember(name: String) {
        val listed = differingFiles(name)
        if (listed.isEmpty()) return
        val entry = CorpusManifest.entry(repoRoot, name, CorpusManifest.TYPE_MANIFEST_PATH)
        val fixture = requireNotNull(memberFixture)
        fixture.setUpMember(entry)
        val swept = fixture.copyRoots(myFixture, entry, listed)
        val off = readAll(swept, false)
        val on = readAll(swept, true)
        swept.indices.forEach { write(name, swept[it].path, off[it], on[it]) }
        println("[link-parity:$name] files=${swept.size}")
    }

    /** The `differs <member> <file>` lines of `-PlinkParityDiffers`'s file that name [member]. */
    private fun differingFiles(member: String): List<String> {
        val listing = System.getProperty(DIFFERS_PROPERTY)?.takeIf { it.isNotBlank() } ?: return emptyList()
        return File(listing)
            .readLines()
            .map { it.split(" ", limit = 3) }
            .filter { it.size == 3 && it[0] == "differs" && it[1] == member }
            .map { it[2] }
    }

    private fun readAll(
        files: List<CorpusMemberFile>,
        linked: Boolean,
    ): List<Findings> {
        Registry.get(LuaTypeEngineSwitch.KEY).setValue(linked, testRootDisposable)
        return files.map { read(it.file) }
    }

    private fun read(file: LuaFile): Findings {
        val outcome = CorpusSnapshotReads.readErrors(file, SnapshotCostVerdict.COLD_DEADLINE_MS)
        val errors = outcome.second ?: return Findings(outcome.first, 0, emptyList())
        val lines = runReadAction { errors.map { findingLine(file, it) }.sorted() }
        return Findings(outcome.first, CorpusSnapshotReads.errorDigest(errors), lines)
    }

    private fun findingLine(
        file: LuaFile,
        error: ElementError,
    ): String {
        val offset = error.element.textOffset
        val line = (file.viewProvider.document?.getLineNumber(offset) ?: 0) + 1
        val elementText = error.element.text
        val text = elementText.take(TEXT_CHARS).singleLine()
        val message = error.message.singleLine()
        return "L$line@$offset ${error.severity} $message [$text]"
    }

    private fun write(
        member: String,
        path: String,
        off: Findings,
        on: Findings,
    ) {
        val stem = "${member}__${path.replace('/', '_')}"
        File(outputDir, "$stem.off.txt").writeText(off.render())
        File(outputDir, "$stem.on.txt").writeText(on.render())
    }

    private companion object {
        const val OUTPUT_DIR = "build/link-parity"
        const val DIFFERS_PROPERTY = "lunar.linkParity.differs"
        const val TEXT_CHARS = 60
    }
}

private fun String.singleLine(): String = replace(Regex("\\s*[\\r\\n]+\\s*"), " ")

private fun Findings.render(): String {
    val header = "status=$status digest=$digest"
    return (listOf(header) + lines).joinToString("\n", postfix = "\n")
}
