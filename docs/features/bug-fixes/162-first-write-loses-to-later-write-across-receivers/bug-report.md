---
id: "BUG-162"
title: "A later self-write is unioned into a field's type under the linked engine instead of the first write winning"
type: "bug"
parent_id: "BUG"
status: "todo"
priority: "high"
folders:
  - "[[features/bug-fixes|bug-fixes]]"
---

# BUG-162: a later self-write is unioned into a field's type under the linked engine instead of the first write winning

## 1. Reproduction
Run `LuaFileDeclarationScanTest.testFirstWriteWinsAcrossReceiverAndSelfWrites` with `-PlinkedEngine`.

## 2. Expected vs Actual
- **Expected:** `string`, the first write's type, as with the recursive engine.
- **Actual (linked engine):** `number | string`. The later `self` write is unioned in.

## 3. Where
Not traced. TYPE-25-06 Phase 1 (S-2) did not change it. Found by TYPE-25-06's switch-on suite (TYPE-25 risks-and-gaps DR-20, where it was unverified). Blocks TYPE-25-06 Phase 3 (DR-11).
