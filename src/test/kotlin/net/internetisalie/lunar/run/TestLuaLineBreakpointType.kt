package net.internetisalie.lunar.run

import com.intellij.openapi.application.WriteAction
import com.intellij.openapi.application.runReadAction
import com.intellij.psi.PsiFile
import com.intellij.testFramework.EdtTestUtil
import com.intellij.xdebugger.XDebuggerManager
import com.intellij.xdebugger.XDebuggerUtil
import com.intellij.xdebugger.breakpoints.XBreakpointManager
import com.intellij.xdebugger.breakpoints.XBreakpointProperties
import com.intellij.xdebugger.breakpoints.XLineBreakpoint
import com.intellij.xdebugger.breakpoints.XLineBreakpointType
import net.internetisalie.lunar.BaseDocumentTest
import net.internetisalie.lunar.lang.LuaFileType
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class TestLuaLineBreakpointType : BaseDocumentTest() {
    /**
     * `canPutAt` accepts a line that holds a statement. Mutation: `return false` turns this red.
     */
    @Test
    fun testCanPutAtStatementLines() {
        val file = configureCanPutAtFixture()
        assertTrue(canPutAt(file, 2), "second statement")
        assertTrue(canPutAt(file, 4), "statement after a comment and a blank line")
    }

    /**
     * BUG-485: the first statement of the file's block is breakable. Mutation: walking up to the
     * outermost ancestor starting on the line (which is the BLOCK) turns this red.
     */
    @Test
    fun testCanPutAtFirstStatementOfBlock() {
        assertTrue(canPutAt(configureCanPutAtFixture(), 1))
    }

    /** BUG-485: the first statement of a function body is breakable. */
    @Test
    fun testCanPutAtFirstStatementOfFunctionBody() {
        val file = configureLua("local function f()\n  local a = 1\n  return a\nend\n")
        assertTrue(canPutAt(file, 1))
    }

    /** BUG-485: the first statement of a `for`, `while` and `repeat` body is breakable. */
    @Test
    fun testCanPutAtFirstStatementOfLoopBodies() {
        val file =
            configureLua(
                "for i = 1, 3 do\n  print(i)\nend\nwhile x do\n  print(x)\nend\nrepeat\n  print(1)\nuntil x\n",
            )
        assertTrue(canPutAt(file, 1), "for body")
        assertTrue(canPutAt(file, 4), "while body")
        assertTrue(canPutAt(file, 7), "repeat body")
    }

    /** BUG-485: the first statement of an `if`, `elseif` and `else` branch is breakable. */
    @Test
    fun testCanPutAtFirstStatementOfIfBranches() {
        val file = configureLua("if x then\n  print(1)\nelseif y then\n  print(2)\nelse\n  print(3)\nend\n")
        assertTrue(canPutAt(file, 1), "if branch")
        assertTrue(canPutAt(file, 3), "elseif branch")
        assertTrue(canPutAt(file, 5), "else branch")
    }

    /**
     * A block's closing line is not a statement and stays refused: the nearest statement of `end`
     * starts on an earlier line. Mutation: dropping the start-line check turns this red.
     */
    @Test
    fun testCanPutAtRefusesBlockEndLine() {
        val file = configureLua("local function f()\n  local a = 1\nend\n")
        assertFalse(canPutAt(file, 2))
    }

    /**
     * BUG-485: in an ordinary (non-Redis) project the only line breakpoint type that accepts a block's
     * first statement is the Lua one. The platform offers every type whose `canPutAt` accepts the line
     * and creates the breakpoint silently when exactly one does, so this list is what Ctrl+F8 picks
     * from. Mutations: the BLOCK walk leaves only the Redis type; dropping the Redis target gate in
     * `LuaLdbBreakpointType` adds it back next to the Lua one.
     */
    @Test
    fun testPlainLuaFileFirstStatementGetsOnlyLuaType() {
        val file = configureLua("local function f()\n  local a = 1\nend\n")
        val accepting =
            runReadAction {
                XDebuggerUtil.getInstance().lineBreakpointTypes.filter {
                    it.canPutAt(file.virtualFile, 1, myFixture.project)
                }
            }
        assertEquals(listOf("lua-line"), accepting.map { it.id })
    }

    /**
     * Comment-only and blank lines are refused. Mutation: `return true` (or dropping the
     * `PsiWhiteSpace`/`PsiComment` skip) turns this red.
     */
    @Test
    fun testCanPutAtRefusesCommentAndBlankLines() {
        val file = configureCanPutAtFixture()
        assertFalse(canPutAt(file, 0), "header comment")
        assertFalse(canPutAt(file, 3), "blank line")
    }

    /**
     * A non-Lua file is refused. The `as? LuaFile` guard alone is redundant (a text file has no
     * `LuaStatement`); this goes red only if the statement check is also weakened (BUG-461 mutation proofs).
     */
    @Test
    fun testCanPutAtRefusesNonLuaFile() {
        val plain = myFixture.configureByText("notes.txt", "local x = 1\n")
        assertFalse(canPutAt(plain, 0))
    }

    private fun configureCanPutAtFixture(): PsiFile = configureLua("-- header\nlocal x = 1\nlocal y = 2\n\nprint(x)\n")

    private fun configureLua(text: String): PsiFile = myFixture.configureByText(LuaFileType, text)

    private fun canPutAt(
        file: PsiFile,
        line: Int,
    ): Boolean = runReadAction { LuaLineBreakpointType().canPutAt(file.virtualFile, line, myFixture.project) }

    /** TC-05d (#59): the display text renders a 1-based line (0-based line 41 → "Line 42"). */
    @Test
    fun testGetDisplayTextIsOneBased() {
        val psiFile = myFixture.configureByText(LuaFileType, "print('x')\n".repeat(50))
        val fileUrl = psiFile.virtualFile.url

        @Suppress("UNCHECKED_CAST")
        val breakpointType =
            XLineBreakpointType.EXTENSION_POINT_NAME.extensionList
                .first { it is LuaLineBreakpointType } as XLineBreakpointType<XBreakpointProperties<*>?>

        val manager: XBreakpointManager =
            XDebuggerManager.getInstance(myFixture.project).breakpointManager

        EdtTestUtil.runInEdtAndWait<RuntimeException> {
            val breakpoint: XLineBreakpoint<XBreakpointProperties<*>?> =
                WriteAction.compute<XLineBreakpoint<XBreakpointProperties<*>?>, RuntimeException> {
                    manager.addLineBreakpoint(
                        breakpointType,
                        fileUrl,
                        41,
                        breakpointType.createBreakpointProperties(psiFile.virtualFile, 41),
                    )
                }

            val text = breakpointType.getDisplayText(breakpoint)
            assertTrue(text.startsWith("Line 42 in file"), "expected a 1-based line, was: $text")

            WriteAction.run<RuntimeException> { manager.removeBreakpoint(breakpoint) }
        }
    }
}
