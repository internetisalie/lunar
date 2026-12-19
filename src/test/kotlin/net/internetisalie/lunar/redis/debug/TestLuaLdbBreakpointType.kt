package net.internetisalie.lunar.redis.debug

import com.intellij.openapi.application.WriteAction
import com.intellij.testFramework.EdtTestUtil
import com.intellij.testFramework.runInEdtAndGet
import com.intellij.xdebugger.XDebuggerManager
import com.intellij.xdebugger.breakpoints.XBreakpointProperties
import com.intellij.xdebugger.breakpoints.XLineBreakpoint
import com.intellij.xdebugger.breakpoints.XLineBreakpointType
import net.internetisalie.lunar.BaseDocumentTest
import net.internetisalie.lunar.lang.LuaFileType
import net.internetisalie.lunar.platform.LuaPlatform
import net.internetisalie.lunar.platform.target.PlatformVersionRegistry
import net.internetisalie.lunar.platform.target.Target
import net.internetisalie.lunar.settings.LuaProjectSettings
import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/**
 * TC-LDB-BP-1: [LuaLdbBreakpointType.canPutAt] accepts an executable statement line and rejects a
 * blank/comment line (design §2.5, §3.9) — in a project whose target is Redis or Valkey only
 * (BUG-485). [BaseDocumentTest] resets the project target after every test.
 */
class TestLuaLdbBreakpointType : BaseDocumentTest() {
    private val breakpointType = LuaLdbBreakpointType()

    /** True where [line] (0-based) of [text] holds a statement, false for blank/comment lines. */
    private fun canPutAt(
        text: String,
        line: Int,
    ): Boolean {
        val psiFile = myFixture.configureByText(LuaFileType, text)
        val project = myFixture.project
        val virtualFile = psiFile.virtualFile
        return runInEdtAndGet { breakpointType.canPutAt(virtualFile, line, project) }
    }

    private fun setTarget(
        platform: LuaPlatform,
        label: String,
    ) {
        val version = requireNotNull(PlatformVersionRegistry.findVersion(platform, label)) { "No $platform '$label'" }
        LuaProjectSettings.getInstance(myFixture.project).state.setTarget(Target(platform, version))
    }

    /** A statement line is breakable in a Redis project. */
    @Test
    fun testStatementLineIsBreakable() {
        setTarget(LuaPlatform.REDIS, "7+")
        assertTrue(canPutAt("-- header\nlocal x = 1\n", 1))
    }

    /** A statement line is breakable in a Valkey project, which runs scripts under the same LDB. */
    @Test
    fun testStatementLineIsBreakableUnderValkey() {
        setTarget(LuaPlatform.VALKEY, "8")
        assertTrue(canPutAt("-- header\nlocal x = 1\n", 1))
    }

    /**
     * BUG-485: in an ordinary Lua project the Redis type claims no line, so Ctrl+F8 never creates a
     * Redis breakpoint a MobDebug session would not send. Mutation: dropping the target gate turns this red.
     */
    @Test
    fun testStatementLineIsRefusedOutsideRedisProject() {
        setTarget(LuaPlatform.STANDARD, "5.4")
        assertFalse(canPutAt("-- header\nlocal x = 1\n", 1))
    }

    /** A comment-only line is not breakable. */
    @Test
    fun testCommentLineIsNotBreakable() {
        setTarget(LuaPlatform.REDIS, "7+")
        assertFalse(canPutAt("-- just a comment\nlocal x = 1\n", 0))
    }

    /** A blank line is not breakable. */
    @Test
    fun testBlankLineIsNotBreakable() {
        setTarget(LuaPlatform.REDIS, "7+")
        assertFalse(canPutAt("local x = 1\n\nlocal y = 2\n", 1))
    }

    /** BUG-161: the display text renders a 1-based line (0-based line 13 → "Line 14"). Mutation: `line` turns this red. */
    @Test
    fun testGetDisplayTextIsOneBased() {
        val psiFile = myFixture.configureByText(LuaFileType, "print('x')\n".repeat(20))

        @Suppress("UNCHECKED_CAST")
        val registeredType =
            XLineBreakpointType.EXTENSION_POINT_NAME.extensionList
                .first { it is LuaLdbBreakpointType } as XLineBreakpointType<XBreakpointProperties<*>?>
        val manager = XDebuggerManager.getInstance(myFixture.project).breakpointManager

        EdtTestUtil.runInEdtAndWait<RuntimeException> {
            val breakpoint: XLineBreakpoint<XBreakpointProperties<*>?> =
                WriteAction.compute<XLineBreakpoint<XBreakpointProperties<*>?>, RuntimeException> {
                    manager.addLineBreakpoint(registeredType, psiFile.virtualFile.url, 13, null)
                }
            val text = registeredType.getDisplayText(breakpoint)
            WriteAction.run<RuntimeException> { manager.removeBreakpoint(breakpoint) }
            assertTrue(text.startsWith("Line 14 in file"), "expected a 1-based line, was: $text")
        }
    }
}
