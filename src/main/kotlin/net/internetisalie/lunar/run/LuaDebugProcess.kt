/*
 * Copyright 2011 Jon S Akhtar (Sylvanaar)
 *
 *   Licensed under the Apache License, Version 2.0 (the "License");
 *   you may not use this file except in compliance with the License.
 *   You may obtain a copy of the License at
 *
 *   http://www.apache.org/licenses/LICENSE-2.0
 *
 *   Unless required by applicable law or agreed to in writing, software
 *   distributed under the License is distributed on an "AS IS" BASIS,
 *   WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 *   See the License for the specific language governing permissions and
 *   limitations under the License.
 */
package net.internetisalie.lunar.run

import com.intellij.execution.ExecutionResult
import com.intellij.execution.process.ProcessEvent
import com.intellij.execution.process.ProcessHandler
import com.intellij.execution.process.ProcessListener
import com.intellij.execution.ui.ConsoleView
import com.intellij.execution.ui.ConsoleViewContentType.SYSTEM_OUTPUT
import com.intellij.execution.ui.ExecutionConsole
import com.intellij.openapi.application.EDT
import com.intellij.openapi.diagnostic.Logger
import com.intellij.openapi.ui.Messages
import com.intellij.platform.ide.progress.withBackgroundProgress
import com.intellij.platform.util.coroutines.childScope
import com.intellij.xdebugger.DefaultDebugProcessHandler
import com.intellij.xdebugger.XDebugProcess
import com.intellij.xdebugger.XDebugSession
import com.intellij.xdebugger.XSourcePosition
import com.intellij.xdebugger.breakpoints.XBreakpoint
import com.intellij.xdebugger.breakpoints.XBreakpointHandler
import com.intellij.xdebugger.evaluation.XDebuggerEditorsProvider
import com.intellij.xdebugger.evaluation.XDebuggerEvaluator
import com.intellij.xdebugger.frame.XSuspendContext
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import net.internetisalie.lunar.LuaBundle
import net.internetisalie.lunar.util.LunarCoroutineScopeService
import java.net.SocketTimeoutException

