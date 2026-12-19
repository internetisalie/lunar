---
id: "BUG-485"
title: "A line breakpoint cannot be placed on the first statement of any block"
type: "bug"
parent_id: "BUG"
status: "done"
priority: "high"
folders:
  - "[[features/bug-fixes|bug-fixes]]"
---

# BUG-485: A line breakpoint cannot be placed on the first statement of any block

Found 2026-10-10 by [[BUG-461]], whose build-time guard and `@Test` additions made previously
uncollected or vacuous tests actually run. Measured on `e762dc74`.

## Reproduction

`LuaLineBreakpointType.canPutAt` on line 1 of a file whose line 0 is a comment and line 1 is
`local x = 1` (followed by more statements) returns `false`. Line 2 and a later `print(x)` return `true`.

## Expected vs actual

- **Expected**: `true` — the line holds a statement.
- **Actual**: `false`. The parent walk climbs while the ancestor still starts on the queried line; the
  first statement shares its start line with its enclosing BLOCK, so the walk ends on the BLOCK, which is
  not a `LuaStatement`. Test: `TestLuaLineBreakpointType.testCanPutAtFirstStatementOfBlock`
  (`@Disabled("BUG-485 …")`). The file-start case is the one measured; whether a first statement inside a
  function body also fails is not established — the same walk suggests it does.

## Live consequence (2026-12-19)
A MobDebug session in GoLand (main `c4071cd1`) shows the function-body and loop-body cases fail too, and that the
refused line is not left empty: `LuaLdbBreakpointType.canPutAt` accepts it, so Ctrl+F8 on the first statement of a
block silently creates a **Redis** Lua line breakpoint. It looks the same in the gutter, but a MobDebug session never
sends it (no `SETB` for that line in the capture), so the breakpoint is never hit. Evidence: `~/.cache/claude-scratch/lunar/loom-desktop-debug/` (screenshots s28, s29).

## Root cause

Two defects, one per breakpoint type:

- `LuaLineBreakpointType.canPutAt` climbed from each leaf while the ancestor still started on the queried line
  and accepted only if the outermost such ancestor was a `LuaStatement`. A block's first statement starts on the
  same line as its BLOCK, so the climb ended on the BLOCK and the line was refused — at file start, in function
  bodies, loop bodies and `if`/`elseif`/`else` branches alike.
- `LuaLdbBreakpointType.canPutAt` (Redis LDB) accepted any line of any Lua file. The platform
  (`XBreakpointUIUtil.getAvailableLineBreakpointInfo`) collects every line breakpoint type whose `canPutAt`
  accepts the line and creates the breakpoint without asking when exactly one does; on a refused first statement
  that one was the Redis type, whose breakpoints only a Redis debug session registers.

## Fix

- `LuaLineBreakpointType.canPutAt` takes each non-comment leaf's nearest `LuaStatement` ancestor and accepts the
  line when that statement starts on it. A block's closing line (`end`, `until`) and a continuation line still
  belong to a statement that starts earlier, so they stay refused.
- `LuaLdbBreakpointType.canPutAt` refuses every line unless the project target's platform is Redis or Valkey —
  the same gate the Redis inspections, completion and documentation use. An ordinary Lua project therefore has
  exactly one applicable type, and Ctrl+F8 creates a Lua line breakpoint. In a Redis or Valkey project both
  types accept a statement line and the platform asks which to set; no type priority is set, because the choice
  depends on the run configuration, which `canPutAt` cannot see.

Tests: `TestLuaLineBreakpointType` (file start, function body, loop bodies, if branches, block end line, and the
accepting-type list for a plain project) and `TestLuaLdbBreakpointType` (Redis, Valkey and standard targets).
