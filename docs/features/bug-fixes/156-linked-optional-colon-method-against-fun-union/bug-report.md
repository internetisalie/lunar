---
id: "BUG-156"
title: "A colon method with an optional parameter is reported against a declared string|fun() under the linked engine"
type: "bug"
parent_id: "BUG"
status: "cancelled"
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

## 4. Trace
At `313c9571` (after TYPE-25-06 S-1) the `fun(opts)` message is gone, and every remaining finding of the
test's fixture is a `HYPOTHESIS`, which no inspection reports (`LuaTypeGraph.kt:1615`); the test fails because
`graphMessages` reads every tier. Both engines, one JVM (a throwaway probe):

| `M:close` | Recursive engine | Linked engine |
|---|---|---|
| `---@param opts? {wipe:boolean}`, `return opts` (the test) | class member `fun(opts?): unknown`; no `union fun() \| string` message | `fun(opts?): { }`, the return inferred; `HYPOTHESIS fun(opts?) is not assignable to union fun() \| string` |
| the same with an empty body | none | none (the union-form hypotheses the test does not filter) |
| `---@return table`, `return {}` | `HYPOTHESIS fun(opts?) is not assignable to union fun() \| string` | the same |

The hypothesis is the shared checker's: the dry-run `LuaTypeGraph.isFunctionCompatible` checks the value's return
against `fun()`'s `void`, which converts to a `Nil` demand, so any method that returns a value fails it. The
recursive engine reaches it too once the return is declared. It is reached under the linked engine because the
class door carries the method's inferred return (TYPE-25-05 Phase 4's cross-file inferred returns), where the
recursive engine's class member returns `unknown` for a method with no `---@return`.

Not fixed: no user-visible finding remains, and the cause is in the shared checker. The disposition (DR-20's
hypotheses-only row, or a checker change for both engines) is a planning decision.

## 5. Disposition
Not a linked-engine defect, and no longer user-visible. TYPE-25-06 S-1 (#362) removed the `fun(opts)` finding. What remains is hypothesis-tier, which no inspection shows; the test fails only because `graphMessages` reads every tier. Those hypotheses come from a check both engines share, which treats `fun()`'s `void` return as demanding `nil`. The recursive engine gives the same hypotheses once the method declares `---@return table`. The difference belongs to DR-20's hypotheses-only row.
