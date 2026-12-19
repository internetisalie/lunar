---
id: "BUG-159"
title: "Debugger values ignore serpent's shared-reference fixups and `1/0`"
type: "bug"
parent_id: "BUG"
status: "done"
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

## Root cause

MobDebug serialises STACK replies (and EXEC results) with serpent's `dump`. Serpent writes a table it has
already written, or a table that contains itself, as `nil` in the body, and restores it with an assignment after
the body (`_[2][3]._ENV[1]=_[1][3]._ENV[1]`, `_[1][3]._ENV[1]._G=_[1][3]._ENV[1]`). It writes the numbers a
literal cannot spell as divisions by zero: `1/0 --[[math.huge]]`, `-1/0 --[[-math.huge]]` and `0/0`. Both forms
are stock serpent 0.302, the version bundled in `src/main/lua/mobdebug/init.lua`; the golua host emits the same.

`LuaDebugValueParser` handled neither. An assignment statement stored its value under the target's text
(`localScope["_[2][3]._ENV[1]"]`), so no table was written and the placeholder `nil` stayed. A binary expression
fell through to *Unsupported expression type: LuaBinOpExprImpl*, so the field was dropped.

## Fix

- An assignment writes into the table its target names, evaluating every value first as Lua does. A target
  that does not resolve to a table is skipped. The written value is the same `LuaValue` the source path holds,
  so a shared or self reference is one table in the IDE too. `LuaTable` gained `get`/`set` with Lua's array
  and hash parts; the existing subscript lookup now uses `get`.
- A division whose divisor is the literal `0` is read as the IEEE value it spells. No other binary
  expression is evaluated.
- A number shows as Lua's `tostring` writes it: `inf`, `-inf`, `nan`.

Tests: `TestLuaSerpentFixups` replays a STACK reply recorded from the live session
(`src/test/resources/debug/mobdebug/stack-loom-desktop-line9.txt`) and stock serpent output for `-1/0`, `0/0`
and a self reference.
