package net.internetisalie.lunar.analysis.luacheck

import com.intellij.execution.process.ProcessOutput
import net.internetisalie.lunar.toolchain.exec.LuaExecOutcome
import net.internetisalie.lunar.toolchain.exec.LuaExecResult
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * MAINT-26-06 (§3.5) — luacheck exec-result classification. Launch failure and a fatal exit
 * (≥ 3) must map to a surfaced [LuaCheckOutcome.Failure]; exit 0/1 to [LuaCheckOutcome.Problems]
 * with the summary line ignored. TC10–TC12.
 */
class LuaCheckInvokerClassifyTest {
    private fun result(
        outcome: LuaExecOutcome,
        exitCode: Int,
        stdout: String = "",
        stderr: String = "",
    ): LuaExecResult {
        val output = ProcessOutput(stdout, stderr, exitCode, false, false)
        return LuaExecResult(output, outcome)
    }

    @Test
    fun `test TC10 START_FAILED maps to LAUNCH_FAILED`() {
        val outcome = LuaCheckInvoker.classify(result(LuaExecOutcome.START_FAILED, -1), "f.lua")
        val failure = outcome as LuaCheckOutcome.Failure
        assertEquals(FailureKind.LAUNCH_FAILED, failure.kind)
    }

    @Test
    fun `test TC11 completed exit 2 is a lint result and its problems are parsed`() {
        val stdout =
            buildString {
                appendLine("f.lua:1:10-10: (E011) expected expression near <eof>")
                appendLine("Total: 0 warnings / 1 error in 1 file")
            }
        val outcome = LuaCheckInvoker.classify(result(LuaExecOutcome.COMPLETED, 2, stdout = stdout), "f.lua")
        val problems = outcome as LuaCheckOutcome.Problems
        assertEquals(1, problems.problems.size)
        assertEquals(
            true,
            problems.problems
                .single()
                .message
                ?.contains("E011"),
        )
    }

    @Test
    fun `test TC11b completed exit 3 is fatal and takes its detail from stdout when stderr is empty`() {
        val outcome =
            LuaCheckInvoker.classify(result(LuaExecOutcome.COMPLETED, 3, stdout = "f.lua: I/O error\n"), "f.lua")
        val failure = outcome as LuaCheckOutcome.Failure
        assertEquals(FailureKind.CRASHED, failure.kind)
        assertEquals("f.lua: I/O error", failure.detail)
    }

    /**
     * Proves only that the parser handles luacheck's PLAIN formatter text and ignores the summary
     * line. It does NOT prove Lunar's real invocation works: production never requests the plain
     * formatter's output as a contract (BUG-453 — the documented editor interface is not used), so a
     * green here says nothing about what luacheck is actually asked for.
     */
    @Test
    fun `test TC12 completed exit 1 parses problems and ignores the summary line`() {
        val stdout =
            buildString {
                appendLine("f.lua:1:7-7: (W211) unused variable 'x'")
                appendLine("f.lua:2:1-3: (W113) accessing undefined variable 'foo'")
                appendLine("Total: 2 warnings / 0 errors in 1 file")
            }
        val outcome = LuaCheckInvoker.classify(result(LuaExecOutcome.COMPLETED, 1, stdout = stdout), "f.lua")
        val problems = outcome as LuaCheckOutcome.Problems
        assertEquals(2, problems.problems.size)
        assertTrue(problems.problems.all { it.file == "f.lua" })
    }
}
