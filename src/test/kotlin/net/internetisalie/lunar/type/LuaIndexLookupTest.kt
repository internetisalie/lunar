package net.internetisalie.lunar.type

import com.intellij.openapi.application.runReadAction
import com.intellij.openapi.command.WriteCommandAction
import com.intellij.openapi.util.ModificationTracker
import com.intellij.openapi.util.SimpleModificationTracker
import com.intellij.psi.PsiDocumentManager
import com.intellij.psi.PsiFile
import com.intellij.psi.PsiManager
import com.intellij.psi.stubs.StubUpdatingIndex
import com.intellij.psi.util.PsiTreeUtil
import com.intellij.testFramework.DumbModeTestUtils
import com.intellij.testFramework.fixtures.BasePlatformTestCase
import com.intellij.util.indexing.FileBasedIndex
import net.internetisalie.lunar.lang.psi.LuaBlock
import net.internetisalie.lunar.lang.psi.LuaFuncDecl
import net.internetisalie.lunar.lang.psi.LuaFuncDef
import net.internetisalie.lunar.lang.psi.LuaLocalFuncDecl
import net.internetisalie.lunar.lang.psi.LuaNameRef
import net.internetisalie.lunar.lang.psi.types.DUMB_OFFSET
import net.internetisalie.lunar.lang.psi.types.LuaLookupIndex
import net.internetisalie.lunar.lang.psi.types.LuaLookupKey
import net.internetisalie.lunar.lang.psi.types.LuaLookupScope
import net.internetisalie.lunar.lang.psi.types.LuaLookupState
import net.internetisalie.lunar.lang.psi.types.LuaTypeSourceRecorder
import net.internetisalie.lunar.lang.psi.types.LuaTypes
import net.internetisalie.lunar.lang.psi.types.LuaTypesSnapshot
import net.internetisalie.lunar.settings.LuaProjectSettings

/**
 * MAINT-69 requirements TC 1 to TC 6 and TC 9 to TC 11: an unpinned snapshot depends on the index
 * lookups it recorded, each fingerprinted by the files that answered, and on those files' URLs, not
 * on the global index stamps. "Kept" is `assertSame` with the earlier snapshot, "rebuilt" is
 * `assertNotSame`.
 */
class LuaIndexLookupTest : BasePlatformTestCase() {
    fun testABodyEditKeepsAReaderThatDidNotRecordTheFile_MAINT69_TC1() {
        val (r, u) = globalReaderFiles()
        val before = snapshotOf(r)
        val keys = frameOf(r).lookups.map { it.key }
        assertTrue(
            "r must record G69: $keys",
            LuaLookupKey(LuaLookupIndex.GLOBAL_ASSIGNMENT, LuaLookupScope.PROJECT, "G69") in keys,
        )
        assertFalse("r must not record u.lua", u.virtualFile.url in frameOf(r).urls)
        val stampBefore = stubStamp()

        insertInFunctionBody(u, "local _ = 0; ")

        assertTrue("the edit must move the Stubs stamp", stubStamp() != stampBefore)
        assertSame(before, snapshotOf(r))
    }

    fun testADeclarationOfAnotherNameKeepsTheReader_MAINT69_TC2() {
        val (r, u) = globalReaderFiles()
        val before = snapshotOf(r)

        append(u, "function Other69() end\n")

        assertSame(before, snapshotOf(r))
    }

    fun testADeclarationOfTheLookedUpNameRebuildsTheReader_MAINT69_TC3() {
        val (r, u) = globalReaderFiles()
        assertEquals("number", typeOf(r, "y"))
        val before = snapshotOf(r)

        append(u, "G69 = 'str'\n")

        assertNotSame(before, snapshotOf(r))
        val settled = typeOf(r, "y")
        forceFullRebuild()
        assertEquals("the settled type must equal a full rebuild's", typeOf(r, "y"), settled)
    }

