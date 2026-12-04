---
id: "TYPE-23"
title: "23: Index-Then-Link Type Inference Spike"
type: "feature"
status: "done"
priority: "high"
parent_id: "TYPE"
folders:
  - "[[features/type/requirements|type]]"
---

# TYPE-23: Index-Then-Link Type Inference Spike

## Overview
Today a file's snapshot build resolves a `require` by building the required file's snapshot from
inside its own build. A reader then depends on everything that nested build touched, and inside a
`require` cycle it reads a half-built result. That is the source of the edit cascade
([[MAINT-70]]) and of cycle-order dependence ([[MAINT-66]]); patches on the recursive build have
failed (MAINT-65 DR-03, MAINT-66, [[MAINT-71]]).

This spike measures an alternative shape before any design: **index** each file alone into an
export summary whose cross-file parts are named holes, **link** the summaries (a fixpoint inside a
`require` cycle), then **check** each file against linked exports. It is measurement only: a
throwaway indexer and linker on a scratch branch, with the checker and IDE untouched.

## Questions
| ID | Question | Measure |
|----|----------|---------|
| TYPE-23-Q1 | Coverage | Share of corpus exports whose linked type equals the current engine's inferred export type; classify the misses. |
| TYPE-23-Q2 | Link cost | Link time for factoryplanner's cycle and for the whole corpus, against today's cold builds. |
| TYPE-23-Q3 | Stability | Over the MAINT-60 sweep's edits, the share that leave the edited file's linked summary unchanged. |

## Stop rule
A redesign is planned only if coverage is high, linking is far cheaper than nested builds, and most
edits leave summaries unchanged. Otherwise the numbers are recorded here and the spike closes.

Upper bound for context: MAINT-67 DR-02 *ubAll* (foreign sources frozen) takes factoryplanner's
edit misses from 76 to 21.

## Outcome
Don't plan, by the stop rule ([risks-and-gaps](risks-and-gaps.md)). Linking is far cheaper than nested
builds (whole corpus about 2.8 s against about 68 s of cold builds), and the sweep's edits leave
summaries unchanged, but a per-file summary matches only about half of the engine's known export
paths. Most misses are indexer limits (classes, libraries, dynamic requires), and closing them is most
of the engine's work. The engine-side omission found on the way is [[BUG-131]].
