package net.internetisalie.lunar.type.link

import com.intellij.openapi.application.runReadAction
import com.intellij.openapi.progress.EmptyProgressIndicator
import com.intellij.openapi.progress.ProcessCanceledException
import com.intellij.openapi.progress.ProgressManager
import com.intellij.psi.PsiFile
import com.intellij.testFramework.DumbModeTestUtils
import com.intellij.testFramework.LightVirtualFile
import com.intellij.testFramework.fixtures.BasePlatformTestCase
import com.intellij.util.indexing.FileBasedIndex
import net.internetisalie.lunar.lang.LuaFileType
import net.internetisalie.lunar.lang.psi.types.link.LuaExportKey
import net.internetisalie.lunar.lang.psi.types.link.LuaLinkAtom
import net.internetisalie.lunar.lang.psi.types.link.LuaLinkEntryKind
import net.internetisalie.lunar.lang.psi.types.link.LuaLinkKeys
import net.internetisalie.lunar.lang.psi.types.link.LuaLinkMeter
import net.internetisalie.lunar.lang.psi.types.link.LuaLinkNames
import net.internetisalie.lunar.lang.psi.types.link.LuaLinkService
import net.internetisalie.lunar.lang.psi.types.link.LuaLinkSession
import net.internetisalie.lunar.lang.psi.types.link.LuaLinkState
import net.internetisalie.lunar.lang.psi.types.link.LuaLinkValue
import net.internetisalie.lunar.lang.psi.types.link.LuaLinkWatching

/** TYPE-25-02 phase 3: [LuaLinkService]'s no-answer gates, its meter and its cancellation (design §3.8). */
class LuaLinkServiceTest : BasePlatformTestCase() {
    private val service: LuaLinkService get() = LuaLinkService.getInstance(project)

    override fun tearDown() {
        try {
            LuaLinkMeter.sink = null
        } finally {
            super.tearDown()
        }
    }

    private fun add(
        path: String,
        text: String,
    ): PsiFile = myFixture.addFileToProject(path, text)

    private fun idOf(file: PsiFile): List<Int> = listOf(FileBasedIndex.getFileId(file.virtualFile))

    fun testNoSummaryOrPathIsNoAnswer() {
        val text = add("n.txt", "x")
        val m = add("m.lua", "local a = 1\n")

        runReadAction {
            assertNull(service.export(text.virtualFile))
            assertNull(service.declaration(m.virtualFile, "local:zz#0"))
            assertEquals(LuaLinkValue.of(LuaLinkAtom.Prim("number")), service.declaration(m.virtualFile, "local:a#0"))
        }
    }

    fun testOwnerlessClassIsNoAnswer() {
        add("m.lua", "---@class Here\nlocal Here = {}\n")

        runReadAction {
            assertNull(service.linkedClass("Nope"))
            assertEquals(emptyList<String>(), requireNotNull(service.linkedClass("Here")).members.keys.toList())
        }
    }

    fun testDumbModeIsNoAnswer() {
        val m = add("m.lua", "return 1\n")

        DumbModeTestUtils.runInDumbModeSynchronously(project) {
            runReadAction { assertNull(service.export(m.virtualFile)) }
        }
        runReadAction { assertNotNull(service.export(m.virtualFile)) }
    }

    fun testMeterAndCancellation() {
        val c = add("c.lua", "local d = require(\"d\"); local n = d.name\n")
        val d = add("d.lua", "local function helper() return 1 end; return { name = \"s\" }\n")
        val recorded = mutableListOf<List<Int>>()
        LuaLinkMeter.sink = { recorded += it.toList() }

        runReadAction { service.export(c.virtualFile) }

        assertTrue(recorded.toString(), recorded.indexOf(idOf(d)) in 0 until recorded.indexOf(idOf(c)))
        recorded.clear()
        val indicator = EmptyProgressIndicator()
        LuaLinkMeter.sink = { ids ->
            recorded += ids.toList()
            if (ids.toList() == idOf(d)) indicator.cancel()
        }
        val fresh = LuaLinkService(project)
        assertThrows(ProcessCanceledException::class.java) {
            ProgressManager.getInstance().runProcess({ runReadAction { fresh.export(c.virtualFile) } }, indicator)
        }
        assertTrue(recorded.toString(), idOf(d) in recorded)
        assertFalse(recorded.toString(), idOf(c) in recorded)
        assertEquals(emptyList<Int>(), fresh.linkedFileIds().toList())
        LuaLinkMeter.sink = null
        runReadAction {
            assertEquals(LuaLinkValue.of(LuaLinkAtom.Prim("string")), fresh.declaration(c.virtualFile, "local:n#0"))
        }
        val linked = fresh.linkedFileIds().toList()
        assertTrue(linked.toString(), linked.containsAll(idOf(c) + idOf(d)))
    }

