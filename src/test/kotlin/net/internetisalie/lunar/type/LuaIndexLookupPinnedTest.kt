package net.internetisalie.lunar.type

import com.intellij.openapi.application.runReadAction
import com.intellij.openapi.command.WriteCommandAction
import com.intellij.psi.PsiDocumentManager
import com.intellij.psi.PsiFile
import com.intellij.testFramework.IndexingTestUtil
import net.internetisalie.lunar.lang.psi.types.LuaLibraryProvenance
import net.internetisalie.lunar.lang.psi.types.LuaLookupIndex
import net.internetisalie.lunar.lang.psi.types.LuaLookupKey
import net.internetisalie.lunar.lang.psi.types.LuaLookupScope
import net.internetisalie.lunar.lang.psi.types.LuaTypes
import net.internetisalie.lunar.lang.psi.types.LuaTypesSnapshot

/**
 * MAINT-69 requirements TC 12: a lookup a reader replays from a pinned library snapshot's frame is
 * re-taken when the reader's tracker starts (design §3.5), so the reader is rebuilt once when that
 * lookup's answer changes and not again at every later stamp move.
 */
class LuaIndexLookupPinnedTest : TypeElevenDefinitionLibraryTestCase() {
    fun testAReplayedPinnedLookupIsRetakenOnce_MAINT69_TC12() {
        val root =
            installDefinitionLibrary("luassert", mapOf("lib.lua" to LIBRARY_CLASS, "alpha.lua" to LIBRARY_READER))
        val alpha = psiFileOf(checkNotNull(root.findChild("alpha.lua")))
        val alphaTypes = snapshotOf(alpha.virtualFile)
        val alphaFrame = frameOf(alphaTypes)
        assertTrue(
            "alpha must record K12: ${alphaFrame.lookups}",
            K12_CLASS in (alphaFrame.lookups + alphaFrame.coveredLookups).map { it.key },
        )
        val alphaDependency = runReadAction { LuaTypesSnapshot.churnDependencyFor(alpha, alphaFrame) }
        assertSame(
            "alpha must be pinned",
            LuaLibraryProvenance.getInstance(project).generationTracker(),
            alphaDependency,
        )
        val reader = myFixture.addFileToProject("reader.lua", "local v = libVal\nprint(v)\n")
        val shared = myFixture.addFileToProject("shared.lua", "local unrelated = 1\n")
        val other = myFixture.addFileToProject("other.lua", "local q = 1\n")
        val s0 = readerSnapshot(reader)
        assertTrue(
            "reader must replay K12: ${frameOf(s0).lookups}",
            K12_CLASS in frameOf(s0).let { it.lookups + it.coveredLookups }.map { it.key },
        )

        append(shared, "---@class K12\nlocal K12x = {}\n")
        val s1 = readerSnapshot(reader)
        append(other, "function Other12() end\n")
        val s2 = readerSnapshot(reader)
        append(other, "function Other12b() end\n")
        val s3 = readerSnapshot(reader)

        assertNotSame("a changed K12 answer must rebuild the reader", s0, s1)
        assertSame("the re-taken lookup must not move again", s1, s2)
        assertSame(s2, s3)
        assertSame("alpha must stay pinned", alphaTypes, snapshotOf(alpha.virtualFile))
    }

    private fun readerSnapshot(file: PsiFile): LuaTypes = runReadAction { LuaTypesSnapshot.forFile(file) }

    private fun append(
        file: PsiFile,
        text: String,
    ) {
        WriteCommandAction.runWriteCommandAction(project) {
            val documentManager = PsiDocumentManager.getInstance(project)
            val document = checkNotNull(documentManager.getDocument(file))
            document.insertString(document.textLength, text)
            documentManager.commitDocument(document)
        }
        IndexingTestUtil.waitUntilIndexesAreReady(project)
    }

    private companion object {
        const val LIBRARY_CLASS = "---@meta\n\n---@class K12\n---@field f number\nlocal K12 = {}\nreturn K12\n"
        const val LIBRARY_READER = "---@type K12\nlocal k = nil\nlibVal = k.f\n"
        val K12_CLASS = LuaLookupKey(LuaLookupIndex.CLASS_NAME, LuaLookupScope.ALL, "K12")
    }
}
