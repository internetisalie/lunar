---
id: "BUG-105"
title: "Type snapshots of library files are lost when their PsiFile is garbage-collected, so they are rebuilt after an edit"
type: "bug"
parent_id: "BUG"
status: "done"
priority: "medium"
folders:
  - "[[features/bug-fixes|bug-fixes]]"
---

# BUG-105: Library type snapshots are lost to garbage collection

## 1. Reproduction
Run the MAINT-60 sweep's edit pass with MAINT-63's per-source invalidation prototype (V1). Among the
after-edit reads that still miss the 250 ms target, about half the rebuild time is spent on library
files whose `PsiFile`, or the cached value attached to it, has been collected since the cold pass.
The snapshot is rebuilt from scratch, although no source it read has changed. Holding those files
strongly (prototype V2) cut V1's edit misses on the measured subset from 43 to 25 (MAINT-63 risks
DR-11).

## 2. Expected
A library file's type snapshot survives for as long as no source it read has changed and memory
allows, so an edit elsewhere does not rebuild it.

## 3. Actual
The snapshot lives in a `CachedValue` on the `PsiFile`. Library `PsiFile`s are held softly by the
platform, and are collected under ordinary memory pressure, which discards the snapshot with them.

## 4. Constraint
`docs/engineering-contract.md` forbids hard references to `PsiFile`, so V2's strong holding is not a
fix. A fix needs a cache policy that keeps the snapshot (or enough of it to rebuild cheaply) without
pinning the PSI, for example a soft- or size-bounded cache keyed by `VirtualFile` URL and the
snapshot's dependency stamps.

## 5. Root Cause
`LuaTypes.forFile` (`lang/psi/types/LuaTypes.kt`) caches a snapshot with
`CachedValuesManager.getCachedValue(psiFile, LuaTypesVisitor.KEY)`, so the snapshot lives exactly as
long as the `PsiFile`. The platform's `ClassicFileViewProviderCache` maps each `VirtualFile` to its
view provider through a weak-value map, so a file that no editor or document holds is collected at
the next GC. The snapshot is keyed by the file's own PSI elements (`LuaTypesSnapshot.elementNodes`),
so no cache can keep a snapshot without keeping its file.

Measured with the MAINT-60 sweep on luals, telescope and awesome (134 files), counting every rebuild
during the edit pass by what had become of the earlier snapshot:

| Run | Rebuilds of a lost snapshot | Edit misses | Edit p50 |
|---|---|---|---|
| 512 MB heap | 611 | 41 | 106 ms |
| 2 GB heap | 570 | 43 | 95 ms |
| 2 GB heap, files held softly | 0 | 26 | 51 ms |

A larger heap does not help: the references are weak, so any collection clears them. Held softly,
each file cost about 1.6 MB of heap with its snapshot, measured after GC: 543 files held 860 MB more
than the same run without holding.

## 6. Fix Strategy
`LuaSnapshotRetention`, a project service, holds `SoftReference`s to the files whose snapshots were
read most recently, at most `CAPACITY` (256) of them, evicting the least recently read.
`LuaTypes.forFile` records every read. Files with no physical backing are not held. Soft references
are not hard references (`docs/engineering-contract.md` §4): the collector still reclaims them before
memory runs out, and the cap bounds what they can hold to about 400 MB.

## 7. Test Strategy
`LuaSnapshotRetentionTest`: a snapshot survives `System.gc()` and a later read is served the same
instance; at most `CAPACITY` files are held and the least recently read one is released; a file
created from text is not held. With the `retain` call removed, the survival test fails at its
`assertNotNull`.
