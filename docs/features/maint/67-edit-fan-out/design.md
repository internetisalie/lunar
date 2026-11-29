---
id: "MAINT-67-DESIGN"
title: "Technical Design"
type: "design"
parent_id: "MAINT-67"
folders:
  - "[[features/maint/67-edit-fan-out/requirements|requirements]]"
---

# Technical Design: MAINT-67 — Type-Door Reads

All paths are under `src/main/kotlin/net/internetisalie/lunar/lang/psi/types/`; line numbers are at
the base commit `4a791d5b` (BUG-125). They are the same at `63755f02`, where the base sweeps ran:
BUG-125 changed no line count in the files cited.

## 1. Architecture Overview

### Current State
`LuaTypeSourceRecorder.report` (`LuaTypeSourceRecorder.kt:164`), `reportLookup` (`:205`) and
`replay` (`:284`) write to every open frame. `LuaTypeManagerImpl.resolveType`
(`LuaTypeManagerImpl.kt:118`) runs `doResolveType` (`:337`) inside `recordInto` (`:104`) and, on a
memo hit, replays the stored frame. So a snapshot that resolves `---@type D67` records the file that
declares `D67`, every file that answered its index lookups, and every file its methods came from
(`materializeClass` `:399`, `materializeUnhostedClass` `:458`, `addMethodsOf` `:636`).
`LuaSourceChangeTracker.trackerFor` (`LuaSourceChangeTracker.kt:122`) makes all of them sources, and
re-takes every lookup with its answering URLs added (MAINT-69 design §3.5). An edit inside a function
body of `D67`'s file moves that file's counter, and every reader is rebuilt although `D67` is
unchanged.

### Prior Art in This Repo
- `LuaTypeSourceRecorder.SourceFrame` (`LuaTypeSourceRecorder.kt:51`). **Extended**: a door flag
  and three sets (§2.2).
- `LuaTypeManagerImpl.CachedAnswer` / `recordInto` (`LuaTypeManagerImpl.kt:54`, `:104`).
  **Extended**: the answer carries its fingerprint, and `recordInto` returns the `CachedAnswer`
  (§2.3). `LuaTypeSourceRecorderCoverageTest` counts `CachedAnswer(` constructions; it stays one.
- `LuaSourceChangeTracker.trackerFor`, `LuaTrackedSources`, `LuaSourceSetTracker`
  (`LuaSourceChangeTracker.kt:122`, `:174`, `:186`). **Extended** (§2.4).
- `LuaLookupState` (`LuaSourceChangeTracker.kt`, MAINT-69). **Mirrored, not reused**: `LuaDoorState`
  has the same shape (a per-tracker monitor-guarded state, sticky once moved) but keys on door reads.
- `LuaIndexLookup.fileIds` (MAINT-69, compared exactly since BUG-125). **Not reused**: it records
  *which files answer*; a door digest covers *what the answer says* (§3.3).
- `LuaType.displayName()`. **Not used** as a fingerprint: it renders `{ ... }` for a table and omits
  member types.
- `LuaTypesSnapshot.isPinnable` (`LuaTypes.kt:404`). **Extended** by one clause (§2.5).
- `LuaIndexLookups.answerOf(files)` (MAINT-69, BUG-125). **Changed**: `fileIds` and `urls` are both
  mapped from one list of (id, URL) pairs sorted by id, so `urls[i]` is the file whose id is
  `fileIds[i]` by construction (§3.5).

### Target State
`resolveType` is a *door*. Everything consumed while it computes an answer reaches the frames
below the door as **covered** (`coveredUrls`, `coveredLookups`) instead of raw (`urls`,
`lookups`). Each frame below also receives a `LuaDoorRead`: the name, the answer's fingerprint and
the counter value of every source the answer consumed. A tracker makes raw URLs sources, as now,
and does not make covered URLs sources. When a door read's source counter moves, the tracker
re-resolves the name with no frame open and compares fingerprints; a mismatch makes the tracker's
count move once. Reads of another file's inferred snapshot stay raw (requirements *Scope*).

