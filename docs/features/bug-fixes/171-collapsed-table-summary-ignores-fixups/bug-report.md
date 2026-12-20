---
id: "BUG-171"
title: "A table's collapsed summary and inline value still show serpent's nil placeholders"
type: "bug"
parent_id: "BUG"
status: "todo"
priority: "low"
folders:
  - "[[features/bug-fixes|bug-fixes]]"
---

# BUG-171: collapsed table summaries ignore serpent fixups

## 1. Reproduction

Pause where a local table holds a shared or self reference (`pair = {left = t, right = t}`,
`cycle.self = cycle`). Expanded, the children are correct (BUG-159). The collapsed summary in Variables and the
editor's inline value show `pair = {right={1,2},left=nil}` and `cycle = {self=nil,…}`. Evidence: loom `v2/item/gitea.internetisalie.net/lunar/lunar/BUG-157/evidence/mobdebug-recheck-2026-12-20.tar.gz` (sha256 `2412976d…`), live recheck of Lunar `8b42ca7e` against loom-desktop v0.46.0.

## 2. Expected vs actual

Expected: the summary agrees with the expanded children. Actual: it shows the raw serpent text, before fixups.

## 3. Root cause

Not traced. The summary appears to be the value's raw text rather than a rendering of the parsed table.

## 4. Fix strategy

Not planned.
