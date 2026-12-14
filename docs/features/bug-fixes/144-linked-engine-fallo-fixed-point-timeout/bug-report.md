---
id: "BUG-144"
title: "Under the linked engine fallo's init.lua never finishes its type check"
type: "bug"
parent_id: "BUG"
status: "todo"
priority: "high"
folders:
  - "[[features/bug-fixes|bug-fixes]]"
---

# BUG-144: a file's fixed point does not finish with linked inputs

## 1. Reproduction
Switch `lunar.types.linkedEngine` on and build the snapshot of the type corpus's `fallo` member,
`lua/fallo/init.lua` (MAINT-60 sweep, or open the file).

## 2. Expected vs Actual
- **Expected:** a cold read close to the recursive engine's 1.4 s.
- **Actual:** the cold read times out at 60 s, every time, with and without source location.

## 3. Where
Thread samples at 10, 25 and 45 s are all in the root file's own build, never in the linker or a door:
`LuaLinkedSnapshots.result` → `LuaTypesVisitor.buildSnapshot` → `LuaTypeGraph.checkTypes` → `runFixedPoint` →
`runFixedPointPass` → `checkNodePairs` → `wirePair` → `checkCompatibility` / `wireFunction` / `alignedParams` /
`informativeArms` / `isCompatible`. Which linked-converted inputs drive the extra work is not established.
Possibly related to BUG-142 (fixed-arity conversions of vararg functions). Found by TYPE-25-05 Phase 5's switch-on
sweep. Blocks planning TYPE-25-06.