## 2. Core Components

### 2.1 `net.internetisalie.lunar.lang.psi.types.LuaTypeFingerprint` (new file `LuaTypeFingerprint.kt`)
- **Responsibility**: the identity of a door answer — a digest of a canonical encoding of the
  `LuaType`, holding no PSI.
- **Threading**: pure; any thread. Reads no PSI and no index.
- **Key API**:
  ```kotlin
  data class LuaTypeDigest(val high: Long, val low: Long)   // the first 16 bytes of the SHA-256
  object LuaTypeFingerprint { fun of(type: LuaType?): LuaTypeDigest }
  ```
  Algorithm §3.3. A `data class` of two `Long`s, not a `ByteArray`, so that `==` compares values.

### 2.2 `LuaTypeSourceRecorder` (extended)
```kotlin
class SourceFrame(val isDoor: Boolean = false) {
    // existing sets unchanged
    val coveredUrls: MutableSet<String> = ConcurrentHashMap.newKeySet()
    val coveredLookups: MutableSet<LuaIndexLookup> = ConcurrentHashMap.newKeySet()
    val doorReads: MutableSet<LuaDoorRead> = ConcurrentHashMap.newKeySet()
    fun absorb(other: SourceFrame)          // also copies coveredUrls, coveredLookups, doorReads
    fun absorbCovered(other: SourceFrame)   // §3.1 step 4
    fun isEmpty(): Boolean                  // also requires the three new sets empty
}
fun <T> recordingDoor(body: () -> T): Pair<T, SourceFrame>   // §3.2
fun <T> isolated(body: () -> T): T                            // §3.4 step 5
fun reportDoorRead(read: LuaDoorRead)                         // §3.1

data class LuaDoorRead(val name: String, val fingerprint: LuaTypeDigest, val sources: Map<String, Long>)
```
`report`, `reportLookup` and `replay` route through §3.1; `reportAbsence`, `reportRescuedGlobal`,
`reportInProgressHit`, `reportWarmSnapshot`'s `unreplayedWarm` write and the `pendingFrames` write
keep writing to every frame. `LuaDoorRead` is declared at the end of `LuaTypeSourceRecorder.kt`.
- **Threading**: the frame stack is the existing `ThreadLocal` (`:81`); the sets are concurrent.

### 2.3 `LuaTypeManagerImpl` (extended)
- `CachedAnswer` gains a body property `val fingerprint: LuaTypeDigest by lazy { LuaTypeFingerprint.of(resolvedType) }`.
- `recordInto` returns the `CachedAnswer` it stored; `resolveModule` and `resolveGlobal` append
  `.resolvedType`.
- `resolveType`'s memo hit calls `reportTypeAnswer(name, it)` in place of `replay`; its fresh path is:
  ```kotlin
  val answer = recordInto(cache, name) { LuaTypeSourceRecorder.recordingDoor { doResolveType(name, context) }.first }
  reportTypeAnswer(name, answer)
  answer.resolvedType
  ```
- New `private fun reportTypeAnswer(name: String, answer: CachedAnswer)` — §3.2 steps 3–5.
- New `internal fun typeFingerprint(name: String, context: PsiElement): LuaTypeDigest` — `resolveType(name,
  context)`, then `typeCache.value[name]?.fingerprint ?: LuaTypeFingerprint.of(resolved)`.
- **Threading**: unchanged — callers hold read access.

