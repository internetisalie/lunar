---
id: "BUG-153"
title: "Instance colon completion offers a fun-typed field under the linked engine"
type: "bug"
parent_id: "BUG"
status: "todo"
priority: "high"
folders:
  - "[[features/bug-fixes|bug-fixes]]"
---

# BUG-153: instance colon completion offers a `fun`-typed field under the linked engine

## 1. Reproduction
Run `MemberEnumerationMetamethodTest.testTheOfferedSetsOfALocalDeclaredClassDoNotMove` with `-PlinkedEngine`: a local `@class` with `---@field __add fun(a: V, b: V): V` and a method `len`, completed after `v:`.

## 2. Expected vs Actual
- **Expected:** `[len]`, as with the recursive engine: a `fun`-typed field is not offered after `:`.
- **Actual (linked engine):** `[__add, len]`.

## 3. Where
Not traced past the test. Found by TYPE-25-06's switch-on suite (TYPE-25 risks-and-gaps DR-20). Blocks TYPE-25-06 Phase 3 (DR-11).
