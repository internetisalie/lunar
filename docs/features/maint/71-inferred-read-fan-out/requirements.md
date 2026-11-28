---
id: "MAINT-71"
title: "71: Edit Fan-Out Through Inferred Reads"
type: "feature"
status: "todo"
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

Goal (v0.21.22): every type-corpus file's snapshot builds in under 250 ms, cold and after an edit.

## Evidence
[[MAINT-67]] risks-and-gaps DR-02: freezing settled-read sources as well as declared-type ones
(*ubBoth*, 113 edit misses over the four members) recovers 8 more than declared-type sources alone
(*ubS1*, 121); the attribution probe puts 795 of 2309 foreign rebuilds on settled inferred reads.
DR-03 *ubCallee* shows `functionTypeOf` alone recovers nothing.

## Dependencies
[[MAINT-67]] (the door-read tracker this would extend).
