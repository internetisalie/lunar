---
id: "BUG-122"
title: "Inspect Code lists thousands of empty `Annotator` information items on Lua identifiers"
type: "bug"
parent_id: "BUG"
status: "todo"
priority: "medium"
folders:
  - "[[features/bug-fixes|bug-fixes]]"
---

# BUG-122: highlighting annotations surface as Inspect Code results

## Reproduction
1. Open a Lua project in GoLand 2026.2.3 with the plugin built from main (c1de62e0).
2. *Code ▸ Inspect Code ▸ Whole project*, default profile.
3. Expand *General ▸ Annotator*, or export the results as XML.

## Expected
Inspect Code lists findings only. Highlighting that carries no message does not appear.

## Actual
On go-screeps (21 Lua files, about 8,800 lines) the *General* group reports **8,128 INFORMATION items
on `.lua` files**, one on nearly every identifier (`screeps`, `const`, `require`, module names), each
with the description `#loc` and no message. The Go plugin produced none on the project's Go code.
Real findings are buried under them, and the group's count reads as 8,140 "information" problems.

## Context
Found 2026-11-28. Lunar's highlighting annotators use `newSilentAnnotation(HighlightSeverity.TEXT_ATTRIBUTES)`
(`lang/syntax/LuaAnnotators.kt`); the two `INFORMATION`-severity silent annotations are
`analysis/LuaTypeHypothesisAnnotator.kt:52` and `luacats/lang/syntax/LuaCatsAnnotator.kt:18`.
Which annotator emits these items is not established.
