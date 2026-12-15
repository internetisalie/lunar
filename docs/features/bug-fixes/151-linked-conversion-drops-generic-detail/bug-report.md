---
id: "BUG-151"
title: "The linked conversion drops a generic's bound, a generic base's arguments and a member type that mentions a class generic"
type: "bug"
parent_id: "BUG"
status: "todo"
priority: "high"
folders:
  - "[[features/bug-fixes|bug-fixes]]"
---

# BUG-151: the linked conversion drops generic detail

## 1. Reproduction
Run with `-PlinkedEngine`:
- `Type14ConstraintTest.testDeclaredBoundReportsOnceOnTheArgument`, `testDeclaredClassBoundLeavesTheSeedsMembersUnchanged`
- `Type14InstantiationTest.testGenericPositionStillChecksItsShapeDeclared`
- `ChainedCallResultTypeTest.testChainedMismatchStillReported`
- `LuaTypeDoorReadTest` TC18, TC19, TC20
- `LuaCatsStubAstParityTest.testParameterizedParentIsOneSupertype`

## 2. Expected vs Actual
- **Expected:** what the recursive engine gives: a bound violation is reported
  (*number is not assignable to string @ 1 [ERROR]*); `T[]` keeps `T`; `---@class S : Base<string, number>` has one
  supertype `Base<string, number>`; a member typed `{ k: T }` or `fun(): T` keeps `T`.
- **Actual (linked engine):** no bound report (`[]`); *number is not assignable to undefined[]*; supertypes
  `["Base[]"]`; TC18 and TC19 read `undefined`; TC20's report does not move when the bound does.

## 3. Where
TYPE-25 risks-and-gaps Gap 2.11: `LuaSymFunction.generics` holds names only, bases are names only, and a member
converts unbound unless its whole term is the class's own `Generic`. Found by TYPE-25-06's switch-on suite (DR-20).
Blocks TYPE-25-06 Phase 3 (DR-11).
