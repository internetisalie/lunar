---
id: "MAINT-66"
title: "66: Root-Independent Inference Inside require Cycles"
type: "feature"
status: "cancelled"
priority: "medium"
parent_id: "MAINT"
folders:
  - "[[features/maint/requirements|maint]]"
---

# MAINT-66: Root-Independent Inference Inside `require` Cycles

## Overview
Inside a genuine `require` cycle, a module built during another module's build reads that module's
half-built result, sees `any`, and the answer is cached as final: in the module's own snapshot
(`LuaTypes.kt:312`, `:317`) and in `LuaTypeManagerImpl`'s `moduleCache`
(`LuaTypeManagerImpl.kt:172`, `:281`, `:316`). A file's findings can therefore depend on which file
of the cycle was analysed first. BUG-102 §1.3 has a fixture that reproduces it, and BUG-102 §6
lists the design decisions: a cut marker scoped to the open build, the same rule at the four stores
and the `ResolveCache` guard sites, a per-root memo, and which view of a cycle member is the answer.

No measured corpus file shows this once BUG-102's resolver fix lands (MAINT-63 risks DR-23).
MAINT-63's after-edit oracle is the gate that would catch it there, with two blind spots: it skips
luals, and it compares no row whose edit read did not finish within 1 s, or whose rebuild read timed
out (MAINT-63 design §2.6). An oracle failure stops MAINT-63 and blocks it on this item.

## Prototype outcome
Two views were prototyped and measured ([risks-and-gaps](risks-and-gaps.md)). Self-rooted answers make
every factoryplanner file a cold miss. A canonical member per cycle (smallest URL) is root-independent
on every fixture and probed corpus member, but adds an extra cycle build after edits (edit misses
117–129 → 134–140, edit timeouts 75 → 95–97) and raises luals' cold total about 50%, with no item
shown to recover it. Parked until a cycle view is found whose cost [[MAINT-70]] can actually remove.

## Requirements
To be written with the `plan-feature` skill. BUG-102 §1.3 is the first acceptance fixture.

## Outcome
Cancelled into [[TYPE-25]]: the index-then-link engine removes cycle-ordered inference, so neither cycle view is needed.
