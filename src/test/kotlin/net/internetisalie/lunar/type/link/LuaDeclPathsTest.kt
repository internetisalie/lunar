package net.internetisalie.lunar.type.link

import com.intellij.psi.PsiElement
import com.intellij.psi.util.PsiTreeUtil
import com.intellij.testFramework.fixtures.BasePlatformTestCase
import net.internetisalie.lunar.lang.psi.LuaFile
import net.internetisalie.lunar.lang.psi.LuaLocalVarDecl
import net.internetisalie.lunar.lang.psi.types.link.LuaDeclPaths

/** TYPE-25-01 phase 2: declaration paths (design §3.1, I13). */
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
}
