---
id: "BUG-152"
title: "A library @class hosted on a global assignment has no members under the linked engine"
type: "bug"
parent_id: "BUG"
status: "done"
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

## 4. Root Cause
Not BUG-148's hosting rules but the same cause as its first half. A LuaCATS comment above a file's first statement
is a child of the file, so the assignment `wx = {}` hosts nothing (design §3.2, Comment hosting) and `---@class wx`
is a bare tag. `LuaSummarizer.applyBareTags` gave a bare `@class` a new table with only its `@field`s, while the
file's `wx.x = v` and `function wx.f()` writes went into the global `wx`'s own table, which no class part named. So
the class door had no members, and `Vec`'s `len` was not a member of `Vec`. The recursive engine treats the same tag
as an unhosted class (`materializeUnhostedClass`, BUG-400) and reads `wx.x = v` writes in the tag's own file
(`LuaImplicitFields.collect`) and `function wx.f()` declarations (`addMethodsOf`).

## 5. Fix
`LuaSummarizer.adoptGlobalFields`: after a bare `@class C` makes its class table, the table takes the fields of the
tables the file assigns to the global `C`, sharing their write terms. A `@field` keeps its declared value, and a
field the global's table declares (`---@type` on the write) is declared in the class table too. The global's own
value is unchanged, so the global door does not start inheriting (`testTheCompletionDoorGainsAnAnnotatedFieldAndStillDoesNotInherit`
asserts that it does not). The fields are the class table's own, so the first-write rule of BUG-162 applies to them
and a field overrides a base's member. Design §3.2 I4 states it. `LuaSummaryIndex` is bumped to 7.

A first attempt made the class table inherit the global as a base. That joined an own member with the parent's
same-named member (`Derived|class|Show:fun() | fun()` in `MemberEnumerationGoldenTest`), so the fields are copied
instead.

## 6. Verification
- `LuaLinkedClassMembersTest.testABareClassOnTheFirstGlobalAssignmentHasItsMembers`: red at `372e5b3a` (`[]`),
  green with the fix.
- Under `-PlinkedEngine`, green with the fix: `LuaReceiverMemberDoorParityTest.testTheUnionReproducesTheClassDoor`
  and `testTheCompletionDoorGainsAnAnnotatedFieldAndStillDoesNotInherit`, and
  `MemberEnumerationMaterializationTest.testEveryLuaFileTypeRegistrationContributesMembers`.
  `MemberEnumerationMetamethodTest.testTheOfferedSetsOfAGlobalDeclaredClassDoNotMove` now gets `Vec.` as
  `[__add, len, x]` and fails only at its instance colon assertion (`v:` offers `__add`), which is BUG-153.
  `MemberEnumerationGoldenTest` no longer differs at any `class` line of `wx`, `Shapes`, `Base` or `Derived` except
  rows DR-20 assigns elsewhere (`wxID_ANY`'s declared `number`, `onClose`, BUG-430, BUG-150).
- Mutation: `adoptGlobalFields` returning before it copies turns the linked test and
  `testTheUnionReproducesTheClassDoor` red.
