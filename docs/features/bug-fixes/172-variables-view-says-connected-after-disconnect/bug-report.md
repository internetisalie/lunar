---
id: "BUG-172"
title: "After the debuggee disconnects and the program keeps running, the Variables view still says Connected"
type: "bug"
parent_id: "BUG"
status: "todo"
priority: "low"
folders:
  - "[[features/bug-fixes|bug-fixes]]"
---

# BUG-172: the Variables view says "Connected" after a disconnect

## 1. Reproduction

Debug a program that keeps running after its MobDebug debuggee disconnects (`mobdebug.done()`). The console says
debugging has ended (BUG-169), but the Variables view still shows *Connected*.

## 2. Expected vs actual

Expected: the view says the debuggee disconnected. Actual: *Connected*, because the session has not stopped.

## 3. Root cause

With the split debugger (`xdebugger.toolwindow.split`, on by default) the view reads only
`XDebugProcess.getCurrentStateMessageFlow`, which is `@ApiStatus.Internal` and implemented only by
`JavaDebugProcess`; `getCurrentStateMessage` (the `PyDebugProcess` route) is ignored there. Measured live during
BUG-169 (§4 of its report).

## 4. Fix strategy

Not planned. Overriding the flow needs an entry in `gradle/verifier-internal-api-allowlist.txt` and a check that the
method exists on the 261 floor.