### 2.4 `LuaSourceChangeTracker.kt` (extended)
```kotlin
internal class LuaTrackedSources(val urls: Set<String>, val pending: List<SourceFrame>, val answers: LuaTrackedAnswers)
internal class LuaTrackedAnswers(val lookups: List<LuaIndexLookup>, val doorReads: List<LuaDoorRead>, val contextUrl: String)
class LuaDoorState {                       // all members @Synchronized
    fun isStale(): Boolean
    fun markStale()
    fun baselineOf(read: LuaDoorRead): Map<String, Long>   // the rebaselined counts, else read.sources
    fun rebaseline(read: LuaDoorRead, counts: Map<String, Long>)
}
// LuaSourceChangeTracker
fun doorTerm(state: LuaDoorState, reads: Collection<LuaDoorRead>, contextUrl: String): Long   // §3.4
private fun sameAnswer(contextUrl: String, read: LuaDoorRead): Boolean                        // §3.4 step 4
private fun trackedLookups(frame: SourceFrame, epoch: Long?, sources: MutableSet<String>): List<LuaIndexLookup>  // §3.5
```
`LuaTrackedSources.lookups` moves to `answers.lookups`. `LuaSourceSetTracker` keeps its three
constructor parameters and gains `private val doorState = LuaDoorState()`.
- **Threading**: `getModificationCount` runs wherever the platform checks the cached value, under
  the caller's read access. §3.4 runs `resolveType` there; no index is queried under
  `LuaDoorState`'s monitor.

### 2.5 `LuaTypesSnapshot.isPinnable` (`LuaTypes.kt:404`)
After the `sourceFrame.urls` clause: `if (sourceFrame.coveredUrls.any { !provenance.isProvisionedUrl(it) }) return false`.

### 2.6 Imports
`LuaSourceChangeTracker.kt` adds `com.intellij.openapi.vfs.VirtualFileManager` and
`com.intellij.psi.PsiManager`. `LuaTypeSourceRecorder.kt` needs none.

### 2.7 Tests
- New `src/test/kotlin/net/internetisalie/lunar/type/LuaTypeFingerprintTest.kt` (`BasePlatformTestCase`,
  for a `PsiElement` to build `LuaTypeReference`s with): requirements TC 15. Types are built with
  their constructors and named arguments; `assertDiffer(component, first, second)` asserts the two
  digests differ.
- New `src/test/kotlin/net/internetisalie/lunar/type/LuaTypeDoorReadTest.kt` (`BasePlatformTestCase`):
  requirements TC 1–4, 6, 8–11, 14, 16–22. Its helpers `assertSettledEqualsRebuilt`, `snapshotOf`, `frameOf`,
  `typeOf`, `append`, `replaceText`, `insertInFunctionBody`, `forceFullRebuild` are copies of
  `LuaIndexLookupTest`'s. `errorsOf(file)` is `snapshotOf(file).getErrors().map { it.message }` in a read action.
- New `src/test/kotlin/net/internetisalie/lunar/type/LuaTypeDoorReadPinnedTest.kt`
  (`TypeElevenDefinitionLibraryTestCase`, for `installDefinitionLibrary` and a pinned library frame):
  requirements TC 23. Its `snapshotOf`, `frameOf` and `psiFileOf` are the base class's, as in
  `LuaIndexLookupPinnedTest`; `replaceText` is `LuaTypeDoorReadTest`'s.
- `TypeElevenIncompleteFrameDecisionTest`: TC 7, through its `verdictOn`.
- `LuaTypeSourceRecorderTest`: TC 12.
- Premise edits, the only changes to existing tests: a frame-set premise that asserts a door-read
  file or lookup in `urls` or `lookups` reads `urls + coveredUrls` or `lookups + coveredLookups` —
  `LuaIndexLookupTest` TC 4 and TC 10, `LuaIndexLookupPinnedTest` (both premises),
  `LuaTypeManagerRecordingTest` (the cache-hit premise), `TypeElevenDr07LazyReferenceProbeTest`
  (`consumedNames`). `LuaSourceChangeTrackerTest` TC 15's construction line becomes
  `LuaTrackedSources(sources, listOf(it), LuaTrackedAnswers(emptyList(), emptyList(), f.virtualFile.url))`.

## 3. Algorithms