class LuaDebugProcess(
    session: XDebugSession,
    val executionResult: ExecutionResult,
) : XDebugProcess(session) {
    private val sessionScope =
        LunarCoroutineScopeService.getInstance(session.project).scope.childScope("LuaDebugSession")
    private val controller: LuaDebuggerController = LuaDebuggerController(session, sessionScope)
    private val lineBreakpointHandler: LuaLineBreakpointHandler? = LuaLineBreakpointHandler(this)

    @Volatile
    private var myClosing = false
    private lateinit var myExecutionConsole: ConsoleView

    override fun getEditorsProvider(): XDebuggerEditorsProvider = LuaDebuggerEditorsProvider()

    override fun startStepOver(context: XSuspendContext?) {
        sessionScope.launch { controller.stepOver() }
    }

    override fun startStepInto(context: XSuspendContext?) {
        sessionScope.launch { controller.stepInto() }
    }

    override fun startStepOut(context: XSuspendContext?) {
        sessionScope.launch { controller.stepOut() }
    }

    override fun stop() {
        log.warn("stopping")
        myClosing = true
        controller.terminate()
        executionResult.processHandler?.destroyProcess()
    }

    override fun resume(context: XSuspendContext?) {
        sessionScope.launch { controller.resume() }
    }

    override fun runToPosition(
        position: XSourcePosition,
        context: XSuspendContext?,
    ) {
        val pos = LuaPosition.createRemotePosition(position, controller.workingDirectory())
        sessionScope.launch { controller.runToCursor(pos) }
    }

    override fun doGetProcessHandler(): ProcessHandler? = executionResult.processHandler

    override fun createConsole(): ExecutionConsole {
        myExecutionConsole = executionResult.executionConsole as ConsoleView
        controller.setConsole(myExecutionConsole)
        return myExecutionConsole
    }

    override fun getBreakpointHandlers(): Array<XBreakpointHandler<*>?> = arrayOf(lineBreakpointHandler)

    override fun sessionInitialized() {
        super.sessionInitialized()

        val processHandler = executionResult.processHandler
        processHandler?.addProcessListener(
            object : ProcessListener {
                override fun processTerminated(event: ProcessEvent) {
                    log.info("processTerminated event received (exitCode=${event.exitCode})")
                    myClosing = true
                    controller.terminated()
                }
            },
        )

        controller.onDisconnect { endSessionOnDisconnect() }

        sessionScope.launch { connectToDebuggee() }
    }

    private suspend fun connectToDebuggee() {
        try {
            withBackgroundProgress(session.project, "Connecting to debugger") {
                log.info("connecting")
                controller.connect()
                log.info("connected")
                session.rebuildViews()
                drainInstalledBreakpoints()
                controller.resume()
                log.info("connection running")
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: SocketTimeoutException) {
            log.info("No debuggee connected: ${e.message}")
            reportNoDebuggee()
        } catch (e: Exception) {
            log.error("Failed to connect to debugger", e)
            executionResult.processHandler?.destroyProcess()
            if (!myClosing) {
                withContext(Dispatchers.EDT) {
                    Messages.showErrorDialog(
                        "Unable to establish connection with debugger:\n${e.message}",
                        "Connecting to Debugger",
                    )
                }
            }
        }
    }

    /**
     * Runs on the reader's thread, after the controller has closed. A program that exits as its connection closes ends
     * the session through its own termination. A session with no program (a [DefaultDebugProcessHandler]) ends here.
     * A program that keeps running (`mobdebug.done()`) stays attached: detaching would close its stdout pipe and kill
     * it at its next write (BUG-169). Only debugging ends: a paused session is resumed, and the session itself ends
     * when the program exits or on Stop.
     */
    private fun endSessionOnDisconnect() {
        val handler = executionResult.processHandler ?: return
        if (myClosing || handler.waitFor(EXIT_GRACE_MS)) return
        if (handler is DefaultDebugProcessHandler) {
            handler.destroyProcess()
            return
        }
        myExecutionConsole.print(LuaBundle.message("debug.disconnected.running") + "\n", SYSTEM_OUTPUT)
        session.sessionResumed()
    }

    private fun reportNoDebuggee() {
        val seconds = LuaDebuggerController.CONNECT_TIMEOUT_MS / 1000
        session.reportError(LuaBundle.message("debug.connect.timeout", controller.port().toString(), seconds))
        executionResult.processHandler?.destroyProcess()
    }

    private val installedBreaks: MutableList<XBreakpoint<*>> = ArrayList()

    override fun getEvaluator(): XDebuggerEvaluator? = session.currentStackFrame?.evaluator

    /** Drain breakpoints registered before the connection was ready; called inside the connect coroutine. */
    private suspend fun drainInstalledBreakpoints() {
        val pending: List<XBreakpoint<*>>
        synchronized(installedBreaks) {
            pending = installedBreaks.toList()
            installedBreaks.clear()
        }
        for (b in pending) controller.addBreakPoint(b)
    }

    fun addBreakPoint(pos: XBreakpoint<*>) {
        log.info("add breakpoint $pos")
        if (controller.isReady) {
            sessionScope.launch { controller.addBreakPoint(pos) }
        } else {
            synchronized(installedBreaks) { installedBreaks.add(pos) }
        }
    }

    fun removeBreakPoint(pos: XBreakpoint<*>) {
        log.info("remove breakpoint $pos")
        sessionScope.launch { controller.removeBreakPoint(pos) }
    }

    companion object {
        private val log = Logger.getInstance(LuaDebugProcess::class.java)

        /** How long a disconnected debuggee's program has to exit before the session goes on without a debugger. */
        internal const val EXIT_GRACE_MS: Long = 1_000
    }
}
