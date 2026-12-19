---
id: "BUG-163"
title: "A method defined on a class from a file without @class loses to a receiver write under the linked engine"
type: "bug"
parent_id: "BUG"
status: "done"
priority: "high"
folders:
  - "[[features/bug-fixes|bug-fixes]]"
---

# BUG-163: a method defined on a class from a file without `@class` loses to a receiver write under the linked engine

## 1. Reproduction
Run `MemberEnumerationMaterializationTest.testFirstWinsWithinAReceiver` with `-PlinkedEngine`. The `@field` assertion passes. The test fails at line 106.

## 2. Expected vs Actual
- **Expected:** `shared` returns `string`, from `Widget.shared` in `widget-extra.lua`, a file with no `@class` tag. This is what the recursive engine gives.
- **Actual (linked engine):** `shared` returns `number`, from the write `w.shared`.

## 3. Where
Not traced. Found by TYPE-25-06's switch-on suite (TYPE-25 risks-and-gaps DR-20, where it was unverified). Blocks TYPE-25-06 Phase 3 (DR-11).

## 4. Root Cause
`function Widget.shared()` in a file with no `---@class Widget` and no `Widget` of its own is a `pg:Widget` patch
(design §3.2 I5, I12). A patch is read only by a `Field` hole whose chain matches it (R7), so it was never a member
of class `Widget`: the class door saw only `w.shared` in `widget.lua`. The recursive engine's class door reads every
`function Widget.m()` declaration in the project as a member, scanning the class name before the declaring local's
name (`collectMethodMembers`), so `Widget.shared` wins.

## 5. Fix
- `LuaLinkPatches.classFunctions(c, k)`: the `pg:c` patches of path `[k]` whose value is a function, read with the
  PATCH_KEY entry `matching` records. `LuaLinkMembers.classMember` answers with them when no part declares `k`,
  before the parts' undeclared fields (design §3.3 R3).
- `LuaLinkPatches.classFunctionNames(c)` adds their names to a class's member names, recording each owner's
  path-less PATCH_KEY entry `pg:c|`. `LuaLinkShows` renders that entry per patch key as the sorted names of the
  file's one-step function patches, so a new `function C.m()` in a file that already owns `pg:C` is dirty (§3.5).
- `LuaLinkWants`: a class wants `pg:<name>` as well as `c:` and `pc:`, a `Str` capture `pg:<value>`, and every
  summary `pg:string`, so these reads stay on the file graph's edges (§3.4).

Residual: the summary does not tell an assignment from a function declaration in the declaring file, so a
`w.x = v` there also ranks below a `function Widget.x()` elsewhere; the recursive engine ranks the assignment
first. Every file that declares `function string.f()` is now an edge of every summary.

## 6. Verification
- `LuaLinkedClassMembersTest`: `testAFunctionOnTheClassNameOutranksTheDeclaringLocal`,
  `testAFunctionOnlyOnTheClassNameIsAMember` and `testANewFunctionInAnAlreadyPatchingFileBumpsTheClassWatch`,
  red at `372e5b3a`, green with the fix; `MemberEnumerationMaterializationTest.testFirstWinsWithinAReceiver` under
  `-PlinkedEngine`, green.
- Mutations, each red: skipping `classFunctions` in `classMember` (the outranking test and
  `testFirstWinsWithinAReceiver`); dropping `classFunctionNames` from the member names (the enumeration and watch
  tests); dropping the path-less entry from `LuaLinkShows` (the watch test).
