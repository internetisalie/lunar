---
id: "BUG-170"
title: "Watches and evaluation ignore the selected stack frame"
type: "bug"
parent_id: "BUG"
status: "todo"
priority: "medium"
folders:
  - "[[features/bug-fixes|bug-fixes]]"
---

# BUG-170: evaluation ignores the selected frame

## 1. Reproduction

Pause inside a function, select the caller's frame, and watch a local of the caller (`greeting`). The Variables
view shows `"hello"`; the watch shows `nil`. The capture shows the watches re-sent as `EXEC` with no stack
level. Evidence: loom `v2/item/gitea.internetisalie.net/lunar/lunar/BUG-157/evidence/mobdebug-recheck-2026-12-20.tar.gz` (sha256 `2412976d…`), live recheck of Lunar `8b42ca7e` against loom-desktop v0.46.0.

## 2. Expected vs actual

Expected: watches and Evaluate run in the selected frame (MobDebug `EXEC <chunk> -- { stack = <level> }`).
Actual: they always run in the top frame.

## 3. Root cause

`LuaDebuggerEvaluator.evaluate` never passes its frame's level to the controller.

## 4. Fix strategy

Not planned.
