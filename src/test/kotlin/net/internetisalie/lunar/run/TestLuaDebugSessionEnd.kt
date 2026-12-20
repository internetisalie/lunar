package net.internetisalie.lunar.run

import com.intellij.execution.DefaultExecutionResult
import com.intellij.execution.configurations.GeneralCommandLine
import com.intellij.execution.filters.TextConsoleBuilderFactory
import com.intellij.execution.process.OSProcessHandler
import com.intellij.execution.process.ProcessEvent
import com.intellij.execution.process.ProcessHandler
import com.intellij.execution.process.ProcessListener
import com.intellij.execution.process.ProcessOutputTypes
import com.intellij.openapi.ui.MessageType
import com.intellij.openapi.util.Disposer
import com.intellij.openapi.util.Key
import com.intellij.xdebugger.DefaultDebugProcessHandler
import com.intellij.xdebugger.XDebugSession
import net.internetisalie.lunar.BaseDocumentTest
import java.io.BufferedReader
import java.io.InputStreamReader
import java.io.OutputStream
import java.lang.reflect.Proxy
import java.net.ConnectException
import java.net.InetAddress
import java.net.ServerSocket
import java.net.Socket
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.atomic.AtomicInteger
import kotlin.io.path.createTempDirectory
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/**
 * The end of a debug session that has no debuggee to talk to.
 *
 * BUG-157: a debuggee that closes its connection ends debugging, rather than leaving a session that shows "Connected"
 * over a closed socket. BUG-169: a launched program still running then stays attached, so its output keeps flowing and
 * the session ends when it exits. BUG-158: a debuggee that never connects is reported to the user as a debugger error,
 * not logged as an IDE internal error.
 */
class TestLuaDebugSessionEnd : BaseDocumentTest() {
    private val reportedErrors = CopyOnWriteArrayList<String>()

    /**
     * BUG-157: the real ending of the loom-desktop session (`session.txt` lines 126-128): `RUN` / `200 OK`, then the
     * debuggee's FIN while it runs.
     */
    @Test
    fun testDebuggeeDisconnectEndsSession() {
        val port = freePort()
        val handler = DefaultDebugProcessHandler()
        startDebugProcess(port, handler)
        try {
            runThenDisconnect(port)
            assertTrue(handler.waitFor(SESSION_END_WAIT_MS), "session still up after the debuggee disconnected")
        } finally {
            handler.destroyProcess()
        }
    }

    /**
     * BUG-169: a real program that closes the connection and keeps running (`mobdebug.done()`) is neither detached nor
     * destroyed. Its output after the disconnect still reaches the handler, and the session ends with its exit code.
     */
    @Test
    fun testDisconnectKeepsAProgramStillRunningAttached() {
        val port = freePort()
        val stopDir = createTempDirectory("bug-169")
        val stopFile = stopDir.resolve("stop").toFile()
        val program = OSProcessHandler(GeneralCommandLine("sh", "-c", TICKING_PROGRAM, "sh", stopFile.path))
        val ticks = countTicks(program)
        startDebugProcess(port, program)
        try {
            runThenDisconnect(port)
            assertFalse(program.waitFor(LuaDebugProcess.EXIT_GRACE_MS + SETTLE_MS), "session ended under its program")
            assertTrue(ticksArrive(ticks), "the program's output stopped reaching the handler after the disconnect")
            stopFile.createNewFile()
            assertTrue(program.waitFor(SESSION_END_WAIT_MS), "session still up after the program exited")
            assertEquals(TICKING_PROGRAM_EXIT_CODE, program.exitCode, "the program's own exit code")
        } finally {
            program.destroyProcess()
            stopDir.toFile().deleteRecursively()
        }
    }

    /** BUG-157: a launched program that exits as its connection closes ends the session with its own exit code. */
    @Test
    fun testDisconnectLeavesAnExitingProgramAlone() {
        val port = freePort()
        val program = LaunchedProgram()
        startDebugProcess(port, program)
        try {
            runThenDisconnect(port)
            Thread.sleep(EXIT_AFTER_DISCONNECT_MS)
            program.exit(0)
            assertTrue(program.waitFor(SESSION_END_WAIT_MS), "session still up after the program exited")
            assertEquals(emptyList<String>(), program.calls, "an exiting program is neither destroyed nor detached")
            assertEquals(0, program.exitCode)
        } finally {
            program.destroyProcess()
        }
    }

    /** BUG-158: no debuggee dials in within [LuaDebuggerController.CONNECT_TIMEOUT_MS]. */
    @Test
    fun testAcceptTimeoutIsReportedAsDebuggerError() {
        val port = freePort()
        val handler = DefaultDebugProcessHandler()
        startDebugProcess(port, handler)
        try {
            val waitMs = LuaDebuggerController.CONNECT_TIMEOUT_MS + SESSION_END_WAIT_MS
            assertTrue(handler.waitFor(waitMs), "session still up after the accept timed out")
            assertEquals(1, reportedErrors.size, "debugger errors reported: $reportedErrors")
            assertTrue(reportedErrors.single().contains("$port"), "error does not name the port: $reportedErrors")
        } finally {
            handler.destroyProcess()
        }
    }