### 3.1 Routing a report
1. `stack = openFrames.get()`; `d = stack.indexOfLast { it.isDoor }` (−1 when no door is open).
2. Each frame at index `i ≥ d` is *raw*; each at `i < d` is *covered*.
3. `report(urls)`: raw frames add to `urls`, covered frames to `coveredUrls`.
4. `replay(frame)` (after its `isEmpty` short-circuit): raw frames `absorb(frame)`; covered frames
   `absorbCovered(frame)`, which adds `frame.urls` and `frame.coveredUrls` to `coveredUrls`,
   `frame.lookups` and `frame.coveredLookups` to `coveredLookups`, and the five mark sets
   (`absences`, `unreplayedWarm`, `inProgressHits`, `rescuedGlobals`, `pendingFrames`) to their own
   sets. It does not copy `doorReads`: a covered frame gets the enclosing door's read instead (§3.2).
5. `reportLookup`: raw frames add the `LuaIndexLookup` to `lookups`, covered ones to
   `coveredLookups`; then `report(answer.urls)` as now.
6. `reportDoorRead(read)`: raw frames add `read` to `doorReads` and `read.sources.keys` to
   `coveredUrls`; covered frames add `read.sources.keys` to `coveredUrls`.

The door frame itself is raw (step 2), so the frame `recordInto` opens below it is covered, and the
stored answer frame holds everything in its covered sets.

### 3.2 A door and its read
`recordingDoor(body)`:
1. `door = SourceFrame(isDoor = true)`; return `recordingInto(door, body)`.
2. If `body` throws, `report(door.urls + door.coveredUrls)` after the door is popped, then rethrow:
   an abandoned door's sources reach the frames below as raw sources (requirements MAINT-67-03).

`reportTypeAnswer(name, answer)`:
3. If `LuaTypeSourceRecorder.depth() == 0`, return.
4. `recordingDoor { replay(answer.sourceFrame) }` — the frames below receive the answer's sources as
   covered (§3.1 step 4). On the fresh path this repeats what they already received.
5. `sources = (answer.sourceFrame.urls + answer.sourceFrame.coveredUrls).associateWith { tracker.countOf(it) }`
   with `tracker = LuaSourceChangeTracker.getInstance(project)`; then
   `reportDoorRead(LuaDoorRead(name, answer.fingerprint, sources))`.

A `resolveType` inside another's door is a door read of the outer door frame, whose own read then
lists the inner sources among its own. `resolveType` builds no snapshot, so no frame above a door
belongs to another file's build. Evidence at the base commit: in `LuaTypeManagerImpl.kt` the only
`LuaTypesSnapshot.forFile` calls are in `globalTypeIn` (`:260`, reached from `typeOfGlobalIn` ←
`doResolveGlobal` ← `resolveGlobal`) and `getModuleType` (`:283`, reached from `doResolveModule` ←
`resolveModule`); from `doResolveType` (`:337`) to the end of the file there is no call to
`resolveGlobal`, `resolveModule`, `doResolveGlobal`, `doResolveModule`, `getModuleType`,
`typeOfGlobalIn` or `forFile`, and no `LuaTypesSnapshot` or `LuaTypesVisitor` reference. `TypeParser.kt`,
`LuaGenericSubstitution.kt`, `LuaImplicitFields.kt` and `lang/indexing/LuaReceiverMemberIndex.kt`,
which the materializers call, contain none of those names (`LuaReceiverMemberIndex` names
`typeOfGlobalIn` in comments only). A `LuaTypeReference` those reach calls `resolveType`, which is
the door again.

### 3.3 Fingerprint
`of(type)` streams a canonical encoding of `type` into `MessageDigest.getInstance("SHA-256")` and
returns `LuaTypeDigest(high, low)`, the first two big-endian `Long`s of the 32-byte digest
(`ByteBuffer.wrap(bytes).long` twice). Two answers are the same answer when their digests are
equal. The encoding is the only thing hashed, and it is injective by construction: every value is
preceded by a one-byte tag, every string and collection by its length, so no two different
structures write the same bytes (a union's arms are written as their own digests, so there it
holds up to a digest collision). Truncating SHA-256 to 128 bits leaves a collision chance of about
2^-128 per comparison for answers nobody chose to collide; nothing adversarial chooses Lua sources
to collide a cache. No Java `hashCode()` is involved anywhere.

