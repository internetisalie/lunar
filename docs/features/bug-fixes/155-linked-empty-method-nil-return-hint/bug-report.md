---
id: "BUG-155"
title: "An empty-bodied method shows a nil return hint under the linked engine"
type: "bug"
parent_id: "BUG"
status: "todo"
priority: "high"
folders:
  - "[[features/bug-fixes|bug-fixes]]"
---

# BUG-155: an empty-bodied method shows a `: nil` return hint under the linked engine

## 1. Reproduction
Run `LuaParameterInlayHintsTest.testUnionMethodParameterHints` with `-PlinkedEngine`.

## 2. Expected vs Actual
- **Expected:** `function Handler:move(posX, posY) end` gets no return-type hint, as with the recursive engine.
- **Actual (linked engine):** an extra `/*<# : nil #>*/` hint after the parameter list.

## 3. Where
Not traced past the test. Found by TYPE-25-06's switch-on suite (TYPE-25 risks-and-gaps DR-20). Blocks TYPE-25-06 Phase 3 (DR-11).
