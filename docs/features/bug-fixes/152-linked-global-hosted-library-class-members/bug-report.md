---
id: "BUG-152"
title: "A library @class hosted on a global assignment has no members under the linked engine"
type: "bug"
parent_id: "BUG"
status: "todo"
priority: "high"
folders:
  - "[[features/bug-fixes|bug-fixes]]"
---

# BUG-152: a library `@class` hosted on a global assignment has no members under the linked engine

## 1. Reproduction
Run, with `-PlinkedEngine`:
- `LuaReceiverMemberDoorParityTest.testTheUnionReproducesTheClassDoor`
- `LuaReceiverMemberDoorParityTest.testTheCompletionDoorGainsAnAnnotatedFieldAndStillDoesNotInherit`
- `MemberEnumerationMetamethodTest.testTheOfferedSetsOfAGlobalDeclaredClassDoNotMove`
- `MemberEnumerationGoldenTest.testGoldenIsUnchanged`

## 2. Expected vs Actual
- **Expected:** a library class declared `---@class wx` / `wx = {}` resolves with its members (`wx=[wxFileExists, wxID_ANY]`), a subclass of a global-hosted base inherits its members (4), and `Vec.` offers `[__add, len, x]`, as with the recursive engine.
- **Actual (linked engine):** `wx=[]`; the subclass has 2 members, not 4; `Vec.` offers `[__add, x]`, losing the method `len`; the member-enumeration golden records `wx|class|<none>`.

## 3. Where
Not traced past the tests. It may share BUG-148's cause (a bare library `@class` with no members); that has not been checked. Found by TYPE-25-06's switch-on suite (TYPE-25 risks-and-gaps DR-20). Blocks TYPE-25-06 Phase 3 (DR-11).
