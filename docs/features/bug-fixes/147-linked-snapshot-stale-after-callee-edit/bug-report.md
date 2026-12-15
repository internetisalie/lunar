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
