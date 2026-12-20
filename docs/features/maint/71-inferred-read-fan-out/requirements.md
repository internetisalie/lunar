---
id: "MAINT-71"
title: "71: Edit Fan-Out Through Inferred Reads"
type: "feature"
status: "cancelled"
priority: "medium"
parent_id: "MAINT"
folders:
  - "[[features/maint/requirements|maint]]"
---

# MAINT-71: Edit Fan-Out Through Inferred Reads

## Overview
A snapshot that reads another file's inferred snapshot after that build has settled
(`LuaTypeManagerImpl.getModuleType`, `typeOfGlobalIn`, `LuaExpectedCallbackResolver.functionTypeOf`)
records the file as a raw source, so any edit to it rebuilds the reader. [[MAINT-67]] verifies
declared-type reads by re-resolving and comparing; doing the same here needs the dependency's
snapshot built inside a tracker check (`getModificationCount`), which [[MAINT-67]] does not do.

Goal (v0.21.24): every type-corpus file's snapshot builds in under 250 ms, cold and after an edit, with the per-file p99 under 100 ms; met when the snapshot-cost sweep prints `release READY`.

## Evidence
[[MAINT-67]] risks-and-gaps DR-02: freezing settled-read sources as well as declared-type ones
(*ubBoth*, 113 edit misses over the four members) recovers 8 more than declared-type sources alone
(*ubS1*, 121); the attribution probe puts 795 of 2309 foreign rebuilds on settled inferred reads.
DR-03 *ubCallee* shows `functionTypeOf` alone recovers nothing.

A prototype of the door, swept against the full type corpus, does not reduce sweep misses:
the cascade outside factoryplanner falls, and factoryplanner's rises by more, because many of its inferred
answers differ when re-verified ([risks-and-gaps.md](risks-and-gaps.md), *Verdict*, DR-04).
Not planned further until its Gap 2.1 is decided.

## Dependencies
[[MAINT-67]] (the door-read tracker this would extend).

## Outcome
Cancelled before implementation and folded into [[MAINT-70]]: the measured prototype
(risks-and-gaps) only pays off once [[MAINT-66]] makes cycle answers root-independent, and MAINT-70
is the item that re-verifies reads after that.
