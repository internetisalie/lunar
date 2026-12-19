---
id: "BUG-161"
title: "A Redis Lua line breakpoint's display text is one line low"
type: "bug"
parent_id: "BUG"
status: "done"
priority: "low"
folders:
  - "[[features/bug-fixes|bug-fixes]]"
---

# BUG-161: A Redis Lua line breakpoint's display text is one line low

Found 2026-12-19 in a live MobDebug session: Lunar main `c4071cd1` in GoLand 2026.2.3, debugging a loom-desktop
extension (golua, Lua 5.5) that dials in to port 8172. Traffic, logs and screenshots: `~/.cache/claude-scratch/lunar/loom-desktop-debug/`.

## Reproduction
Set a Redis Lua Line Breakpoint on line 14, then open the Breakpoints dialog (Ctrl+Shift+F8).

## Expected vs actual
- **Expected:** "Line 14".
- **Actual:** "Line 13". The Redis type's `getDisplayText` prints the 0-based `line` rather than `line + 1`.

## Root cause
`LuaLdbBreakpointType.getDisplayText` interpolated `XSourcePosition.line`, which is 0-based.

## Fix
It prints `line + 1`, as `LuaLineBreakpointType` does. Test: `TestLuaLdbBreakpointType.testGetDisplayTextIsOneBased`.

## Notes
Found because BUG-485 lets the Redis type claim the first statement of a block in an ordinary `.lua` file.