Primitive writes (all into the digest):
- `tag(t)`: one byte, `t.ordinal` of `private enum class Tag { ABSENT, BACK_REFERENCE, TEXT,
  PRIMITIVE, REFERENCE, CLASS, FUNCTION, ALIAS, UNION, ARRAY, GENERIC, PARAMETERIZED, TABLE, OPAQUE }`.
- `count(n)`: four bytes, big-endian `Int`.
- `flag(b)`: one byte, 1 or 0.
- `text(s)`: `tag(TEXT)`, `count(utf8.size)`, the UTF-8 bytes.
- `optional(x)`: `tag(ABSENT)` when null, else the value's encoding (a type or a text).

`encode(type)`: the walk keeps an `IdentityHashMap<LuaType, Int>` of the types on the current path.
A type already on it writes `tag(BACK_REFERENCE)`, `count(depth)` with the depth it was put at, and
stops. Otherwise it is put at `visiting.size`, its shape is written, and it is removed. `of(null)`
writes `tag(ABSENT)`. Shapes, written in this order:

| Type | Encoding |
|---|---|
| `LuaPrimitiveType` | `tag(PRIMITIVE)`, `text(name)` |
| `LuaTypeReference` | `tag(REFERENCE)`, `text(name)` (dereferencing it is a door read of its own, TC 8) |
| `LuaClassType` | `tag(CLASS)`, `text(name)`; `types(superTypes)`; `members(localMembers)`; `types(typeParameters)`; `types(typeArguments)`; `count(methodTemplates.size)` then, by key, `text(key)`, `encode(value)` |
| `LuaFunctionType` | `tag(FUNCTION)`, `count(params.size)` then each param `text(name)`, `encode(type)`, `flag(isOptional)`, `flag(isVararg)`; `encode(returnType)`; `types(typeParameters)`; `flag(declaredSignature)`, `flag(implicitSelf)`, `flag(countsArguments)` |
| `LuaAliasType` | `tag(ALIAS)`, `text(name)`, `encode(targetType)` |
| `LuaUnionType` | `tag(UNION)`, `count(types.size)`, then each arm's 32-byte digest, the arms digested by a child encoder that shares the path map and sorted with `Arrays.compareUnsigned`: a union is a set, so arm order does not count |
| `LuaArrayType` | `tag(ARRAY)`, `encode(elementType)` |
| `LuaGenericType` | `tag(GENERIC)`, `text(name)`, `optional(bound)`, `flag(capture)` |
| `LuaParameterizedType` | `tag(PARAMETERIZED)`, `encode(baseType)`, `types(arguments)` |
| `LuaTableLiteralType` | `tag(TABLE)`, `members(localMembers)` |
| any other `LuaType` | `tag(OPAQUE)` and the next value of a process-wide `AtomicLong`, so it never matches a re-resolution |

`types(list)` is `count(size)` then `encode` of each, in list order. `members(map)` is `count(size)`
then, by key, `text(key)`, `encode(member.type)`, `text(member.visibility.name)`,
`optional(member.description)`. "By key" is `entries.sortedBy { it.key }`, `String` natural order,
for members and method templates alike. `LuaTypeMember.name` is not written: every construction in
`src/main` stores a member under its own name (`LuaTypeManagerImpl.kt:414`, `:481`, `:651`,
`TypeParser.kt:208`, `LuaImplicitFields.kt:143`, `LuaTypes.kt:241`, `LuaComplexTypes.kt:19`, `:36`),
so it equals the key. `LuaTypeMember.sourceElement` is excluded: it is PSI, and a kept reader holds
no other file's PSI (risks Risk 1.3). The `OPAQUE` serial is written as an 8-byte `Long`. An
`OPAQUE` encoding means a `LuaType` implementation was added without a row here; the implementation
logs it once per class: `if (warnedOpaque.add(type.javaClass)) log.warn("no encoding for ${type.javaClass.name}")`,
with `private val warnedOpaque = ConcurrentHashMap.newKeySet<Class<*>>()` and
`private val log = Logger.getInstance(LuaTypeFingerprint::class.java)` on the object, so the
always-rebuild fallback is visible.

