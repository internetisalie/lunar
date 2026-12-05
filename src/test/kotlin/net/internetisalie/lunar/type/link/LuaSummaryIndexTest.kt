package net.internetisalie.lunar.type.link

import com.intellij.openapi.command.WriteCommandAction
import com.intellij.psi.PsiDocumentManager
import com.intellij.psi.PsiFile
import com.intellij.testFramework.fixtures.BasePlatformTestCase
import net.internetisalie.lunar.lang.psi.types.link.LuaFileSummary
import net.internetisalie.lunar.lang.psi.types.link.LuaFileSummaryExternalizer
import net.internetisalie.lunar.lang.psi.types.link.LuaSummaries

/** TYPE-25-01 phase 4: the summary index, requirements cases 1 and 2, owner keys and the value contract. */
class LuaSummaryIndexTest : BasePlatformTestCase() {
    private val dSource = "local function helper() return 1 end; return { name = \"s\" }\n"

    private fun summaryOf(file: PsiFile): LuaFileSummary = requireNotNull(LuaSummaries.of(file.virtualFile, project))

    private fun insertAt(
        file: PsiFile,
        offset: Int,
        text: String,
    ) {
        val document = requireNotNull(PsiDocumentManager.getInstance(project).getDocument(file))
        WriteCommandAction.runWriteCommandAction(project) { document.insertString(offset, text) }
        PsiDocumentManager.getInstance(project).commitAllDocuments()
    }

    fun testCase1RequireIsAHole() {
        val file = myFixture.addFileToProject("m.lua", "local u = require(\"u\"); return { f = u.g }\n")

        val summary = summaryOf(file)

        assertEquals("TableRef(0)", LuaSymRender.render(summary.export))
        assertEquals("{f: Field(VarRef(0), \"g\")}", LuaSymRender.map(summary.tables[0].fields))
        assertEquals("[Require(\"u\")]", LuaSymRender.list(summary.vars[0]))
    }

    fun testCase2EditInsideABodyKeepsTheDigest() {
        val file = myFixture.addFileToProject("d.lua", dSource)
        val before = summaryOf(file)

        insertAt(file, dSource.indexOf("return 1"), "local _ = 0; ")
        val after = summaryOf(file)

        assertTrue(
            LuaFileSummaryExternalizer.digestOf(before).contentEquals(LuaFileSummaryExternalizer.digestOf(after)),
        )
        assertFalse(before.locations == after.locations)
    }

    fun testOwnerKeys() {
        val text =
            """
            G = 1
            require("m").k = 1
            H.x = 1
            ---@param p C
            local function f(p) p.k = 1 end

            ---@class C
            """.trimIndent() + "\n"
        val file = myFixture.addFileToProject("owner.lua", text)

        assertEquals(setOf("#", "g:G", "c:C", "p:m", "pg:H", "pc:C"), LuaSummaries.keysOf(file.virtualFile, project))
        assertEquals(listOf(file.virtualFile), LuaSummaries.owners("g:G", project))
        assertEquals(emptyList<Any>(), LuaSummaries.owners("g:absent", project))
    }

    fun testValueContract() {
        val file = myFixture.addFileToProject("d.lua", dSource)
        val before = summaryOf(file)

        insertAt(file, 0, "\n")
        val after = summaryOf(file)

        assertTrue(
            LuaFileSummaryExternalizer.digestOf(before).contentEquals(LuaFileSummaryExternalizer.digestOf(after)),
        )
        assertEquals(before.locations.tables.map { it + 1 }, after.locations.tables.toList())
        assertEquals(before.locations.functions.map { it + 1 }, after.locations.functions.toList())
    }
}
