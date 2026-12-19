---
id: "BUG-163"
title: "A method defined on a class from a file without @class loses to a receiver write under the linked engine"
type: "bug"
parent_id: "BUG"
status: "todo"
priority: "high"
folders:
  - "[[features/bug-fixes|bug-fixes]]"
---

# BUG-163: a method defined on a class from a file without `@class` loses to a receiver write under the linked engine

## 1. Reproduction
Run `MemberEnumerationMaterializationTest.testFirstWinsWithinAReceiver` with `-PlinkedEngine`. The `@field` assertion passes. The test fails at line 106.

## 2. Expected vs Actual
- **Expected:** `shared` returns `string`, from `Widget.shared` in `widget-extra.lua`, a file with no `@class` tag. This is what the recursive engine gives.
- **Actual (linked engine):** `shared` returns `number`, from the write `w.shared`.

## 3. Where
Not traced. Found by TYPE-25-06's switch-on suite (TYPE-25 risks-and-gaps DR-20, where it was unverified). Blocks TYPE-25-06 Phase 3 (DR-11).
