---
id: "BUG-159"
title: "Debugger values ignore serpent's shared-reference fixups and `1/0`"
type: "bug"
parent_id: "BUG"
status: "todo"
priority: "low"
folders:
  - "[[features/bug-fixes|bug-fixes]]"
---

# BUG-159: Debugger values ignore serpent's shared-reference fixups and `1/0`

Found 2026-12-19 in a live MobDebug session: Lunar main `c4071cd1` in GoLand 2026.2.3, debugging a loom-desktop
extension (golua, Lua 5.5) that dials in to port 8172. Traffic, logs and screenshots: `~/.cache/claude-scratch/lunar/loom-desktop-debug/`.

## Reproduction
Pause in a frame whose variables share a table with an earlier frame (`_ENV` in a nested frame), or a value that
serpent encodes as `1/0` (`math.huge`).

## Expected vs actual
- **Expected:** the shared value is shown (`_ENV = table: 0x…`), and `math.huge` is shown as `inf`.
- **Actual:** STACK sends `_ENV={nil,"table: 0x…"}` followed by the fixup `_[2][3]._ENV[1]=_[1][3]._ENV[1]`. The fixup
  isn't applied, so the IDE shows `_ENV = nil`. `huge=1/0` logs
  `LuaDebugValueParser - Unsupported expression type: LuaBinOpExprImpl`.
