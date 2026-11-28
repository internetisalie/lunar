---
id: "BUG-125"
title: "Two different sets of files answering an index lookup can compare equal, because the answer is compared by hash"
type: "bug"
parent_id: "BUG"
status: "done"
priority: "low"
folders:
  - "[[features/bug-fixes|bug-fixes]]"
---

# BUG-125: Index lookup answers are compared by hash

## 1. Reproduction
Found by reading, during MAINT-67's design review, which showed the same composition colliding on
ordinary identifiers in that plan's fingerprint. MAINT-69's tracker keeps a snapshot when a recorded
lookup's answer "fingerprint" is unchanged, and that fingerprint is
`answering.map { fileIdOf(it) }.sorted().hashCode()` (`LuaIndexLookups.answerOf`).

## 2. Expected
A snapshot is re-checked and rebuilt whenever the set of files answering one of its lookups changes.

## 3. Actual
`List.hashCode` is a base-31 polynomial, so distinct sorted id lists can share a hash: `[1, 40]` and
`[2, 9]` both give 1032. A change from one answering set to a colliding one keeps a stale snapshot.

## 4. Reachability
Narrow. A file leaving an answer changes that file's own content, and every answering file is a
recorded source (MAINT-69 design §3.2), so a loss already rebuilds through the file's counter. The
fingerprint alone decides only when files *join* an answer, and for short lists of small positive
ids the hash grows with list length, so `hash(A ∪ C) == hash(A)` needs answers long enough to
overflow 32 bits. No fixture reaches it; it is a soundness gap, not an observed failure.

## 5. Root Cause
`LuaIndexLookups.kt` — `LuaLookupAnswer.fingerprint` and `LuaIndexLookup.fingerprint` are `Int`
hashes of the answering ids, and `LuaSourceChangeTracker.lookupTerm` compares them with `!=`.

## 6. Fix
Both classes hold the sorted answering file ids (`fileIds: List<Int>`) and the tracker compares
the lists. Equal lists mean the same answering set; no hash is involved. The ids come from
`VirtualFileWithId`, which every file an index returns implements.

## 7. Test Strategy
No behavioural regression test: file ids are assigned by the platform, so a fixture cannot choose
two colliding answers, and the gap is unreachable at fixture sizes (§4). MAINT-69's
`LuaIndexLookupTest` and `LuaIndexLookupPinnedTest` cover that a changed answer still rebuilds and
an unchanged one still keeps the snapshot; the full suite gates the change.
