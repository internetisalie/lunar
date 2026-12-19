---
id: "BUG-158"
title: "A debuggee that does not connect within 5 s is reported as an IDE internal error"
type: "bug"
parent_id: "BUG"
status: "done"
priority: "low"
folders:
  - "[[features/bug-fixes|bug-fixes]]"
---

# BUG-158: A debuggee that does not connect within 5 s is reported as an IDE internal error

Found 2026-12-19 in a live MobDebug session: Lunar main `c4071cd1` in GoLand 2026.2.3, debugging a loom-desktop
extension (golua, Lua 5.5) that dials in to port 8172. Traffic, logs and screenshots: `~/.cache/claude-scratch/lunar/loom-desktop-debug/`.

## Reproduction
Start a Lua debug session whose program never connects to port 8172 (for example `lua -E` with a script that sleeps).

## Expected vs actual
- **Expected:** the session ends with a message to the user that no debuggee connected.
- **Actual:** after `CONNECT_TIMEOUT_MS = 5000` the process is killed, and the only sign is a SEVERE
  `Failed to connect to debugger … SocketTimeoutException: Accept timed out`, logged with `log.error`. That shows as
  the IDE's red internal-error indicator, and the user gets no message.

## Notes
A longer or unbounded listen window and a listen-only configuration are DEBUG-05-05/-06. This bug is only how a
routine timeout is reported.

## Root Cause
`LuaDebugProcess.sessionInitialized` caught every exception from `LuaDebuggerController.connect()` in one
`catch (e: Exception)` and logged it with `log.error`, which the IDE shows as an internal error. The accept timeout,
a `SocketTimeoutException` from the listener's `soTimeout`, took that path. The error dialog that followed races the
process's termination: destroying the process sets `myClosing`, which the dialog checks only after a hop to the EDT.
In the live session the termination won, so the user saw nothing else.

## Fix
`LuaDebugProcess` catches `SocketTimeoutException` separately: it logs it at info level, reports
*No debuggee connected to port N within 5 seconds. The debug session has ended.* through `XDebugSession.reportError`
(the debugger's notification balloon), and destroys the process handler, which ends the session. Other connection
failures keep their existing handling. The wait itself is unchanged; DEBUG-05-05/-06 make it configurable and
cancellable.

Regression test: `TestLuaDebugSessionEnd.testAcceptTimeoutIsReportedAsDebuggerError` starts a real `LuaDebugProcess`
that no debuggee dials, and asserts that the session ends with exactly one reported debugger error naming the port.
