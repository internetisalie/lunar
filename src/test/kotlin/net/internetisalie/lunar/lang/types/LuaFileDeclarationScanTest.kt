package net.internetisalie.lunar.lang.types

import com.intellij.openapi.application.runReadAction
import com.intellij.openapi.command.WriteCommandAction
import com.intellij.psi.PsiDocumentManager
import com.intellij.psi.PsiFile
import com.intellij.psi.util.PsiModificationTracker
import com.intellij.testFramework.fixtures.BasePlatformTestCase
import com.intellij.util.IdempotenceChecker
import net.internetisalie.lunar.lang.psi.types.LuaClassType
import net.internetisalie.lunar.lang.psi.types.LuaFileDeclarationScan
import net.internetisalie.lunar.lang.psi.types.LuaTypeManagerImpl
import org.junit.Test
import org.junit.runner.RunWith
import org.junit.runners.JUnit4

/** MAINT-68: the per-file declaration memo. */
@RunWith(JUnit4::class)
class LuaFileDeclarationScanTest : BasePlatformTestCase() {
    private fun insertAt(
        file: PsiFile,
        offset: Int,
        text: String,
    ) {
        val document = PsiDocumentManager.getInstance(project).getDocument(file)!!
        WriteCommandAction.runWriteCommandAction(project) {
            document.insertString(offset, text)
            PsiDocumentManager.getInstance(project).commitDocument(document)
        }
    }

    @Test
    fun testMemoSurvivesOtherFileEditAndDropsOnOwnEdit() {
        val lib = myFixture.addFileToProject("lib.lua", "---@class Foo\nFoo = {}\nFoo.a = 1\n")
        val other = myFixture.configureByText("other.lua", "local x = 1\n")

        val tags = runReadAction { LuaFileDeclarationScan.classTags(lib) }
        val writes = runReadAction { LuaFileDeclarationScan.fieldWrites(lib) }
        val countBefore = PsiModificationTracker.getInstance(project).modificationCount

        insertAt(other, 0, "local y = 2\n")

        assertTrue(PsiModificationTracker.getInstance(project).modificationCount > countBefore)
        assertSame(tags, runReadAction { LuaFileDeclarationScan.classTags(lib) })
        assertSame(writes, runReadAction { LuaFileDeclarationScan.fieldWrites(lib) })

        insertAt(lib, lib.textLength, "Foo.b = 2\n")

        assertNotSame(tags, runReadAction { LuaFileDeclarationScan.classTags(lib) })
        val fields = runReadAction { LuaFileDeclarationScan.fieldWrites(lib)["Foo"].orEmpty().map { it.field } }
        assertEquals(listOf("a", "b"), fields)
    }

    @Test
    fun testFirstWriteWinsAcrossReceiverAndSelfWrites() {
        val file =
            myFixture.configureByText(
                "p.lua",
                """
                ---@class P
                local P = {}
                function P:m() self.v = "s" end
                P.v = 1
                """.trimIndent(),
            )

        val typeName =
            runReadAction {
                LuaTypeManagerImpl(project)
                    .resolveType("P", file)
                    ?.resolveMember("v")
                    ?.type
                    ?.name
            }

        assertEquals("string", typeName)
    }

    @Test
    fun testClassTagsGroupByHeadNameInDocumentOrder() {
        val file =
            myFixture.configureByText(
                "t.lua",
                "---@class A\nA = {}\n---@class Box<T>\nBox = {}\n---@class A\nA2 = A\n",
            )

        val tags = runReadAction { LuaFileDeclarationScan.classTags(file) }

        assertEquals(setOf("A", "Box"), tags.keys)
        val a = tags.getValue("A")
        assertEquals(2, a.size)
        assertTrue(a[0].textOffset < a[1].textOffset)
        assertEquals(1, tags.getValue("Box").size)
    }

    @Test
    fun testCallersReadTheMemoInsteadOfWalking() {
        IdempotenceChecker.disableRandomChecksUntil(testRootDisposable)
        val defs =
            myFixture.addFileToProject(
                "defs.lua",
                "---@class U\nU = {}\nU.u = 1\n\n---@class H\nlocal H = {}\nH.h = 2\n",
            )
        val usage = myFixture.configureByText("consumer.lua", "local x = 1\n")
        LuaFileDeclarationScan.classTagComputes.set(0)
        LuaFileDeclarationScan.fieldWriteComputes.set(0)

        repeat(2) {
            val manager = LuaTypeManagerImpl(project)
            runReadAction {
                val unhosted = manager.resolveType("U", usage)
                assertTrue(unhosted is LuaClassType)
                assertTrue(unhosted!!.getMembers().containsKey("u"))
                val hosted = manager.resolveType("H", usage)
                assertTrue(hosted is LuaClassType)
                assertTrue(hosted!!.getMembers().containsKey("h"))
            }
        }

        assertTrue(defs.isValid)
        assertEquals(1, LuaFileDeclarationScan.classTagComputes.get())
        assertEquals(1, LuaFileDeclarationScan.fieldWriteComputes.get())
    }
}
