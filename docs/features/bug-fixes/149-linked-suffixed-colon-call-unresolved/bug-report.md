---
id: "BUG-149"
title: "A suffixed colon call a.b:m() does not resolve under the linked engine"
type: "bug"
parent_id: "BUG"
status: "todo"
priority: "high"
folders:
  - "[[features/bug-fixes|bug-fixes]]"
---

# BUG-149: a suffixed colon call does not resolve under the linked engine

## 1. Reproduction
Run `LuaMemberResolutionTest.aSuffixedColonCallResolvesThroughTheReceiversType` with `-PlinkedEngine`.

## 2. Expected vs Actual
- **Expected:** `a.b:m()` resolves through the type of `a.b` to `function File:close() end` (MAINT-53), as it does
  with the recursive engine.
- **Actual (linked engine):** *expected:<[function File:close() end]> but was:<[]>*: no target, so Go to
  Declaration and Find Usages miss the method.

## 3. Where
`LuaMemberResolution.typedTargets` walks the receiver chain through `LuaType.resolveMember`; under the switch the
receiver comes from `LuaLinkedTypes.moduleType` (`LuaMemberResolution.kt:173`). Not traced further. Found by
TYPE-25-06's switch-on suite (TYPE-25 risks-and-gaps DR-20). Blocks TYPE-25-06 Phase 3 (DR-11).
