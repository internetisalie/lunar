package net.internetisalie.lunar.type.link

import com.intellij.openapi.application.runReadAction
import com.intellij.openapi.command.WriteCommandAction
import com.intellij.psi.PsiDocumentManager
import com.intellij.psi.PsiElement
import com.intellij.psi.util.PsiTreeUtil
import com.intellij.testFramework.fixtures.BasePlatformTestCase
import net.internetisalie.lunar.lang.psi.LuaFile
import net.internetisalie.lunar.lang.psi.LuaLocalVarDecl
import net.internetisalie.lunar.lang.psi.types.link.LuaDeclPaths
import net.internetisalie.lunar.lang.psi.types.link.LuaSummaries
import java.util.concurrent.atomic.AtomicReference

/** TYPE-25-01 phase 2 and TYPE-25-05 phase 1: declaration paths (design §3.1, I13). */
class LuaDeclPathsTest : BasePlatformTestCase() {
    private val source =
        """
        local a = 1
        do local a = 2 end
        local function f() end
        function f() end
        function M.g() local b = 3 end
        M.x = 1
        t[k] = 2
        """.trimIndent() + "\n"

    private fun file(): LuaFile = myFixture.configureByText("paths.lua", source) as LuaFile

    fun testPathsInSourceOrder() {
        val paths = LuaDeclPaths.declarationsOf(file()).map { it.first }

        assertEquals(listOf("local:a#0", "local:a#1", "local:f#0", "func:f#0", "func:M.g#0", "field:M.x#0"), paths)
    }

    fun testFindInvertsPathOf() {
        val file = file()
        val entries = LuaDeclPaths.declarationsOf(file)

        assertEquals(6, entries.size)
        entries.forEach { (_, element) ->
            val path = LuaDeclPaths.pathOf(element)
            assertNotNull(path)
            assertSame(element, LuaDeclPaths.find(file, requireNotNull(path)))
        }
        val bDeclaration =
            PsiTreeUtil
                .findChildrenOfType(
                    file,
                    LuaLocalVarDecl::class.java,
                ).first { it.text.contains("b = 3") }
        assertNull(LuaDeclPaths.pathOf(bDeclaration))
        assertNull(LuaDeclPaths.find(file, "local:b#0"))
    }

    fun testNameIdentifierHasItsDeclarationsPath() {
        val file = file()
        val localF = LuaDeclPaths.find(file, "local:f#0") as PsiElement
        val name =
            PsiTreeUtil
                .findChildrenOfType(
                    localF,
                    net.internetisalie.lunar.lang.psi.LuaNameRef::class.java,
                ).first()

        assertEquals("local:f#0", LuaDeclPaths.pathOf(name))
    }

    fun testTableCachedUntilEdit() {
        val file = file()
        val first = LuaDeclPaths.tableOf(file)
        assertSame(first, LuaDeclPaths.tableOf(file))

        val document = requireNotNull(PsiDocumentManager.getInstance(project).getDocument(file))
        WriteCommandAction.runWriteCommandAction(project) {
            document.insertString(document.textLength, "local z = 1\n")
            PsiDocumentManager.getInstance(project).commitDocument(document)
        }

        val z = LuaDeclPaths.find(file, "local:z#0")
        assertNotNull(z)
        assertEquals("z", requireNotNull(z).text)
        assertTrue(z.textOffset >= source.length)
        assertNotSame(first, LuaDeclPaths.tableOf(file))
    }

    fun testDeepFileHasNoPaths() {
        val depth = 400
        val deep = "do ".repeat(depth) + "local x = 1 " + "end ".repeat(depth) + "\n"
        val file = myFixture.configureByText("deep.lua", deep) as LuaFile
        val result = AtomicReference<List<Pair<String, PsiElement>>>()
        val uncaught = AtomicReference<Throwable>()
        val walk = Runnable { result.set(runReadAction { LuaDeclPaths.declarationsOf(file) }) }
        val thread = Thread(null, walk, "deep-paths", 128L * 1024)
        thread.setUncaughtExceptionHandler { _, error -> uncaught.set(error) }
        thread.start()
        thread.join()

        assertNull(uncaught.get())
        assertEquals(emptyList<Pair<String, PsiElement>>(), result.get())
        assertEquals(listOf("local:x#0"), LuaDeclPaths.declarationsOf(file).map { it.first })
    }

    fun testIsCurrent() {
        val other = myFixture.addFileToProject("other.lua", "local q = 1\n")
        val paths = file()

        runReadAction {
            assertTrue(LuaDeclPaths.isCurrent(paths, LuaSummaries.of(paths.virtualFile, project)))
            val otherSummary = requireNotNull(LuaSummaries.of(other.virtualFile, project))
            assertFalse(LuaDeclPaths.isCurrent(paths, otherSummary))
            assertFalse(LuaDeclPaths.isCurrent(paths, null))
        }
    }
}