Walk cost: the path map stops cycles only, so a type reachable along several paths is encoded once
per path. A door answer does not cross into another class: a member typed by a class is a
`LuaTypeReference`, encoded by name and not dereferenced. Below a class, the nodes come from
`TypeParser`, which builds a fresh node per occurrence in the annotation text (a tree), and from
`LuaGenericSubstitution`, which puts the same argument object at each occurrence of its type
parameter. So the encoding's size is at most the class's annotation text's type nodes, plus, per
type-parameter occurrence, the size of an argument that is itself parsed from the door name.

Memory: one `LuaTypeDigest` is a 16-byte payload in a 32-byte object (12-byte header with
compressed references, two `Long`s, padded). It is created once per `CachedAnswer` and shared, by
reference, by every `LuaDoorRead` made from that answer: per door read the field is one 4-byte
reference, the size of an `Int` field, and per cached answer 32 bytes more. The canonical encoding
itself is streamed and not kept, because its size grows with every member and nested type of the
answer, and it would be held once per door read in every snapshot's frame.

### 3.4 `doorTerm(state, reads, contextUrl)`
1. If `state.isStale()`, return 1.
2. For each `read` in `reads`: `baseline = state.baselineOf(read)`. If every `(url, count)` in
   `baseline` has `countOf(url) == count`, continue.
3. If `DumbService.isDumb(targetProject)`, `state.markStale()` and return 1.
4. `sameAnswer(contextUrl, read)`: find the file by `VirtualFileManager.getInstance().findFileByUrl`
   and `PsiManager.getInstance(targetProject).findFile`; take
   `LuaTypeManager.getInstance(targetProject) as? LuaTypeManagerImpl`. Any of the three null → false.
5. Else `fingerprint = LuaTypeSourceRecorder.isolated { manager.typeFingerprint(read.name, context) }`,
   where `isolated` swaps the thread's frame stack for an empty `ArrayDeque` and restores it in a
   `finally`, so the re-resolution records into no build. `IndexNotReadyException` → false.
   `ProcessCanceledException` is not caught: it propagates out of `getModificationCount` to the
   cancelled caller, with no state marked or rebaselined, so the next check repeats the read.
   Return `fingerprint == read.fingerprint`.
6. If false, `state.markStale()` and return 1. If true,
   `state.rebaseline(read, read.sources.keys.associateWith { countOf(it) })`.
7. After the loop, return 0.

Step 3 and step 5's catch exist so no index is queried in dumb mode and an
`IndexNotReadyException` raised mid-check does not escape `getModificationCount`. They are not
separately testable: dumb mode already adds `DUMB_OFFSET` through `lookupTerm`, and `resolveType`
returns `null` in dumb mode, so a mutation dropping either has no effect a fixture can observe.
This paragraph is their only record; risks *Test Case Gaps* points here.

Cost: `typeCache` is cleared by every `PsiModificationTracker` tick and is keyed by name only, so
after an edit the first tracker to check `D67` re-materializes it and every other tracker reads the
memoized answer and its lazy fingerprint. Rebaselining makes a later check of the same tracker skip
the read.

`getModificationCount` becomes:
```kotlin
val live = HashSet(tracked.urls)
val liveLookups = HashSet(tracked.answers.lookups)
val liveDoorReads = HashSet(tracked.answers.doorReads)
val degraded = collectPending(live, liveLookups, liveDoorReads)
val fallback = if (degraded) owner.psiModificationCount() else 0L
val lookupTerm = owner.lookupTerm(lookupState, liveLookups)
val doorTerm = owner.doorTerm(doorState, liveDoorReads, tracked.answers.contextUrl)
return live.sumOf { owner.countOf(it) } + owner.structureCount() + lookupTerm + doorTerm + fallback
```
`collectPending` also adds each pending frame's `coveredLookups` to `liveLookups` and `doorReads` to
`liveDoorReads`, and sets `degraded` when its `coveredUrls` hold an unidentified URL.

