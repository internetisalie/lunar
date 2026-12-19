---
id: "BUG-149"
title: "A suffixed colon call a.b:m() does not resolve under the linked engine"
type: "bug"
parent_id: "BUG"
status: "done"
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

## 4. Root Cause
`LuaMemberResolution.receiverType` walks the chain's steps through members that have a source element only
(MAINT-53 design §3.5): in a snapshot's graph type, a member with none is demand-only, made by a read, and must
not name a target. For `io.stdout:close()` the head `io` is a global, answered under the switch by
`LuaLinkedTypes.globalType`; its `stdout` member, `---@type File` / `io.stdout = nil`, converts with no source
element, because the converter locates function-valued members only (TYPE-25 risks-and-gaps Gap 2.2). The step
rejected it, the chain had no receiver, and a suffixed colon call has no text fallback, so the name resolved to
nothing. `close` itself was found: a function member's source element is its `LuaFuncDecl`.

## 5. Fix
`LuaMemberResolution.headType` returns the head's type with `fromLinkedDoor`, true when a door answered it
(`resolveGlobal` or `requiredModuleType`) with the switch on. A linked door's conversion holds the summary's
fields and the linked class members only, never a demand-only member, so a step through such a head passes a
member whose source element is null. The final member still needs one to be a target (`declarationTarget`).
With the switch off `fromLinkedDoor` is false and the walk is unchanged. No summary-format change, no added
lookup.

## 6. Verification
- `LuaMemberResolutionTest.aSuffixedColonCallResolvesThroughTheReceiversType` was red under `-PlinkedEngine`
  (*expected:<[function File:close() end]> but was:<[]>*) and is green after; the class's other tests pass both
  ways.
- Mutation: `|| head.fromLinkedDoor` removed from the step's filter turns it red again.