    private fun startDebugProcess(
        port: Int,
        handler: ProcessHandler,
    ) {
        val console = TextConsoleBuilderFactory.getInstance().createBuilder(myFixture.project).console
        Disposer.register(myFixture.testRootDisposable, console)
        handler.startNotify()
        val process = LuaDebugProcess(recordingSession(port), DefaultExecutionResult(console, handler))
        process.createConsole()
        process.sessionInitialized()
    }

    /** Counts the `tick` lines the program writes to stdout. */
    private fun countTicks(handler: ProcessHandler): AtomicInteger {
        val ticks = AtomicInteger()
        handler.addProcessListener(
            object : ProcessListener {
                override fun onTextAvailable(
                    event: ProcessEvent,
                    outputType: Key<*>,
                ) {
                    if (outputType == ProcessOutputTypes.STDOUT && event.text.contains("tick")) ticks.incrementAndGet()
                }
            },
        )
        return ticks
    }

    /** Whether at least two more ticks arrive, so one was written wholly after this call. */
    private fun ticksArrive(ticks: AtomicInteger): Boolean {
        val seen = ticks.get()
        val deadline = System.currentTimeMillis() + SESSION_END_WAIT_MS
        while (ticks.get() <= seen + 1) {
            if (System.currentTimeMillis() > deadline) return false
            Thread.sleep(RETRY_MS)
        }
        return true
    }

    /** The live session's ending (`session.txt` lines 126-128): `RUN` / `200 OK`, then the debuggee's FIN. */
    private fun runThenDisconnect(port: Int) {
        debuggeeSocket(port).use { debuggee ->
            val reader = BufferedReader(InputStreamReader(debuggee.getInputStream()))
            answer(reader, debuggee, "BASEDIR ")
            answer(reader, debuggee, "RUN")
        }
    }

    /** A session that answers what [LuaDebugProcess] asks of it and records the errors it reports. */
    private fun recordingSession(port: Int): XDebugSession {
        val configuration =
            LuaRunConfiguration(myFixture.project, LuaRunConfigurationFactory(LuaRunConfigurationType()), "cfg")
                .apply { debugPort = port }
        return Proxy.newProxyInstance(javaClass.classLoader, arrayOf(XDebugSession::class.java)) { _, method, args ->
            when (method.name) {
                "getProject" -> myFixture.project
                "getRunProfile" -> configuration
                "reportError" -> reportedErrors.add(args?.getOrNull(0).toString())
                "reportMessage" -> recordError(args)
                "hashCode" -> System.identityHashCode(configuration)
                "equals" -> false
                "toString" -> "recordingSession"
                else -> null
            }
        } as XDebugSession
    }

    private fun recordError(args: Array<Any?>?) {
        if (args?.getOrNull(1) == MessageType.ERROR) reportedErrors.add(args[0].toString())
    }

    private fun answer(
        reader: BufferedReader,
        debuggee: Socket,
        expectedPrefix: String,
    ) {
        val line = reader.readLine() ?: error("connection closed while expecting '$expectedPrefix'")
        assertTrue(line.startsWith(expectedPrefix), "expected '$expectedPrefix', got '$line'")
        debuggee.getOutputStream().apply {
            write("200 OK\n".toByteArray())
            flush()
        }
    }

    /** Dials the IDE as a MobDebug debuggee does; the listener opens asynchronously, so retry briefly. */
    private fun debuggeeSocket(port: Int): Socket {
        val deadline = System.currentTimeMillis() + SESSION_END_WAIT_MS
        while (true) {
            try {
                return Socket(InetAddress.getLoopbackAddress(), port).apply { soTimeout = SESSION_END_WAIT_MS.toInt() }
            } catch (e: ConnectException) {
                if (System.currentTimeMillis() > deadline) throw e
                Thread.sleep(RETRY_MS)
            }
        }
    }

    private fun freePort(): Int = ServerSocket(0, 1, InetAddress.getLoopbackAddress()).use { it.localPort }

    /** A launched program's handler that records whether the session destroyed or detached it. */
    private class LaunchedProgram : ProcessHandler() {
        val calls: MutableList<String> = CopyOnWriteArrayList()

        fun exit(code: Int) = notifyProcessTerminated(code)

        override fun destroyProcessImpl() {
            calls.add("destroy")
            notifyProcessTerminated(DESTROYED_EXIT_CODE)
        }

        override fun detachProcessImpl() {
            calls.add("detach")
            notifyProcessDetached()
        }

        override fun detachIsDefault(): Boolean = false

        override fun getProcessInput(): OutputStream? = null
    }

    private companion object {
        const val SESSION_END_WAIT_MS: Long = 5_000
        const val EXIT_AFTER_DISCONNECT_MS: Long = 100
        const val DESTROYED_EXIT_CODE: Int = 137
        const val RETRY_MS: Long = 50
        const val SETTLE_MS: Long = 1_000
        const val TICKING_PROGRAM_EXIT_CODE: Int = 3

        /** Prints `tick` every 100 ms until the file named by `$1` exists, then exits with 3. */
        const val TICKING_PROGRAM = "while [ ! -e \"$1\" ]; do echo tick; sleep 0.1; done; exit 3"
    }
}
