---
id: "BUG-156"
title: "A colon method with an optional parameter is reported against a declared string|fun() under the linked engine"
type: "bug"
parent_id: "BUG"
status: "todo"
priority: "high"
folders:
  - "[[features/bug-fixes|bug-fixes]]"
---

# BUG-156: a colon method with an optional parameter is reported against a declared `string|fun()` under the linked engine

## 1. Reproduction
Run `LuaDotCallExplicitSelfTest.testOptionalParamMethodMatchesUnionWithFunTypeInDryRun` with `-PlinkedEngine`: `---@param opts? {wipe:boolean}` / `function M:close(opts)`, passed where `string|fun()` is declared.

## 2. Expected vs Actual
- **Expected:** no finding, as with the recursive engine: `opts` is optional, so the method is a valid zero-argument callback.
- **Actual (linked engine):** `fun(opts?) is not assignable to union fun() | string` and `fun(opts) is not assignable to union fun() | string`. The severity comes from the declared demand, so it is shown to the user.

## 3. Where
Not traced past the test. Found by TYPE-25-06's switch-on suite (TYPE-25 risks-and-gaps DR-20). Blocks TYPE-25-06 Phase 3 (DR-11).