### 3.5 `trackerFor` and `trackedLookups`
`trackerFor` keeps its first steps, then:
1. After the existing unidentified check on `sources`: if any `frame.coveredUrls` is unidentified
   (`LuaTypeSourceRecorder.isUnidentified`), return `null`.
2. `epoch = currentEpoch()`;
   `answers = LuaTrackedAnswers(trackedLookups(frame, epoch, sources), frame.doorReads.toList(), ownUrl)`;
   return `LuaSourceSetTracker(this, LuaTrackedSources(sources, frame.pendingFrames.toList(), answers), LuaLookupState(epoch ?: Long.MIN_VALUE))`.

`trackedLookups(frame, epoch, sources)`:
1. `covered = frame.coveredLookups - frame.lookups`.
2. If `epoch == null`, return `frame.lookups.toList() + covered`.
3. `raw = currentAnswers(frame.lookups, epoch, sources)` (unchanged: answering URLs become sources).
4. `coveredAnswerUrls = HashSet<String>()`, `newlyAnswering = HashSet<String>()`; for each covered
   `lookup`: `answer = answerOf(lookup.key, epoch)`; add `answer.urls` to `coveredAnswerUrls`; add
   `urlsNotIn(answer, lookup.fileIds)` to `newlyAnswering`; map it to
   `LuaIndexLookup(lookup.key, answer.fileIds)`. The mapped list is `coveredNow`.
5. `coveredAnswerUrls.removeAll(frame.coveredUrls)`; `sources.addAll(coveredAnswerUrls)`;
   `sources.addAll(newlyAnswering)`.
6. Return `raw + coveredNow`.

`private fun urlsNotIn(answer: LuaLookupAnswer, recorded: List<Int>): List<String> =
answer.urls.filterIndexed { index, _ -> answer.fileIds[index] !in recorded }` — the answering files
the lookup did not record. It needs `answer.urls[i]` to be the file whose id is `answer.fileIds[i]`,
which `LuaIndexLookups.answerOf(files)` makes structural rather than a precondition: it builds one
list `val pairs = answering.map { fileIdOf(it) to it.url }.sortedBy { it.first }` and returns
`LuaLookupAnswer(pairs.map { it.first }, pairs.map { it.second })`. Both lists come from `pairs`, so
they agree index for index whether or not they are sorted; the sort serves only BUG-125's exact
comparison of `fileIds`, as before. Only the order of `urls` changes; every consumer adds them to a set.

Step 5 keeps MAINT-69 design §3.2's counters: every file answering a covered lookup is either a door
read's source, whose counter triggers §3.4, or a raw source. When `trackerFor` runs no door is open,
so `frame.coveredUrls` is the union of the frame's door-read sources: a covered entry is written
inside a door that then reports its read (§3.2 step 5) or degrades it to raw (step 2), and `absorb`
copies `coveredUrls` and `doorReads` together.

Why subtracting that frame-wide union does not misdirect a re-check: a file the lookup recorded
answered it inside the door that made the lookup (`reportLookup` reports `answer.urls`), so that
door's own read lists it, and a change to its content re-checks that read. A file that starts or
stops answering *after* the tracker is made changes the lookup's answer set, which `lookupTerm`
turns into a count move; it compares `LuaIndexLookup.fileIds` exactly since BUG-125. What is left is
a file that answers now but was not recorded: a lookup replayed from a frame recorded at an earlier
epoch (a pinned frame). No door read of this frame read that file for the lookup, so a read listing
it for another reason says nothing about it; `newlyAnswering` keeps it raw whatever lists it (TC 23,
where a door read lists it; risks DR-07). TC 14's lookup records the current answer, so it reaches
only step 5's first `addAll`: a file no door read lists (risks DR-08). For a lookup recorded at the current
epoch the recorded and current ids are equal and `newlyAnswering` is empty.

## 4. External Data & Parsing
None: the feature reads no text, CLI output or file contents.

## 5. Data Flow

