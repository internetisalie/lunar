---
id: "BUG-523"
title: "The debugger's initial top frame is built without its stack entry, so it has no variables"
type: "bug"
parent_id: "BUG"
status: "done"
priority: "medium"
folders:
  - "[[features/bug-fixes|bug-fixes]]"
---

# BUG-523: the top frame has no stack entry

Found in the third-pass review (`docs/review.md` §6, finding #109; #110 rides along). Verified against callers
and platform source; **not run**.

**Linked work.** BUG-463 (step pauses have no source position) and DEBUG-05 Phase 1 (`LuaFrameResolver`) change
the same lines in `LuaSuspendContext.kt`. **Fix them together**: BUG-463 §4 already warns that two fixes to this
path means one gets rewritten within the week.

## 1. Reproduction (read, not run)

Pause a debug session at a breakpoint inside a function with locals. Predicted: anything bound to the initial
frame before the Frames view loads sees no locals, and every pause computes Variables twice, the first pass
empty.

## 2. Expected vs actual

- **Expected:** `getTopFrame()` is the same object as the first frame listed by `computeStackFrames(0)`, with
  its stack entry, so its Variables are populated from the first pause.
- **Actual (by reading):** the top frame is a different object with `entry = null`.

## 3. Root cause (read, not executed)

`LuaSuspendContext.kt:62-65` (`initExecutionStack`) builds the top frame with `LuaStackFrame`'s 4-arg constructor,
so `entry = null` and `contextName = null`, and `LuaStackFrame.computeChildren` returns immediately
(`LuaStackFrame.kt:52`). The platform adopts exactly that frame as current on every pause:
`XDebugSessionImpl.updateSuspendContext` sets `currentStackFrame = currentExecutionStack?.topFrame`
(`XDebugSessionImpl.kt:1202-1205`). Variables appear only because `XFramesView`, once `computeStackFrames(0)`
arrives, selects index 0. `LuaStackFrame` does not override `getEqualityObject` (DEBUG-02-09), so index 0 is a
different object and `XFramesView` calls `setCurrentStackFrame` with it (`XFramesView.java:604-611,751-768`).

The top frame and frames[0] also take their positions from different sources (the breakpoint's position versus
the stack entry). That split is where BUG-463's step-pause defect lives.

Related P3 (#110): the `breakpoint` field (`:28`) is written and never read; both secondary constructors take 4
parameters, over the cap; the class holds a hard `Project` (`:26`) for the pause lifetime, unlike its twin
`redis/debug/LuaLdbSuspendContext.kt`.

## 4. Fix strategy

Not planned. Plan with `plan-bug`, together with BUG-463 and DEBUG-05 Phase 1. The report's direction: build the
frame list once in `LuaExecutionStack` from `stack.entries` and return frames[0] as `getTopFrame()`. Rewrite the
class to the `LuaLdbSuspendContext` shape: one primary constructor `(controller, stack, position)` holding no
`Project`.

## 5. Root cause (confirmed)

Confirmed in a live MobDebug session, where it showed as BUG-160: each watch's `EXEC` was sent twice after
every pause. `LuaSuspendContext` built the top frame on its own, with no stack entry, and
`LuaExecutionStack.computeStackFrames` built new frames on every call. The session adopted the first; the
Frames view then adopted frames[0], a different object, and `setCurrentStackFrame` fired `stackFrameChanged`,
so watches and Variables were computed again. The #110 items were as read: the `breakpoint` field was never
read, the two constructors took 4 parameters, and the context held the `Project` for the pause.

## 6. Fix

- `LuaSuspendContext` builds the frames once from the STACK entries. `LuaExecutionStack` takes that list and
  returns its first frame from `getTopFrame()` and the same objects from `computeStackFrames`. The top frame keeps
  the pause position; a pause with no stack entries still gets the position-only frame.
- `LuaSuspendContext` has `LuaLdbSuspendContext`'s shape: one constructor `(controller, stack, position)` and no
  `Project`. Frames read the project through `LuaDebuggerController.project`. A breakpoint pause passes the
  breakpoint's source position, which is all the removed breakpoint constructor used.

Tests: `TestLuaSuspendContextFrames` (see BUG-160).
