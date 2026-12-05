---
id: "MAINT-70"
title: "70: Edit Fan-Out Through Cycle Reads"
type: "feature"
status: "cancelled"
priority: "high"
parent_id: "MAINT"
folders:
  - "[[features/maint/requirements|maint]]"
---

# MAINT-70: Edit Fan-Out Through Cycle Reads

## Overview
A snapshot built while another file's build is in progress on the same thread (a `require` cycle
through the edited file) holds that build's frame as pending, and its tracker follows everything the
pending build consumes. An edit to any of those files rebuilds the reader, whether or not what it
read changed. This is factoryplanner's edit fan-out, which [[MAINT-67]]'s door reads do not reach.

Goal (v0.21.23): every type-corpus file's snapshot builds in under 250 ms, cold and after an edit.

It also carries [[MAINT-71]]'s settled inferred reads, cancelled into this item: recording them as
verifiable reads helps outside factoryplanner but loses there until cycle answers are stable
(MAINT-71 risks-and-gaps, including the three measured prerequisites).

## Evidence
[[MAINT-67]] risks-and-gaps DR-02: with every source but the file's own frozen (*ubAll*),
factoryplanner has 21 edit misses; with only declared-type and settled-read sources frozen
(*ubBoth*) it has 66, against 76 to 78 at the base. The attribution probe puts 1081 of 2309 foreign rebuilds on reads of a
build still in progress. Re-verifying such a read needs the answer to be independent of which
module started the cycle, which is [[MAINT-66]].

It holds the 62 factoryplanner passes of [[MAINT-61]]'s
[files over target](../61-own-build-cost/files-over-target.md), filed there before this split.

## Constraint from MAINT-66's prototype
With a canonical cycle view, an edited non-canonical member must re-close its cycle to report the
canonical member's partial view; reading the canonical member's final snapshot instead gives a
different answer. Skipping the second build therefore needs a cycle view that does not depend on
the partial state (MAINT-66 risks-and-gaps).

## Dependencies
[[MAINT-66]] (root-independent answers inside `require` cycles); [[MAINT-67]] (the door-read
tracker this would extend).

## Outcome
Cancelled into [[TYPE-25]]: under the linked engine a snapshot depends on the versions of the linked
exports it read, not on the sources another file's build touched, and no build is pending inside
another, so an edit that leaves those exports unchanged rebuilds no reader (TYPE-25-R-04).