### Example 1: a body edit to a class file (TC 1)
`use.lua`'s build resolves `D67`: the door covers `cls.lua`, and `use`'s frame gets
`coveredUrls = {cls.lua}` and `doorReads = {D67, fp, {cls.lua: c}}`. Its tracker's sources are
`use.lua` and the bundled stdlib's `builtin.lua`. The edit moves `cls.lua` to `c+1`: `doorTerm` sees the baseline
differ, re-resolves `D67`, gets the same fingerprint, rebaselines and returns 0. The count is
unchanged and `use` is kept.

### Example 2: a field type change (TC 2)
As Example 1, but the re-resolved `D67` has `n: string`; the fingerprint differs, `doorTerm`
returns 1, the count moves, and `use` is rebuilt.

### Example 3: a warm module (TC 10)
`mod67`'s frame holds the `D67` door read. `req67` reads `mod67`'s module type through
`getModuleType`, which records `mod67.lua` raw and replays `mod67`'s frame with no door open, so
`absorb` copies the door read into `req67`'s frame. A change to `D67` then reaches `req67` through
that read, although `mod67.lua`'s own counter did not move.

## 6. Edge Cases
- **Reentrant `resolveType`** (`resolvingTypes` returns `null`): no door read is made for the inner
  call; the outer door's read covers its sources.
- **`resolveType` cycle during a re-check**: if §3.4 step 5 runs on a thread already resolving
  `read.name`, it returns `null`, the fingerprint differs, and the tracker is stale: conservative.
- **A door read whose answer was `null`** (an undeclared name): the digest of `tag(ABSENT)`. Declaring the name
  later changes a covered lookup's answer set, which `lookupTerm` sees.
- **The reader's own file deleted or renamed**: `structureCount` already moves; §3.4 step 4 returns
  false.
- **`ProcessCanceledException` inside a door**: §3.2 step 2 degrades the door's sources to raw.

## 7. Integration Points
No `plugin.xml` change: no extension point, service, index or listener is added.
`LuaSourceChangeTracker` stays the project service it is.

## 8. Requirement Coverage

| Requirement | Priority | Implemented by (section) |
|-------------|----------|--------------------------|
| MAINT-67-01 | M | §2.2, §2.3, §3.1, §3.2, §3.4 |
| MAINT-67-02 | M | §3.3 (every component encoded, digest not `hashCode`), §3.4, §3.1 step 4 (`absorb` copies `doorReads`) |
| MAINT-67-03 | M | §3.2 step 2, §3.5 step 1 and `trackedLookups` steps 4–5, §3.4 steps 3–5 |
| MAINT-67-04 | M | §2.5 |
| MAINT-67-05 | M | §2.7 premise edits, §3.5 step 3 |
| MAINT-67-06 | M | §3.1 to §3.5 |
| MAINT-67-07 | M | §3.1 to §3.5 |
| MAINT-67-08 | S | §3.4 *Cost* |
| MAINT-67-09 | M | §3.1 to §3.5 |

## 9. Alternatives Considered
- **Own file only** (risks DR-02 *ubAll*). Unsound: MAINT-69 design §3.2 makes the answering
  counters load-bearing, and a dependency's declared type change would not rebuild the reader.
- **A syntactic per-file surface hash** (stub or `@class`/`@field` text). Rejected: local
  declarations are stubbed, so a body edit changes the stub tree; and `materializeClass` reads
  body content (implicit `self.x` fields, method bodies' returns), so a hash of tags alone misses
  real changes.
- **Freezing pending frames at build end** (risks DR-03 *freeze1*). Within run-to-run spread.
- **A door on inferred reads** (`getModuleType`, `typeOfGlobalIn`). Re-verifying needs a foreign
  snapshot build inside `getModificationCount`, and most of these rebuilds are of a reader of a
  file whose build is still in progress (risks DR-02, *attribution*).
- **A door on `LuaExpectedCallbackResolver.functionTypeOf`** (risks DR-03 *ubCallee*). No gain.

## 10. Open Questions
_None — every decision is fixed above or tracked in risks-and-gaps.md._
