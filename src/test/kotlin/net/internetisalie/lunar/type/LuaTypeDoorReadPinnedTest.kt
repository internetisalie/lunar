package net.internetisalie.lunar.type

import com.intellij.openapi.application.runReadAction
import com.intellij.openapi.command.WriteCommandAction
import com.intellij.psi.PsiDocumentManager
import com.intellij.psi.PsiFile
import com.intellij.psi.util.PsiTreeUtil
import com.intellij.testFramework.IndexingTestUtil
import net.internetisalie.lunar.lang.psi.LuaNameRef
import net.internetisalie.lunar.lang.psi.types.LuaLibraryProvenance
import net.internetisalie.lunar.lang.psi.types.LuaLookupIndex
import net.internetisalie.lunar.lang.psi.types.LuaLookupKey
import net.internetisalie.lunar.lang.psi.types.LuaLookupScope
import net.internetisalie.lunar.lang.psi.types.LuaTypes
import net.internetisalie.lunar.lang.psi.types.LuaTypesSnapshot

/** MAINT-67 TC 23: a file newly answering a covered lookup replayed from a pinned frame is a raw source. */
class LuaTypeDoorReadPinnedTest : TypeElevenDefinitionLibraryTestCase() {
    fun testANewlyAnsweringFileOfAReplayedLookupIsARawSource_TC23() {
        val root =
            installDefinitionLibrary("luassert", mapOf("lib.lua" to LIBRARY_CLASS, "alpha.lua" to LIBRARY_READER))
        val alpha = psiFileOf(checkNotNull(root.findChild("alpha.lua")))
        val alphaTypes = snapshotOf(alpha.virtualFile)
        assertSame(
            "premise: alpha is pinned",
            LuaLibraryProvenance.getInstance(project).generationTracker(),
            runReadAction { LuaTypesSnapshot.churnDependencyFor(alpha, frameOf(alphaTypes)) },
        )
        val shared = myFixture.addFileToProject("shared.lua", SHARED)
        IndexingTestUtil.waitUntilIndexesAreReady(project)
        val reader = myFixture.addFileToProject("reader.lua", READER)
        val s0 = readerSnapshot(reader)
        val frame = frameOf(s0)
        val sharedUrl = shared.virtualFile.url
        val replayed = (frame.lookups + frame.coveredLookups).filter { it.key == K12_CLASS }
        assertTrue("premise: K12 replayed with one answering file: $replayed", replayed.any { it.fileIds.size == 1 })
        assertTrue(
            "premise: Z23's read lists shared.lua",
            frame.doorReads.any {
                it.name == "Z23" &&
                    sharedUrl in it.sources
            },
        )
        assertFalse("premise: shared.lua is not raw", sharedUrl in frame.urls)
        val before = typesOf(reader)
        assertEquals("premise: the reader reads the pinned K12 and Z23", listOf("number", "number"), before)

        replaceText(shared, "---@field f string", "---@field f boolean")

        assertNotSame("shared.lua newly answers K12, so its edit must rebuild the reader", s0, readerSnapshot(reader))
        assertEquals("the rebuilt reader reads the same pinned answer", before, typesOf(reader))
    }

    private fun typesOf(file: PsiFile): List<String> = listOf("v", "w").map { typeOf(file, it) }

    private fun typeOf(
        file: PsiFile,
        name: String,
    ): String =
        runReadAction {
            val ref = PsiTreeUtil.findChildrenOfType(file, LuaNameRef::class.java).last { it.text == name }
            LuaTypesSnapshot.forFile(file).getValueType(ref).displayName()
        }

    private fun readerSnapshot(file: PsiFile): LuaTypes = runReadAction { LuaTypesSnapshot.forFile(file) }

    private fun replaceText(
        file: PsiFile,
        from: String,
        to: String,
    ) {
        WriteCommandAction.runWriteCommandAction(project) {
            val documentManager = PsiDocumentManager.getInstance(project)
            val document = checkNotNull(documentManager.getDocument(file))
            val offset = document.text.indexOf(from)
            check(offset >= 0) { "fixture text lacks '$from'" }
            document.replaceString(offset, offset + from.length, to)
            documentManager.commitDocument(document)
        }
        IndexingTestUtil.waitUntilIndexesAreReady(project)
    }

    private companion object {
        const val LIBRARY_CLASS = "---@meta\n\n---@class K12\n---@field f number\nlocal K12 = {}\nreturn K12\n"
        const val LIBRARY_READER = "---@type K12\nlocal k = nil\nlibVal = k.f\n"
        const val SHARED =
            "---@class K12\n---@field f string\nlocal K12x = {}\n" +
                "---@class Z23\n---@field z number\nlocal Z23 = {}\n"
        const val READER = "local v = libVal\n---@type Z23\nlocal z\nlocal w = z.z\nprint(v, w)\n"
        val K12_CLASS = LuaLookupKey(LuaLookupIndex.CLASS_NAME, LuaLookupScope.ALL, "K12")
    }
}