    fun testAMethodDeclaredInANewAnsweringFileRetypesTheCall_MAINT69_TC4() {
        myFixture.addFileToProject("cls.lua", "---@class C69\nlocal C69 = {}\nreturn C69\n")
        val uc = myFixture.addFileToProject("uc.lua", "---@type C69\nlocal o\nlocal y = o:go()\nprint(y)\n")
        val other = myFixture.addFileToProject("other.lua", "local q = 1\n")
        assertEquals("undefined", typeOf(uc, "y"))
        val keys = frameOf(uc).let { it.lookups + it.coveredLookups }.map { it.key }
        assertTrue(
            "uc must record C69's members: $keys",
            LuaLookupKey(LuaLookupIndex.RECEIVER_MEMBER, LuaLookupScope.ALL, "C69") in keys,
        )

        append(other, "---@return number\nfunction C69:go() return 1 end\n")

        assertEquals("number", typeOf(uc, "y"))
    }

    fun testDumbModeKeepsTheSnapshotAndLeavingItRebuilds_MAINT69_TC5() {
        val e = myFixture.addFileToProject("e.lua", "local x = 1\nprint(x)\n")
        val inDumbMode = DumbReads()
        DumbModeTestUtils.runInDumbModeSynchronously(project) { inDumbMode.read(e) }
        val s1 = checkNotNull(inDumbMode.s1)

        assertSame(s1, inDumbMode.s2)
        assertEquals("the premise: a dumb build records no lookup", 0, inDumbMode.lookupCount)
        assertTrue("the count in dumb mode: ${inDumbMode.count}", inDumbMode.count >= DUMB_OFFSET)
        assertNotSame(s1, snapshotOf(e))
    }

    fun testALookupStateCountsEachMoveOnce_MAINT69_TC6() {
        val state = LuaLookupState(10)

        val values =
            listOf(state.checked(11, true), state.checked(11, true), state.checked(10, true), state.checked(12, false))

        assertEquals(listOf(1L, 1L, 1L, 1L), values)
        assertEquals(1L, state.drift())
    }

    fun testAChangedParameterTypeInAnAnsweringFileRetypesTheCallback_MAINT69_TC9() {
        val od = myFixture.addFileToProject("od.lua", "---@param cb fun(x: string)\nfunction O69.f(cb) end\n")
        val ob = myFixture.addFileToProject("ob.lua", "O69.f(function(x) print(x) end)\n")
        assertEquals("string", typeOf(ob, "x"))
        assertTrue("ob must record od.lua", od.virtualFile.url in frameOf(ob).urls)

        replaceText(od, "x: string", "x: number")

        assertSettledEqualsRebuilt(ob, "x")
    }

    fun testANewMethodInAnAlreadyAnsweringFileRetypesTheCall_MAINT69_TC10() {
        myFixture.addFileToProject("cls.lua", "---@class C69\nlocal C69 = {}\nreturn C69\n")
        val uc = myFixture.addFileToProject("uc.lua", "---@type C69\nlocal o\nlocal y = o:go()\nprint(y)\n")
        val other = myFixture.addFileToProject("other.lua", "C69.x = 1\n")
        assertEquals("undefined", typeOf(uc, "y"))
        assertTrue("uc must record other.lua", other.virtualFile.url in frameOf(uc).let { it.urls + it.coveredUrls })

        append(other, "---@return number\nfunction C69:go() return 1 end\n")

        assertEquals("number", typeOf(uc, "y"))
    }

    fun testLosingOneOfTwoDeclarationsRetypesTheCallback_MAINT69_TC11() {
        val od =
            myFixture.addFileToProject(
                "od.lua",
                "---@param cb fun(x: string)\nfunction O69.f(cb) end\nfunction O69.f(cb) return 1 end\n",
            )
        val ob = myFixture.addFileToProject("ob.lua", "O69.f(function(x) print(x) end)\n")
        typeOf(ob, "x")
        assertTrue("ob must record od.lua", od.virtualFile.url in frameOf(ob).urls)

        replaceText(od, "function O69.f(cb) return 1 end\n", "")

        assertEquals("string", assertSettledEqualsRebuilt(ob, "x"))
    }

