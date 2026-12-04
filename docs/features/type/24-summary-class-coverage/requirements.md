---
id: "TYPE-24"
title: "24: Index-Then-Link Coverage With Class Members"
type: "feature"
status: "done"
priority: "high"
parent_id: "TYPE"
folders:
  - "[[features/type/requirements|type]]"
---

# TYPE-24: Index-Then-Link Coverage With Class Members

## Overview
[[TYPE-23]] found per-file export summaries cheap to link and stable under edits, but matching only
52% of the engine's known export paths. Most misses were limits of its indexer, chiefly class members
it never attached, and its largest bucket was a defect in the engine's own export ([[BUG-131]]). This
spike measures whether 52% is the approach's ceiling or the prototype's.

## Questions
| ID | Question | Measure |
|----|----------|---------|
| TYPE-24-Q1 | Coverage with classes | With class members attached (LuaCATS classes, `function C:m` / `C.f` methods, inheritance, common `extend`-style class idioms) and the link budget raised, the share of engine-known export paths the linker matches. |
| TYPE-24-Q2 | Coverage where the engine is right | The same share, excluding paths where a hand-checked sample shows the engine wrong (e.g. BUG-131); linker-only paths classified correct or spurious by sample. |
| TYPE-24-Q3 | Cost holds | Index and link time with classes, against TYPE-23's figures. |

## Stop rule
Recommend planning an index-then-link redesign only if Q2 coverage reaches 90% or more with the
remaining misses in nameable, fixable buckets, and Q3 stays far below cold build cost. Otherwise
record the numbers and close.

## Outcome
The stop rule is met, narrowly ([risks-and-gaps](risks-and-gaps.md)): with class members attached the
linker matches 86.4% of the engine's known export paths, 91.6% (90.8–92.9%) where the engine is right,
at about 10% of cold build cost in total. Remaining misses need generic instantiation, library
summaries and recursion handling; druid's link cost and edit stability with classes are open. Whether
to plan a redesign is a product decision. The engine defect found on the way is [[BUG-136]].
