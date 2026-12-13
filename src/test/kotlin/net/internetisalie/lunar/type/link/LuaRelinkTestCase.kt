package net.internetisalie.lunar.type.link

import com.intellij.openapi.application.WriteAction
import com.intellij.openapi.application.runReadAction
import com.intellij.openapi.command.WriteCommandAction
import com.intellij.openapi.fileEditor.FileDocumentManager
import com.intellij.openapi.vfs.VirtualFile
import com.intellij.openapi.vfs.VirtualFileManager
import com.intellij.psi.PsiDocumentManager
import com.intellij.psi.PsiFile
import com.intellij.psi.search.GlobalSearchScope
import com.intellij.testFramework.IndexingTestUtil
import com.intellij.testFramework.fixtures.BasePlatformTestCase
import com.intellij.util.indexing.FileBasedIndex
import net.internetisalie.lunar.lang.indexing.LuaSummaryIndex
import net.internetisalie.lunar.lang.psi.types.link.LuaLinkCalls
import net.internetisalie.lunar.lang.psi.types.link.LuaLinkInstantiation
import net.internetisalie.lunar.lang.psi.types.link.LuaLinkMeter
import net.internetisalie.lunar.lang.psi.types.link.LuaLinkRendering
import net.internetisalie.lunar.lang.psi.types.link.LuaLinkService
import net.internetisalie.lunar.lang.psi.types.link.LuaLinkSession
import net.internetisalie.lunar.lang.psi.types.link.LuaLinkValue
import net.internetisalie.lunar.lang.psi.types.link.LuaRelinkReport
import net.internetisalie.lunar.lang.psi.types.link.LuaSummaries

/**
 * TYPE-25-04 Phase 3's shared helpers: a live [service] built per test, every refresh's report, edits applied
 * through [refreshMany], and the comparison of the live state with a from-scratch session.
 */
abstract class LuaRelinkTestCase : BasePlatformTestCase() {
    protected lateinit var service: LuaLinkService
    internal val reports = mutableListOf<LuaRelinkReport>()

    /**
     * Every file [add] created, held so its PSI stays loaded: an edit to a file whose PSI was collected fires a
     * file-less `propUnloadedPsi` event, which the change tracker counts as a structure move, so whether an edit
     * is a structure move would depend on the garbage collector.
     */
    private val held = mutableListOf<PsiFile>()

    override fun setUp() {
        super.setUp()
        IndexingTestUtil.waitUntilIndexesAreReady(project)
        service = LuaLinkService(project)
        LuaLinkMeter.relinkSink = { synchronized(reports) { reports += it } }
    }

    override fun tearDown() {
        try {
            LuaLinkMeter.relinkSink = null
            held.clear()
            LuaSummaries.hiddenForTest = null
            LuaLinkCalls.combinationCap = LuaLinkInstantiation.MAX_COMBINATIONS
        } catch (failure: Throwable) {
            addSuppressedException(failure)
        } finally {
            super.tearDown()
        }
    }

    protected fun add(
        path: String,
        vararg lines: String,
    ): VirtualFile = hold(myFixture.addFileToProject(path, lua(*lines))).virtualFile

    /** Keeps [file]'s PSI loaded until tearDown (see [held]). */
    protected fun hold(file: PsiFile): PsiFile = file.also { held += it }

    /** Lets every held file's PSI go, once the files are deleted (the fuzzer's cases, one after another). */
    protected fun releaseHeld() = held.clear()

    protected fun lua(vararg lines: String): String = lines.joinToString("\n", postfix = "\n")

    protected fun idOf(file: VirtualFile): Int = FileBasedIndex.getFileId(file)

    protected fun textOf(file: VirtualFile): String =
        requireNotNull(FileDocumentManager.getInstance().getDocument(file)).text

    /** Every file's new text in one write command, committed and indexed, then one `refresh()`; its generation. */
    protected fun refreshMany(edits: Map<VirtualFile, String>): Long {
        WriteCommandAction.runWriteCommandAction(project) {
            edits.forEach { (file, text) ->
                requireNotNull(FileDocumentManager.getInstance().getDocument(file)).setText(text)
            }
        }
        return refreshNow()
    }

    protected fun refreshEdit(
        file: VirtualFile,
        text: String,
    ): Long = refreshMany(mapOf(file to text))

    /** Appends a space to [file] and refreshes: its count moves, and its summary is read again. */
    protected fun touch(file: VirtualFile): Long = refreshEdit(file, textOf(file) + " ")

    /** Commits, brings the summary index up to date, and refreshes. */
    protected fun refreshNow(): Long {
        PsiDocumentManager.getInstance(project).commitAllDocuments()
        runReadAction {
            FileBasedIndex
                .getInstance()
                .ensureUpToDate(LuaSummaryIndex.NAME, project, GlobalSearchScope.allScope(project))
        }
        return runReadAction { service.refresh() }
    }

    protected fun rename(
        file: VirtualFile,
        name: String,
    ) {
        WriteAction.runAndWait<Throwable> { file.rename(this, name) }
    }

    internal fun lastReport(): LuaRelinkReport = synchronized(reports) { reports.last() }

    protected fun rendering(value: LuaLinkValue?): String =
        value?.let { runReadAction { LuaLinkRendering.render(it, service.publishedReader()) } } ?: "null"

    protected fun exportOf(file: VirtualFile): String = rendering(runReadAction { service.export(file) })

    protected fun globalOf(name: String): String = rendering(runReadAction { service.global(name) })

    protected fun memberOf(
        value: LuaLinkValue?,
        name: String,
    ): String = rendering(runReadAction { service.publishedReader().member(requireNotNull(value), name) })

    protected fun fileById(fileId: Int): VirtualFile? = VirtualFileManager.getInstance().findFileById(fileId)

    /** A from-scratch session sharing the service's names, with every state file linked. */
    internal fun scratch(): LuaLinkSession =
        runReadAction {
            service.freshSession().also { fresh ->
                service.linkedFileIds().forEach { id -> fileById(id)?.let { fresh.ensureLinked(it) } }
            }
        }

    /** Each of [files]' live export rendering, then every state cell, equal to a from-scratch session's. */
    protected fun assertMatchesScratch(vararg files: VirtualFile) {
        val live = files.map { exportOf(it) }
        val fresh = scratch()
        val expected =
            runReadAction {
                files.map { f ->
                    fresh.export(f)?.let { LuaLinkRendering.render(it, fresh.reader) }
                        ?: "null"
                }
            }
        assertEquals(expected, live)
        val freshCells = runReadAction { fresh.cellValuesByKey() }.mapValues { it.value.key() }.toSortedMap()
        assertEquals(freshCells, service.cellValues().mapValues { it.value.key() }.toSortedMap())
    }
}