    /** A watch added during a snapshot's first build is not bumped past the generation the build started from. */
    fun testFirstBuildStaysValid() {
        val (_, d) = addCaseFive()
        val fresh = LuaLinkService(project)

        val tracker =
            runReadAction {
                val generation = fresh.refresh()
                fresh.export(d.virtualFile)
                fresh.readTracker(setOf(LuaExportKey.Module(idOf(d).single())), generation)
            }

        val first = tracker.modificationCount
        assertTrue("a valid tracker is not negative: $first", first >= 0)
        assertEquals(first, tracker.modificationCount)
    }

    /** A key no query answered has no watch, so its tracker reads as changed. */
    fun testUnwatchedKeyIsChanged() {
        val fresh = LuaLinkService(project)

        val count =
            runReadAction { fresh.readTracker(setOf(LuaExportKey.Global("never")), fresh.refresh()).modificationCount }

        assertEquals(-1L, count)
    }

    /** A key index past 28 bits drops the state (INDEX_OVERFLOW) and the query links again under a new name table. */
    fun testIndexOverflowDrops() {
        val (c, _) = addCaseFive()
        val nearLimit = LuaLinkState.empty(LuaLinkNames(LuaLinkKeys.INDEX_LIMIT - 1), byKey = false)
        val fresh = LuaLinkService(project, nearLimit)

        val value = runReadAction { fresh.declaration(c.virtualFile, "local:n#0") }

        assertEquals(LuaLinkValue.of(LuaLinkAtom.Prim("string")), value)
        assertEquals(1L, runReadAction { fresh.refresh() })
    }

    /**
     * Phase 1 advisory: a file the index does not number has no answer inside a watch's read level too, where
     * the SUMMARY read is recorded, and neither query throws; through the service it has no key, so no watch.
     */
    fun testNonIdFileHasNoAnswerInsideAReadLevel() {
        val light = LightVirtualFile("light.lua", LuaFileType, "local x = 1\nreturn x\n")

        runReadAction {
            val session = LuaLinkSession(project)
            val watching = LuaLinkWatching(session, session.recorder, 0L)
            val answers = watching.recorded { listOf(session.export(light), session.declaration(light, "local:x#0")) }
            assertEquals(listOf<LuaLinkValue?>(null, null), answers.value)
            val fresh = LuaLinkService(project)
            assertNull(fresh.export(light))
            assertNull(fresh.declaration(light, "local:x#0"))
            assertTrue(fresh.watches().isEmpty())
        }
    }

    /** Design §3.5 Watches: a query is answered once, and the watch's reads are that answer's and its rendering's. */
    fun testAnswerRecordedOnce() {
        val (c, _) = addCaseFive()
        val fresh = LuaLinkService(project)
        val cId = idOf(c).single()
        val key = LuaExportKey.Declaration(cId, "local:n#0")

        runReadAction {
            assertEquals(LuaLinkValue.of(LuaLinkAtom.Prim("string")), fresh.declaration(c.virtualFile, "local:n#0"))
            val reads = requireNotNull(fresh.watches()[key]?.reads).toList()
            val session = fresh.freshSession()
            val expected = LuaLinkWatching(session, session.recorder, 0L).watch(key).reads
            assertEquals(expected?.toList(), reads)
            val declRead = LuaLinkKeys.entry(LuaLinkEntryKind.DECL, cId, session.recorder.names.id("local:n#0"))
            assertTrue(reads.toString(), declRead in reads)
            assertTrue(reads.toString(), LuaLinkKeys.entry(LuaLinkEntryKind.SUMMARY, cId, 0) in reads)
        }
    }

    /** Design §3.5 Lookups: a session answers a module from the published lookups, and the hit replays its reads. */
    fun testLookupHitReplays() {
        val d = add("src/d.lua", "return 1\n")
        val x = add("src/x.lua", "return require(\"d\")\n")
        val y = add("src/y.lua", "return require(\"d\")\n")
        val fresh = LuaLinkService(project)

        runReadAction {
            fresh.export(x.virtualFile)
            val first = requireNotNull(fresh.lookups().module("d"))
            fresh.export(y.virtualFile)
            val names = fresh.freshSession().recorder.names
            val moduleRead = LuaLinkKeys.entry(LuaLinkEntryKind.MODULE, 0, names.id("d"))
            val summaryRead = LuaLinkKeys.entry(LuaLinkEntryKind.SUMMARY, idOf(d).single(), 0)
            val cellReads = fresh.cellReads(idOf(y).single()).values.map { it.toList() }
            assertTrue(cellReads.toString(), cellReads.any { moduleRead in it && summaryRead in it })
            assertSame(first, fresh.lookups().module("d"))
        }
    }

    private fun addCaseFive(): Pair<PsiFile, PsiFile> =
        add("c.lua", "local d = require(\"d\"); local n = d.name\n") to
            add("d.lua", "local function helper() return 1 end; return { name = \"s\" }\n")
}
