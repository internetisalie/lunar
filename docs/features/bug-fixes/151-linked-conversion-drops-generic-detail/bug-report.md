---
id: "BUG-151"
title: "The linked conversion drops a generic's bound, a generic base's arguments and a member type that mentions a class generic"
type: "bug"
parent_id: "BUG"
status: "done"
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

## 4. Root Cause
Three conversion losses of Gap 2.11:
- A bound: `LuaSymFunction.generics` held names only, so no `LuaGenericType` the converter made had a `bound`. The
  call `sf(1)` against `---@generic T : string` was not checked, and changing the bound moved no digest (TC20).
- A generic inside a table: `tableType` and `arrayType` converted every field and index term by value, and an
  unbound generic evaluates to `unknown`, so `T[]` became `unknown[]` and `{ k: T }` lost `T` (TC18).
- A generic base's arguments: `toClassType` made each base a bare `LuaTypeReference` from the shape's names, so
  `Sub<X> : Box<X, string>` had supertype `Box`, and `Sub`'s flattened member `a` (Box's `T`, evaluated with `X`
  unbound) was a local `unknown` that hid the base (TC19, parity TC-2).

## 5. Fix
- `LuaSymFunction.bounds` (new), read from each `@generic` tag's bound by `LuaSummarizerStatements.genericBounds`,
  carried by `LuaCanonicalForm` and `LuaSummaryNodesCodec`; `LuaLinkRendering` renders a bound as `G[T:<bound>]`, so
  editing a bound bumps the reader. `LuaSummaryIndex` version 8 → 9 (shared with BUG-150).
- `LuaLinkedTypeConverter.termType` now reads at a site (a file and an env) and gives a function-scoped `Generic` its
  converted bound; `typeParameters` carry the bounds too.
- A table's `Generic`/`Capture` field or index term converts through `termType` (`slotType`), so it stays generic
  while unbound.
- `toClassType`'s supertypes keep a part's base arguments as a `LuaParameterizedType`, converted in that part's file
  with the empty env, and an inherited member that converts to `unknown` is left to a parameterized base.

With the switch off nothing changes beyond the index rebuild.

Residual: a member whose own term is a union mentioning a class generic (`---@field u T|number`) still converts by
value. The class digest renders base names, not arguments, so an edit to a base's arguments alone bumps a reader
only through an inherited member's value (design §3.7).

`ChainedCallResultTypeTest.testChainedMismatchStillReported`, listed in DR-20's row for this bug, is not a generic
limit. A probe with the test's fixture under the switch typed `getGeneric(h):resolve()` as `Node`, its declared
return, and reported the `Node`-for-`Gen` argument as `Missing required field 'proto'` (`ERROR`) on both the chained
and the split form; the test keeps only messages containing `is not assignable`, so it sees none. With the switch off
the same probe typed the chain `Gen` and reported `Gen | Gen is not assignable to { ... }` as hypotheses. The linked
engine reports the mismatch, in different words: an expectation for TYPE-25-06 Phase 4. The probe added both
files with `addFileToProject` in `LuaLinkedTestCase`; the test itself opens the reader with `configureByText` and
passes with the switch off.

## 6. Verification
Under `-PlinkedEngine`, red at `313c9571` and green with the fix: `LuaTypeDoorReadTest` TC18, TC19 and TC20,
`Type14ConstraintTest` (both), `Type14InstantiationTest`, `LuaCatsStubAstParityTest.testParameterizedParentIsOneSupertype`,
and the new `LuaLinkedConversionDetailTest` `testAGenericParameterKeepsItsBound`, `testAnArrayOfAGenericKeepsTheGeneric`
and `testAParameterizedBaseKeepsItsArguments`. `LuaLinkRenderingTest.testGenericBoundEditMovesTheRendering` (new)
checks the bound is in the rendering.

Mutations, each restored byte-identically:
- `boundType` returns null: both `Type14ConstraintTest` cases, TC20 and `testAGenericParameterKeepsItsBound` go red;
- `slotType` converts by value: `Type14InstantiationTest.testGenericPositionStillChecksItsShapeDeclared`, TC18 and
  `testAnArrayOfAGenericKeepsTheGeneric` go red;
- supertypes as bare references: TC19, `testParameterizedParentIsOneSupertype` and
  `testAParameterizedBaseKeepsItsArguments` go red;
- the inherited-`unknown` member kept: TC19 goes red;
- the bound dropped from the rendering: `testGenericBoundEditMovesTheRendering` goes red. TC20 does not: it stays
  green with only the rendering mutated, so the rendering test is the falsifier for that line.
