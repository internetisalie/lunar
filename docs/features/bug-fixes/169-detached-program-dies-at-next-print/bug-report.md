---
id: "BUG-169"
title: "After the debuggee disconnects, the detached program dies at its next print, though the console says it keeps running"
type: "bug"
parent_id: "BUG"
status: "done"
priority: "high"
folders:
  - "[[features/bug-fixes|bug-fixes]]"
---

# BUG-169: a detached program dies at its next print

## 1. Reproduction

Debug a script that prints every 2 s, connect a MobDebug debuggee, then disconnect it (`mobdebug.done()`,
closing the connection, or killing the debuggee process). The session ends with *"The debuggee closed its
connection. The debug session has ended; the program keeps running and its further output is not shown here."*
and *"Process finished with exit code 0"*. The program's own trace ends at its next print, about 1 s later, and no
lua process is left. Evidence: loom `v2/item/gitea.internetisalie.net/lunar/lunar/BUG-157/evidence/mobdebug-recheck-2026-12-20.tar.gz` (sha256 `2412976d…`), live recheck of Lunar `8b42ca7e` against loom-desktop v0.46.0.

## 2. Expected vs actual

Expected: a program still running when its debuggee disconnects keeps running, and the console says what is true.
Actual: BUG-157's fix ends the session with `processHandler.detachProcess()`, which stops reading the program's
stdout and closes the pipe, so the program is killed by SIGPIPE at its next write; the real exit is never shown.
Before BUG-157 the program kept running (and the session stayed up).

## 3. Root cause

`LuaDebugProcess.endSessionOnDisconnect` (BUG-157) called `processHandler.detachProcess()` when the program outlived
its 1 s exit grace. Detaching an `OSProcessHandler` stops its output readers and closes the program's stdout pipe,
so the program's next write raised SIGPIPE and killed it. The detach notification then printed *Process finished
with exit code 0*, which described the detach, and the program's real end was never shown.

## 4. Fix

A program still running after its debuggee disconnects is neither detached nor destroyed. Only debugging ends: the
controller is already closed, so breakpoints and stepping are inert, and a paused session is resumed
(`XDebugSession.sessionResumed()`, a no-op when not paused). The console prints *The debuggee closed its connection.
Debugging has ended; the program keeps running, and its output continues below. Press Stop to end it.*
(`debug.disconnected.running`, replacing `debug.disconnected.detached`). The handler stays attached, so output keeps
reaching the console and the session ends when the program exits, with its real exit code, or when the user presses
Stop, which destroys the program as `stop()` always has.

The session is left up as it is, with no platform call: `XDebugSession` has no public state for a session running
without a debugger. The comparable platform case is `PyDebugProcess.getCurrentStateMessage`
(`python/src/com/jetbrains/python/debugger/PyDebugProcess.java`), which reports a state other than *Connected* when
its debugger is not connected. With the split debugger, on by default (`xdebugger.toolwindow.split`,
`platform/xdebugger-impl/resources/intellij.platform.debugger.impl.content.xml`), the Variables view reads that
message only through `XDebugProcess.getCurrentStateMessageFlow`, which is `@ApiStatus.Internal` and implemented only
by `JavaDebugProcess`; without it the view says *Connected* for any session not stopped
(`FrontendXDebuggerSession.defaultStateMessage`). Using it would add an entry to
`gradle/verifier-internal-api-allowlist.txt`, so the Variables view still says *Connected* while the program runs, and
the console line is what says debugging has ended. Breakpoint muting (`setBreakpointMuted`) is not used: it is the
user's toggle, and the closed controller already ignores breakpoints.

A session with no program, whose handler is a `DefaultDebugProcessHandler` (DEBUG-05's attach sessions), is ended by
`destroyProcess()`, which on that handler is `notifyProcessTerminated(0)`, as DEBUG-05 design §2.4 specifies.

Regression test: `TestLuaDebugSessionEnd.testDisconnectKeepsAProgramStillRunningAttached` runs a real `sh` program
under an `OSProcessHandler` that prints `tick` every 100 ms until a stop file exists and then exits with 3. After the
debuggee's `RUN` / `200 OK` / FIN it asserts the session is still up past the grace period, further ticks reach the
handler, and that the session ends with exit code 3 once the program exits. Detaching the handler again turns it red.
