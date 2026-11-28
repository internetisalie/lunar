---
id: "MAINT-67"
title: "67: Edit Fan-Out Through Pending Frames"
type: "feature"
status: "todo"
priority: "high"
parent_id: "MAINT"
folders:
  - "[[features/maint/requirements|maint]]"
---

# MAINT-67: Edit Fan-Out Through Pending Frames

## Overview
In factoryplanner, an edit rebuilds most of the member, and no single build dominates the read.
Most of those rebuilds do not follow from a recorded source: they come from the pending frames
that `LuaSourceSetTracker` walks (MAINT-63). The evidence is MAINT-61 risks DR-02 and DR-03.

MAINT-61's change sweeps file these passes under MAINT-61 (MAINT-61 risks Gap 2.2). They are
the MAINT-67 rows of MAINT-61's [files-over-target.md](../61-own-build-cost/files-over-target.md).
Related: [[MAINT-69]], the other invalidation channel; [[MAINT-66]], which covers cycle answers read from half-built results.

## Evidence
Under an edit inside a function body, an edited file's dependents are invalidated through two
channels: the per-source counters this item covers, and the index stamps, which [[MAINT-69]]
covers. MAINT-69's evidence table shows each channel alone keeps factoryplanner's misses (83, 69
with the stamps dropped); only removing both reaches 22.

Within this channel, with the stamps dropped:
- A dependency kept only on files whose *inferred snapshot* was read (a nested `forFile`), and not on
  files read through stubs or LuaCATS tags, takes luals from 21 misses to 8 and leaves
  factoryplanner at 69. factoryplanner's fan-out goes through inferred reads and pending frames.
- No snapshot holds another file's PSI: a reflective walk of 342 snapshots (factoryplanner,
  telescope, luals) found 0 elements outside the snapshot's own file. Keeping a dependent's
  snapshot across a source edit retains no stale foreign PSI.
- The per-site count of `LuaTypeSourceRecorder.reportFile` calls during the cold pass, largest
  first: `addMethodsOf` (stub methods), `getModuleType`, `materializeUnhostedClass`,
  `typeOfGlobalIn`, `materializeClass`.

## Requirements
To be written with the `plan-feature` skill. MAINT-61 DR-02 and DR-03 are the starting evidence.