    /** What TC 5 reads inside dumb mode: two snapshots, the first one's lookups and its count. */
    private inner class DumbReads {
        var s1: LuaTypes? = null
        var s2: LuaTypes? = null
        var lookupCount = -1
        var count = -1L

        fun read(file: PsiFile) {
            val first = snapshotOf(file)
            s1 = first
            s2 = snapshotOf(file)
            val frame = checkNotNull(LuaTypeSourceRecorder.snapshotFrames[first])
            lookupCount = frame.lookups.size
            count =
                runReadAction {
                    (
                        LuaTypesSnapshot.churnDependencyFor(
                            file,
                            frame,
                        ) as ModificationTracker
                    ).modificationCount
                }
        }
    }

    /** `g.lua` declares `G69`, `r.lua` reads it, `u.lua` is unrelated; returns `r` and `u`. */
    private fun globalReaderFiles(): Pair<PsiFile, PsiFile> {
        myFixture.addFileToProject("g.lua", "G69 = 1\n")
        val r = myFixture.addFileToProject("r.lua", "local y = G69\nprint(y)\n")
        val u = myFixture.addFileToProject("u.lua", "local function f()\n  return 1\nend\nreturn f\n")
        return r to u
    }

    /** The settled type of [name] in [reader], asserted equal to a full rebuild's; returns it. */
    private fun assertSettledEqualsRebuilt(
        reader: PsiFile,
        name: String,
    ): String {
        val settled = typeOf(reader, name)
        forceFullRebuild()
        assertEquals("the settled type must equal a full rebuild's", typeOf(reader, name), settled)
        return settled
    }

    private fun stubStamp(): Long =
        runReadAction { FileBasedIndex.getInstance().getIndexModificationStamp(StubUpdatingIndex.INDEX_ID, project) }

    private fun snapshotOf(file: PsiFile): LuaTypes = runReadAction { LuaTypesSnapshot.forFile(file) }

    private fun frameOf(file: PsiFile): LuaTypeSourceRecorder.SourceFrame =
        checkNotNull(LuaTypeSourceRecorder.snapshotFrames[snapshotOf(file)])

    private fun typeOf(
        file: PsiFile,
        name: String,
    ): String =
        runReadAction {
            val ref = PsiTreeUtil.findChildrenOfType(file, LuaNameRef::class.java).last { it.text == name }
            LuaTypesSnapshot.forFile(file).getValueType(ref).displayName()
        }

    private fun append(
        file: PsiFile,
        text: String,
    ) {
        val documentManager = PsiDocumentManager.getInstance(project)
        val document = checkNotNull(documentManager.getDocument(file))
        WriteCommandAction.runWriteCommandAction(project) { document.insertString(document.textLength, text) }
        documentManager.commitDocument(document)
    }

    private fun replaceText(
        file: PsiFile,
        from: String,
        to: String,
    ) {
        val documentManager = PsiDocumentManager.getInstance(project)
        val document = checkNotNull(documentManager.getDocument(file))
        val offset = document.text.indexOf(from)
        check(offset >= 0) { "fixture text lacks '$from'" }
        WriteCommandAction.runWriteCommandAction(project) { document.replaceString(offset, offset + from.length, to) }
        documentManager.commitDocument(document)
    }

    /** The sweep's `insertBodyStatement`: [text] at the start of the last function body in [file]. */
    private fun insertInFunctionBody(
        file: PsiFile,
        text: String,
    ) {
        val documentManager = PsiDocumentManager.getInstance(project)
        val document = checkNotNull(documentManager.getDocument(file))
        val offset =
            runReadAction {
                PsiTreeUtil
                    .findChildrenOfAnyType(
                        file,
                        LuaFuncDecl::class.java,
                        LuaLocalFuncDecl::class.java,
                        LuaFuncDef::class.java,
                    ).last()
                    .let { checkNotNull(PsiTreeUtil.getChildOfType(it, LuaBlock::class.java)) }
                    .textRange.startOffset
            }
        WriteCommandAction.runWriteCommandAction(project) { document.insertString(offset, text) }
        documentManager.commitDocument(document)
    }

    private fun forceFullRebuild() {
        (LuaProjectSettings.getInstance(project).state.targetModificationTracker as SimpleModificationTracker)
            .incModificationCount()
        WriteCommandAction.runWriteCommandAction(project) { PsiManager.getInstance(project).dropPsiCaches() }
    }
}
