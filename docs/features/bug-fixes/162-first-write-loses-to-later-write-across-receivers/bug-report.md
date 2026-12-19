---
id: "BUG-162"
title: "A later self-write is unioned into a field's type under the linked engine instead of the first write winning"
type: "bug"
parent_id: "BUG"
status: "done"
priority: "high"
folders:
  - "[[features/bug-fixes|bug-fixes]]"
---

# BUG-162: a later self-write is unioned into a field's type under the linked engine instead of the first write winning

## 1. Reproduction
Run `LuaFileDeclarationScanTest.testFirstWriteWinsAcrossReceiverAndSelfWrites` with `-PlinkedEngine`.

## 2. Expected vs Actual
- **Expected:** `string`, the first write's type, as with the recursive engine.
- **Actual (linked engine):** `number | string`. The later `self` write is unioned in.

## 3. Where
Not traced. TYPE-25-06 Phase 1 (S-2) did not change it. Found by TYPE-25-06's switch-on suite (TYPE-25 risks-and-gaps DR-20, where it was unverified). Blocks TYPE-25-06 Phase 3 (DR-11).

## 4. Root Cause
The summary joins every write to a table field into a union in walk order (design §3.1, Unions), a class table's
included. In `p.lua` the method body is walked at `function P:m()`, so `P`'s table gets `v = string`, then `P.v = 1`
adds `number`, and the class door reads `number | string`. The recursive engine's class door keeps the first
write: `LuaImplicitFields.collect` sorts a class's receiver and `self` writes by document order and keeps the first
(`into.containsKey`).

## 5. Fix
`LuaSummarizer.keepFirstClassWrites`, run after the walk, the bare tags and the deferred I5 writes: each field of a
table with a `className` keeps only its first write. A declared field already holds one value (I4, I8), and a
`methodPart` holds one write. A table with no class name keeps the union. Design §3.2 I5 states the rule.
`LuaSummaryIndex` is bumped to 7. With the switch off nothing reads a summary.

The same rule makes `MemberEnumerationMaterializationTest.testDotColonCollisionResolvesToTheFirstDeclarationInFileOrder`
pass under the switch (DR-20 had it in the equivalent row).

## 6. Verification
- `LuaLinkedClassMembersTest.testFirstWriteWinsAcrossReceiverAndSelfWrites` (switch on in the test) and
  `LuaFileDeclarationScanTest.testFirstWriteWinsAcrossReceiverAndSelfWrites` under `-PlinkedEngine`: red at
  `372e5b3a` (`number | string`), green with the fix.
- Mutation: dropping the `keepFirstClassWrites()` call turns both red.
