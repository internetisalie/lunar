---
id: "BUG-160"
title: "Each watch is evaluated twice after every pause"
type: "bug"
parent_id: "BUG"
status: "done"
priority: "low"
folders:
  - "[[features/bug-fixes|bug-fixes]]"
---

# BUG-160: Each watch is evaluated twice after every pause

Found 2026-12-19 in a live MobDebug session: Lunar main `c4071cd1` in GoLand 2026.2.3, debugging a loom-desktop
extension (golua, Lua 5.5) that dials in to port 8172. Traffic, logs and screenshots: `~/.cache/claude-scratch/lunar/loom-desktop-debug/`.

## Reproduction
Add one watch expression, then pause twice (a step, then a breakpoint).

## Expected vs actual
- **Expected:** one `EXEC return <expr>` per watch per pause.
- **Actual:** the capture shows each watch's `EXEC` sent twice after `OVER` at line 9 and after `RUN` to line 18.

## Root cause

Not two listeners and not two sends from one evaluation: the platform evaluated the watches twice because the
plugin handed it two different top frames. On a pause `XDebugSessionImpl` adopts the execution stack's
`getTopFrame()` as current and evaluates the watches with its evaluator. `LuaSuspendContext` built that frame
on its own, with no stack entry. When the Frames view received the list from `computeStackFrames(0)`, which
built new `LuaStackFrame` objects, it selected index 0, and `XFramesView.processFrameSelection` adopts the
selected frame unless it is the same object (`getCurrentStackFrame() != frame`). `setCurrentStackFrame` then
fired `stackFrameChanged`, and every watch was evaluated again. This is the defect BUG-523 describes from
reading the code; the variables tree was also computed twice, the first time empty.

## Fix

`LuaSuspendContext` builds the frames once from the STACK entries, and `LuaExecutionStack` returns the first
of them from `getTopFrame()` and the same objects from `computeStackFrames`. The top frame keeps the pause
position, where the platform draws the execution point; when a pause has no stack entries the old
position-only frame is still used.

Test: `TestLuaSuspendContextFrames` builds the suspend context from the recorded STACK reply and checks that
the frame the Frames view selects is the top frame the session adopted, and that it carries the first stack
entry.
