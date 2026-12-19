---
id: "BUG-157"
title: "A debug session neither ends nor listens again when the debuggee disconnects"
type: "bug"
parent_id: "BUG"
status: "done"
priority: "medium"
folders:
  - "[[features/bug-fixes|bug-fixes]]"
---

# BUG-157: A debug session neither ends nor listens again when the debuggee disconnects

Found 2026-12-19 in a live MobDebug session: Lunar main `c4071cd1` in GoLand 2026.2.3, debugging a loom-desktop
extension (golua, Lua 5.5) that dials in to port 8172. Traffic, logs and screenshots: `~/.cache/claude-scratch/lunar/loom-desktop-debug/`.

## Reproduction
Start a MobDebug debug session and let a debuggee attach; then close the debuggee's connection (loom-desktop:
reload extensions), once while running and once while paused.

## Expected vs actual
- **Expected:** the session ends, or returns to listening for the next connection.
- **Actual:** idea.log shows `readLoop exiting` → `Disconnected` → `close()`, which closes the `ServerSocket`. The
  session stays up showing "Connected", or, if paused, stale frames with the step buttons enabled. Stepping then does
  nothing and logs nothing, and a reconnecting debuggee gets "connection refused". On the wire: `RUN` / `200 OK`,
  debuggee FIN, IDE FIN/RST, then nothing.

## Notes
Re-listening is DEBUG-05-13 (Could). This bug is the session staying up in a dead state after the connection closes.

## Root Cause
When the debuggee closed its connection, `LuaDebugConnection.readLoop` ended and called
`LuaDebuggerController.DebugObserver.onDisconnected`, which only closed the controller (the listening socket, the
connection and the session's coroutine scope). Nothing told the debug session. A Lua debug session ends when its
process handler terminates, and the handler belonged to the launched process, which was still running: in the live
session it was a separate `lua` process, and the debuggee was loom-desktop dialling in. So the session kept its
"Connected" state, or its paused frames, over a controller that could no longer send anything.

## Fix
`LuaDebuggerController.onDisconnect(listener)` registers a callback that `onDisconnected` runs, on the reader's
thread, after closing the controller. `LuaDebugProcess` registers `endSessionOnDisconnect()`, which does nothing when
the session is already stopping (`myClosing`, set by `stop()` and by the handler's own termination, now `@Volatile`)
and otherwise gives the launched program `EXIT_GRACE_MS` (1 s) to exit:

- **The program exits as its connection closes** (the script ended, or the debuggee was a process that is gone): the
  handler's own termination ends the session. The user sees the session end with the console's usual *Process
  finished with exit code N*, the program's real exit code.
- **The program is still running** (it called `mobdebug.done()`, or, as in the live session, the debuggee is a
  different process from the one launched): the console prints *The debuggee closed its connection. The debug
  session has ended; the program keeps running and its further output is not shown here.*, and the handler is
  detached with `ProcessHandler.detachProcess()`. The debug session ends and the program is not killed. The platform's
  detach notification then prints *Process finished with exit code 0*, which describes the detach, not the program.

Closing the controller cancels the session's coroutine scope, and a debuggee that disconnects while the connection is
still being set up cancelled the connect coroutine, whose `catch (e: Exception)` logged that cancellation as an IDE
internal error; the connect coroutine now rethrows `CancellationException`. The callback is the disconnect bridge
DEBUG-05 design §2.4 specifies for attach sessions (an attach session's `DefaultDebugProcessHandler` detaches the
same way); re-listening after a disconnect (DEBUG-05-13) is not part of this fix.

Regression tests in `TestLuaDebugSessionEnd` replay the live session's ending (`RUN` / `200 OK`, then the debuggee's
FIN) against a real `LuaDebugProcess`: `testDebuggeeDisconnectEndsSession` asserts the session ends,
`testDisconnectDetachesAProgramStillRunning` that a running program is detached and not destroyed, and
`testDisconnectLeavesAnExitingProgramAlone` that a program exiting just after the FIN is neither destroyed nor
detached and keeps its exit code.
