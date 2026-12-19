---
id: "BUG-147"
title: "A linked snapshot keeps a stale answer after another file's edit changes what a callee resolves to"
type: "bug"
parent_id: "BUG"
status: "todo"
priority: "high"
folders:
  - "[[features/bug-fixes|bug-fixes]]"
---

# BUG-147: a linked snapshot is stale after a callee edit

## 1. Reproduction
Run with `-PlinkedEngine`:
- `LuaIndexLookupTest.testLosingOneOfTwoDeclarationsRetypesTheCallback_MAINT69_TC11`
- `LuaSourceChangeTrackerTest.testAMethodDeclaredLaterInAnotherFile_MAINT63_TC14_method`
- `LuaTypeDoorReadTest.testAChangedMethodSignatureRechecksTheReader_TC22`

## 2. Expected vs Actual
- **Expected:** after each test's edit to another file, the reader's settled snapshot equals a full rebuild:
  TC11 and TC14_method read `string`; TC22's calls stop reporting `Too few arguments` once the parameter becomes
  `y?` (with TYPE-25-06 S-1, which carries `?`).
- **Actual (linked engine):** TC11 *the settled type must equal a full rebuild's expected:<[string]> but
  was:<[undefined]>*; TC14_method *after the edit expected:<[string]> but was:<[undefined]>*; TC22 still reports
  `Too few arguments: expected at least 1, got 0` after the edit.

## 3. Where
Not traced past the tests. Each edit adds or removes a declaration in a file the reader's snapshot had already
resolved through, so the suspects are the snapshot's watches (design §3.7) and the relink's dirty set (design §3.5).
The recursive engine passes all three. Found by TYPE-25-06's switch-on suite (TYPE-25 risks-and-gaps DR-20).
Blocks TYPE-25-06 Phase 3 (DR-11).

## 4. Root Cause
The three tests have three causes.

- **TC14_method** passes since BUG-163's fix (#366): the later file's `function M14:run()` is a class member, and
  its PATCH_KEY entries are read, so `Class(M14)`'s watch is bumped.
- **TC22: a STRUCT entry's rendering left out Phase 1's summary fields.** `LuaLinkShows`' STRUCT_FUNCTION
  rendering wrote each parameter as `name:type` with no optional marker, and no `paramTagged`; its STRUCT_TABLE
  rendering did not mark declared fields. TYPE-25-06 Phase 1 (S-1, S-2, S-3) added `LuaSymParam.optional`,
  `LuaSymFunction.paramTagged` and `LuaSymTable.declaredFields` to the summary, the digest and the watch
  rendering (`LuaLinkRendering`), but not to these renderings, which design §3.5 step 3 compares to find dirty
  entries. So `---@param y number` → `---@param y? number` changed the file's digest and no rendering: no entry
  was dirty and nothing was seeded, so `Class(D67)`'s watch was not answered again. A probe showed its stored
  digest still differing from a fresh one after the edit (`14d059d3` against `f366dacf`), and the reader's
  snapshot kept the same instance with `Too few arguments`.
- **TC11: a callee found by text resolution is a read no watch covers.** `ob.lua`'s `O69.f(function(x) … end)`
  types `x` through `LuaExpectedCallbackResolver.resolveCalleeDeclaration`: the snapshot's own graph gives `O69`
  nothing (`Global(O69)` links as `{?global-external}`: no file declares `O69`, and R2 reads no patches), so the
  resolver resolves `O69.f` by name (`LuaNameReference`, the GLOBAL_DECLARATION index) and reads the one
  declaration through `LuaLinkedTypes.declarationType`. Before the edit the name has two targets, `resolve()`
  is null, no door is asked, and `x` is `undefined`. The snapshot's link keys are then `Global(print)` and
  `Global(O69)` only, and `od.lua` is not in the link state. Deleting the second declaration moves neither
  watch, the generation stays 0, and the snapshot is kept. With the switch off the same read is recorded as an
  index lookup (`recordNameKeys`, MAINT-69), whose tracker rebuilds the reader. Under the switch a snapshot
  depends on its file, its link keys' watches and the target tracker only (design §3.7, Snapshot dependencies),
  so this read has no edge, and TYPE-25-06 Phase 6 deletes `recordNameKeys`. Closing it is a design decision,
  recorded as TYPE-25 risks-and-gaps Gap 2.13, not a watch or Shows fix: no export key answers "the
  declarations a name resolves to".

## 5. Fix
TC22's cause is fixed. `LuaShowStructs` writes `?` after an optional parameter's name and `!` before a declared
field's, and adds `paramTagged` to a function's rendering, so an edit that changes only one of them makes its
STRUCT entry dirty and answers again every watch that read it. A rendering is computed in memory from a
summary, so the summary format and `LuaSummaryIndex`'s version do not change. With the switch off nothing
changes: the link state is used only under the linked engine.

TC11 stays open, blocked on Gap 2.13's decision.

## 6. Verification
- `LuaTypeDoorReadTest.testAChangedMethodSignatureRechecksTheReader_TC22` was red under `-PlinkedEngine` and is
  green after.
- `LuaRelinkTest.testOptionalParameterEditMovesTheWatch`, `testParamTaggedEditMovesTheWatch` and
  `testDeclaredFieldEditMovesTheWatch` each edit one flag and assert the export's read tracker reads -1, the
  export rendering moved, and the state equals a from-scratch link.
- Mutations, one per marker, each turning its test red with the tracker still counting (525, 340, 317): the `?`
  marker removed (TC22 too), `paramTagged` removed, the `!` marker removed.
- `LuaIndexLookupTest.testLosingOneOfTwoDeclarationsRetypesTheCallback_MAINT69_TC11` still fails under
  `-PlinkedEngine` (Gap 2.13).
