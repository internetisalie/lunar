---
id: "BUG-160"
title: "Each watch is evaluated twice after every pause"
type: "bug"
parent_id: "BUG"
status: "todo"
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
