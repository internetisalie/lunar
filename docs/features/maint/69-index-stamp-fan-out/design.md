---
id: "MAINT-69-DESIGN"
title: "Technical Design"
type: "design"
parent_id: "MAINT-69"
folders:
  - "[[features/maint/69-index-stamp-fan-out/requirements|requirements]]"
---

# Technical Design: MAINT-69 — Per-Key Index Dependencies for Unpinned Snapshots

## 1. Architecture Overview

### Current State
`LuaSourceSetTracker.getModificationCount()` (`LuaSourceChangeTracker.kt:117`) returns the per-URL
counters of a snapshot's sources plus `LuaSourceChangeTracker.resolutionCount()` (`:56`), which is
`structureEpoch` plus `LuaStampTotal.advance` over the `FileBasedIndex.getIndexModificationStamp`
values `indexStamps()` (`:90`) reads. Any edit that changes any file's data in one of those indexes
moves the total, so every unpinned snapshot in the project is stale. A local declaration inside a
function body is stubbed, so it moves the `Stubs` stamp (requirements *Evidence*).

The stamps exist because a build reads index answers that do not name a file it records
(MAINT-63 design §3.3, *Index choice*): a declaration written later in a file the build never
consumed changes the answer. MAINT-63's `LuaSourceChangeTrackerTest` TC 3, TC 4 and the TC 14
fixtures `gtab`, `lclass0`, `gfunc`, `method` and `mfield2`, and
`TypeElevenDr15LateLibraryAnswerTest.testAProjectDeclarationWrittenAfterALibraryAnsweredStillOutranksIt`,
are those cases, and with the stamps removed and nothing in their place they fail (risks DR-04).

### Prior Art in This Repo
- `LuaSourceChangeTracker`, `LuaSourceSetTracker`, `LuaStampTotal` (MAINT-63,
  `lang/psi/types/LuaSourceChangeTracker.kt`). **Extended**: the stamp total stops being a count
  term and becomes the epoch that decides when lookups are re-checked (§3.3).
- `LuaTypeSourceRecorder.SourceFrame` (TYPE-11, MAINT-63). **Extended** with a `lookups` set. Its
  `absences` and `rescuedGlobals` keys (`"global:x"`, `"module:x"`) stay as they are: they serve
  `LuaTypesSnapshot.isPinnable` only, and name a resolution, not an index query.
- `LuaSourceChangePreprocessor` (MAINT-63). **Unchanged**: file counters and the structure epoch
  keep their meaning; file creation, deletion and rename still reach every snapshot through it.
- Index helpers that already answer the same queries: `LuaReceiverMemberIndex.membersIn`
  (`LuaReceiverMemberIndex.kt:591`), `LuaGlobalAssignmentNavigation.find`,
  `LuaMemberFieldNavigation.find`. **Not reused** for fingerprints: each loads PSI to build its
  answer, and a lookup needs only the answering files (§3.1).

### Target State
Every index query a snapshot build makes for another file's declarations is recorded in the open
frames as a `LuaIndexLookup`: which index, which scope, which key, and a fingerprint of the set of
files that answered. Every answering file's URL is recorded as a source at the same moment, whether
or not the build goes on to read that file, so a change to what an answering file says moves its
per-file counter, and the fingerprint has only to cover which files answer. An unpinned snapshot's tracker sums its URL counters, the structure epoch, and a per-tracker drift
counter. The drift counter is re-checked only when the stamp epoch has moved since the tracker last
checked: then each recorded lookup is fingerprinted again, and the drift counter goes up by one if
any fingerprint differs. An edit that changes no looked-up answer moves no snapshot it did not
consume.

## 2. Core Components

### 2.1 `net.internetisalie.lunar.lang.psi.types.LuaIndexLookups.kt` (new file)
Holds the following declarations, all value types (strings and ints only, engineering contract §4):

```kotlin
enum class LuaLookupScope { ALL, PROJECT }

enum class LuaLookupIndex {
    GLOBAL_ASSIGNMENT,   // LuaGlobalAssignmentIndex.KEY        (FileBasedIndex)
    CATS_TYPE_NAME,      // LuaCatsTypeNameIndex.KEY            (FileBasedIndex)
    MEMBER_FIELD,        // LuaMemberFieldIndex.KEY             (FileBasedIndex)
    RECEIVER_MEMBER,     // LuaReceiverMemberIndex.KEY          (FileBasedIndex)
    GLOBAL_DECLARATION,  // LuaGlobalDeclarationIndex.KEY       (StubIndex)
    CLASS_NAME,          // LuaClassNameIndex.KEY               (StubIndex)
    ALIAS,               // LuaAliasIndex.KEY                   (StubIndex)
}

data class LuaLookupKey(val index: LuaLookupIndex, val scope: LuaLookupScope, val key: String)

data class LuaLookupAnswer(val fingerprint: Int, val urls: List<String>)

data class LuaIndexLookup(val key: LuaLookupKey, val fingerprint: Int)

object LuaIndexLookups {
    fun answer(targetProject: Project, lookupKey: LuaLookupKey): LuaLookupAnswer   // §3.1
}
```

- **Threading**: `answer` runs in a read action (it queries indexes). In dumb mode it throws
  `IndexNotReadyException`: `lookupTerm` catches it (§3.4); inside a build it propagates, as the
  build's own index queries already do.
- **Private helpers** (each ≤3 arguments): `searchScopeOf(targetProject, scope)`,
  `<V> containingFiles(id: ID<String, V>, key, scope): LuaLookupAnswer`,
  `stubFiles(indexKey: StubIndexKey<String, *>, lookupKey, targetProject): LuaLookupAnswer`,
  `answerOf(files: Iterator<VirtualFile>): LuaLookupAnswer`, `fileIdOf(file: VirtualFile): Int`.

### 2.2 Edits to `LuaTypeSourceRecorder` (`LuaTypeSourceRecorder.kt`)
- `SourceFrame` gains `val lookups: MutableSet<LuaIndexLookup> = ConcurrentHashMap.newKeySet()`,
  added to `absorb` (`lookups.addAll(other.lookups)`) and to `isEmpty` (`&& lookups.isEmpty()`).
- New:
  ```kotlin
  fun reportLookup(targetProject: Project, lookupKey: LuaLookupKey)   // §3.2
  ```

### 2.3 Edits to `LuaSourceChangeTracker.kt`
- `LuaSourceChangeTracker`:
  - **Removed**: `resolutionCount()`.
  - **New state**: `private val answerMemo = AtomicReference(LuaAnswerMemo(Long.MIN_VALUE))`.
  - **New API**:
    ```kotlin
    fun currentEpoch(): Long?                                                   // §3.3 step 1
    fun answerOf(lookupKey: LuaLookupKey, epoch: Long): LuaLookupAnswer          // §3.3 step 2
    fun lookupTerm(state: LuaLookupState, lookups: Collection<LuaIndexLookup>): Long  // §3.4
    fun structureCount(): Long                                                  // structureEpoch.modificationCount
    ```
  - `trackerFor`'s last statement (`return LuaSourceSetTracker(this, sources, frame.pendingFrames.toList())`)
    becomes §3.5, through a new private helper
    `private fun currentAnswers(lookups: Collection<LuaIndexLookup>, epoch: Long, sources: MutableSet<String>): List<LuaIndexLookup>`.
  - `indexStamps()` and `stampOf` are unchanged.
- `LuaStampTotal`: `dumbValue` and the `lastIndexTerm` field are removed, and with the field
  `advance` loses its assignment `lastIndexTerm = offset + stamps.sum()` (`LuaSourceChangeTracker.kt:163`);
  its return value is unchanged.
- **New** `internal class LuaAnswerMemo(val epoch: Long)` with
  `val values: ConcurrentHashMap<LuaLookupKey, LuaLookupAnswer> = ConcurrentHashMap()`.
- **New** `internal class LuaTrackedSources(val urls: Set<String>, val pending: List<LuaTypeSourceRecorder.SourceFrame>, val lookups: List<LuaIndexLookup>)`.
- **New** `class LuaLookupState(private var validatedEpoch: Long)`, holding `private var drift = 0L`:
  ```kotlin
  @Synchronized fun drift(): Long
  @Synchronized fun needsCheck(epoch: Long): Boolean                    // epoch > validatedEpoch
  @Synchronized fun checked(epoch: Long, moved: Boolean): Long          // §3.4 step 5
  ```
- `LuaSourceSetTracker` becomes
  `internal class LuaSourceSetTracker(private val owner: LuaSourceChangeTracker, private val tracked: LuaTrackedSources, private val lookupState: LuaLookupState) : ModificationTracker`
  (§3.6). It holds no `Project`, `PsiFile` or `VirtualFile`.
- **Threading**: `answerOf`, `lookupTerm`, `currentEpoch` and `getModificationCount` run in
  read actions. `LuaLookupState`'s methods are `@Synchronized` and never run an index query while
  holding the monitor (§3.4). `getModificationCount` runs wherever the platform checks the cached
  value, the EDT included, so a check after an epoch move queries indexes on the calling thread; the
  memo makes it one query per distinct key per epoch (cost: risks DR-02).

### 2.4 Lookup sites
Each site calls `LuaTypeSourceRecorder.reportLookup` **before** its query, with the query's own key
and scope. In `LuaTypeManagerImpl` through a new private helper
`private fun record(index: LuaLookupIndex, scope: LuaLookupScope, key: String)` that calls
`LuaTypeSourceRecorder.reportLookup(project, LuaLookupKey(index, scope, key))`.

| Site (file:function) | Query it precedes | Lookup recorded |
|---|---|---|
| `LuaTypeManagerImpl.doResolveGlobal`, before `typeOfGlobalIn(GlobalSearchScope.projectScope(project), …)` | `getContainingFiles(LuaGlobalAssignmentIndex.KEY, name, projectScope)` | `GLOBAL_ASSIGNMENT`, `PROJECT`, `name` |
| `LuaTypeManagerImpl.doResolveGlobal`, before `typeOfGlobalIn(GlobalSearchScope.allScope(project), …)` | the same, `allScope` | `GLOBAL_ASSIGNMENT`, `ALL`, `name` |
| `LuaTypeManagerImpl.doResolveType`, before `StubIndex.getElements(LuaClassNameIndex.KEY, …)` | class-name stub lookup | `CLASS_NAME`, `ALL`, `name` |
| `LuaTypeManagerImpl.doResolveType`, before `StubIndex.getElements(LuaAliasIndex.KEY, …)` | alias stub lookup | `ALIAS`, `ALL`, `name` |
| `LuaTypeManagerImpl.catsClassTags`, before `getContainingFiles(LuaCatsTypeNameIndex.KEY, …)` | tag-name lookup | `CATS_TYPE_NAME`, `ALL`, `name` |
| `LuaTypeManagerImpl.addMethodsOf`, before `LuaReceiverMemberIndex.membersIn`, only when `scan.onlyIn == null` | receiver members | `RECEIVER_MEMBER`, `ALL`, `scan.receiver` |
| `LuaTypeManagerImpl.declaredMethod`, before `StubIndex.getElements(LuaGlobalDeclarationIndex.KEY, …)`, only when `scan.onlyIn == null` | method declaration | `GLOBAL_DECLARATION`, `ALL`, `"${scan.receiver}$separator${member.name}"` |
| `LuaExpectedCallbackResolver.resolveCalleeDeclaration`, before `nameRef.reference?.resolve()` | `LuaNameReference.resolveByText`'s index queries | each key of `LuaNameReference.lookupKeys()` (§3.7) |

**The choke point.** `LuaTypeSourceRecorder.reportLookup` is the one call every recorded lookup
makes: the `record` helper above and `recordNameKeys` below are its only callers. It records the
answering files' URLs together with the lookup (§3.2 step 5), so no consumer of an answer has to
report the files it reads; `reportFile` calls that already exist stay as they are. Index queries a
build makes without passing through it:

| Query | Why it needs no lookup |
|---|---|
| file-scoped `addMethodsOf` / `declaredMethod` (`scan.onlyIn != null`) | its only file is the declaring file, which `materializeClass` already records with `reportFile` |
| `LuaImplicitFields.mayAssignMembers`' `getFileData` | reads one file the build already records |
| `FilenameIndex` (`LuaModuleFileResolver.kt:44`) | answers change only on file creation, deletion or rename, which tick the structure epoch (`LuaSourceChangePreprocessor`) |
| `LuaFileBindingsIndex` (`LuaNameReference.resolveByText`'s `queryFiles`) | risks Risk 1.2 |
| `LuaNameReference.resolveByText` called other than behind `recordNameKeys` | none inside a build: every `resolveByText` `MEMBER_FIELD` query inside a build is matched by a `MEMBER_FIELD` record (risks DR-01) |

`LuaExpectedCallbackResolver` gains `private fun recordNameKeys(nameRef: LuaNameRef)`:
`val reference = nameRef.reference as? LuaNameReference ?: return`, then
`reference.lookupKeys().forEach { LuaTypeSourceRecorder.reportLookup(nameRef.project, it) }`.
Recording happens at the caller, not inside `resolveByText`, because `LuaNameReference.multiResolve`
serves a bare name from `ResolveCache`: a build that resolves after the highlighter has already
resolved the same reference runs no query (§6). `resolveMethodCalleeType` records nothing: a colon
member name resolves through `LuaColonCallResolution`, which queries no index; the type-engine doors
it reaches record their own lookups.

### 2.5 `LuaNameReference.lookupKeys()` (new, `internal`, in `lang/LuaNameReference.kt`)
`internal fun lookupKeys(): List<LuaLookupKey>`, §3.7. It reuses the private `lexicalTargetOf`,
`getQualifiedName`, `namesATableKey` and `isBareWriteTarget` of the same class, so the keys follow
`resolveByText`'s branches.

### 2.6 `net.internetisalie.lunar.type.LuaIndexLookupTest` (new, test source)
`BasePlatformTestCase`, methods `test…_MAINT69_TC<n>` for requirements TC 1 to TC 6 and TC 9 to TC 11, with the
`append`, `snapshotOf`, `frameOf`, `typeOf` and `forceFullRebuild` helpers of
`LuaSourceChangeTrackerTest` copied as private helpers (each ≤3 arguments), and the new helpers `stubStamp`, `replaceText` and
`insertInFunctionBody`.
`stubStamp(): Long` is
`runReadAction { FileBasedIndex.getInstance().getIndexModificationStamp(StubUpdatingIndex.INDEX_ID, project) }`.

`replaceText(file: PsiFile, from: String, to: String)`: the offset is `document.text.indexOf(from)`
(`check(offset >= 0)`); a `WriteCommandAction` calls `document.replaceString(offset, offset + from.length, to)`,
then `commitDocument`. TC 5's dumb-mode count reads
`(LuaTypesSnapshot.churnDependencyFor(e, frame) as ModificationTracker).modificationCount` in a read
action inside the dumb block, `frame` being `LuaTypeSourceRecorder.snapshotFrames[s1]`.

`insertInFunctionBody(file: PsiFile, text: String)`: in a read action, the offset is the
`textRange.startOffset` of the `LuaBlock` child (`PsiTreeUtil.getChildOfType`) of the last element
of `PsiTreeUtil.findChildrenOfAnyType(file, LuaFuncDecl::class.java, LuaLocalFuncDecl::class.java, LuaFuncDef::class.java)`;
then a `WriteCommandAction` inserts `text` there, then `commitDocument`. This is the sweep's
`insertBodyStatement` with the text as a parameter.

`LuaSourceChangeTrackerTest.testADegradedPendingFrameMovesTheCount_MAINT63_TC15` changes only its
construction line, to
`LuaSourceSetTracker(owner, LuaTrackedSources(sources, listOf(it), emptyList()), LuaLookupState(Long.MIN_VALUE))`.

### 2.7 `net.internetisalie.lunar.type.LuaIndexLookupPinnedTest` (new, test source)
Extends `TypeElevenDefinitionLibraryTestCase` (it needs `installDefinitionLibrary`, `psiFileOf`,
`snapshotOf(VirtualFile)` and `frameOf(LuaTypes)`), one method
`testAReplayedPinnedLookupIsRetakenOnce_MAINT69_TC12` for requirements TC 12, with a private
`append(file: PsiFile, text: String)` that inserts at `document.textLength` in a
`WriteCommandAction`, commits, then calls `IndexingTestUtil.waitUntilIndexesAreReady(project)`.

## 3. Algorithms

### 3.1 `LuaIndexLookups.answer(targetProject, lookupKey)`
1. `val scope = searchScopeOf(targetProject, lookupKey.scope)`: `ALL` →
   `GlobalSearchScope.allScope(targetProject)`, `PROJECT` → `GlobalSearchScope.projectScope(targetProject)`.
2. By `lookupKey.index`:
   - `GLOBAL_ASSIGNMENT`, `CATS_TYPE_NAME`, `MEMBER_FIELD`, `RECEIVER_MEMBER`:
     `containingFiles(<KEY>, lookupKey.key, scope)`, which returns
     `answerOf(FileBasedIndex.getInstance().getContainingFiles(id, key, scope).iterator())`.
   - `GLOBAL_DECLARATION`, `CLASS_NAME`, `ALIAS`:
     `stubFiles(<KEY>, lookupKey, targetProject)`, which returns
     `answerOf(StubIndex.getInstance().getContainingFilesIterator(indexKey, lookupKey.key, targetProject, searchScopeOf(targetProject, lookupKey.scope)))`.
3. `answerOf(files)`: drain `files` into a `MutableList<VirtualFile>`; `fingerprint` is the
   `hashCode()` of the sorted list of `fileIdOf(file)`; `urls` is `file.url` for each file, in
   iteration order. `fileIdOf(file) = (file as? VirtualFileWithId)?.id ?: file.url.hashCode()`.

The fingerprint covers only which files answer. What an answering file says is covered by its URL,
which §3.2 records: any change to that file's PSI moves its counter. Index values and stub ids are
therefore not hashed.

### 3.2 `LuaTypeSourceRecorder.reportLookup(targetProject, lookupKey)`
1. `val stack = openFrames.get()`; if `stack.isEmpty()`, return (no build or memoized resolution is
   recording, so nothing is queried).
2. `val tracker = LuaSourceChangeTracker.getInstance(targetProject)`.
3. `val epoch = tracker.currentEpoch() ?: return`. A snapshot built while an index is unavailable
   gets the dumb term (§3.4 step 1) and is rebuilt when the index returns, so its lookups are not
   needed.
4. `val answer = tracker.answerOf(lookupKey, epoch)`.
5. `stack.forEach { it.lookups.add(LuaIndexLookup(lookupKey, answer.fingerprint)) }`, then
   `report(answer.urls)` (the existing `LuaTypeSourceRecorder.report(sourceUrls)`).

Lookups recorded inside a `LuaTypeManagerImpl.recordInto` frame, and those of a stored snapshot
frame replayed by `reportWarmSnapshot`, reach later builds through `replay`, as their URLs do. Their
fingerprints were taken at an earlier epoch; §3.5 re-takes them.

**The answering-file URL counters are load-bearing for correctness.** The fingerprint sees only
which files answer; a change to what an answering file says (TC 9, TC 10, TC 11) reaches the reader
only through that file's URL counter. [[MAINT-67]], which works on the per-source channel, must keep
these counters.

### 3.3 Epoch and memoized answers
`currentEpoch()`:
1. If `DumbService.isDumb(targetProject)`, return `null`.
2. `try { return stampTotal.advance(indexStamps(), 0L) }`; on `IndexNotReadyException` or
   `ServiceNotReadyException`, return `null` (MAINT-63 risks Gap 2.4).

`advance` with `shared = 0` never decreases and strictly increases when any stamp changes
(MAINT-63 design §3.3, requirements TC 16 there). `getIndexModificationStamp` brings its index up
to date before answering (`FileBasedIndexEx.getIndexModificationStamp`, `FileBasedIndexEx.java:352-357`
in `intellij-community`), so an edit's index change is visible to the epoch read that follows it.

`answerOf(lookupKey, epoch)`:
1. `var memo = answerMemo.get()`.
2. If `memo.epoch != epoch`: `answerMemo.compareAndSet(memo, LuaAnswerMemo(epoch))`;
   `memo = answerMemo.get()`.
3. `memo.values[lookupKey]?.let { return it }`.
4. `val value = LuaIndexLookups.answer(targetProject, lookupKey)`; `memo.values[lookupKey] = value`;
   return `value`.

The memo holds one epoch's answers; each distinct key is queried once per epoch however many
snapshots recorded it. If step 2 loses a race to a newer epoch, step 3 reads that epoch's map: the
value is the index's answer now, which is the answer under any epoch at or after the caller's.

### 3.4 `lookupTerm(state, lookups)`
1. `val epoch = currentEpoch() ?: return state.drift() + DUMB_OFFSET`.
2. If `!state.needsCheck(epoch)`, return `state.drift()`.
3. `val moved = try { lookups.any { answerOf(it.key, epoch).fingerprint != it.fingerprint } }`, catching
   `IndexNotReadyException` and `ServiceNotReadyException` to `return state.drift() + DUMB_OFFSET`.
   `ProcessCanceledException` propagates.
4. Steps 1 to 3 run outside `state`'s monitor.
5. `return state.checked(epoch, moved)`: under the monitor, if `epoch > validatedEpoch`, then
   `if (moved) drift += 1` and `validatedEpoch = epoch`; return `drift`.

**Why the value is sound.** `drift` never decreases. A tracker's lookups were fingerprinted when
the query ran; between that read action and any later one, an index answer changes only together
with a stamp, which moves the epoch, so the next check after the change compares every lookup with
the index as it now is, and a changed answer adds one. Dumb mode and an unavailable index add
`DUMB_OFFSET`, which no smart-mode value reaches, so entering and leaving that state moves the count
exactly as MAINT-63's dumb value did (its Decision 2.2).

### 3.5 `trackerFor(psiFile, frame)`, last statement
1. `val epoch = currentEpoch()`.
2. `val lookups = if (epoch == null) frame.lookups.toList() else currentAnswers(frame.lookups, epoch, sources)`,
   where `currentAnswers` maps each lookup to
   `answerOf(lookup.key, epoch).let { sources.addAll(it.urls); LuaIndexLookup(lookup.key, it.fingerprint) }`.
   `sources` is the `HashSet` `trackerFor` already builds.
3. `return LuaSourceSetTracker(this, LuaTrackedSources(sources, frame.pendingFrames.toList(), lookups), LuaLookupState(epoch ?: Long.MIN_VALUE))`.

**Why the start is sound.** Step 2 re-takes every lookup the tracker holds, whether the build made
it or replayed it, through `answerOf` in the build's own read action, at the epoch the tracker starts
from. A replayed lookup can carry an old fingerprint: a pinned library snapshot's frame is never
re-checked (its dependency is `LuaLibraryProvenance.generationTracker()`, `LuaTypes.kt:439-440`), so
copying its fingerprint would leave a reader that differs from the index at every later epoch move
and rebuild it each time (requirements TC 12). The `currentEpoch()` call of step 1 brings the stamped
indexes up to date (`FileBasedIndexEx.java:352-357`), and no write runs inside a read action, so
every re-taken fingerprint and every added URL is the answer at that epoch; §3.4's argument then
holds for every lookup the reader holds. A lookup the build made itself cannot be re-taken against a
newer index state than the build used: `trackerFor` runs inside the `getCachedValue` provider, in the
build's read action (`LuaTypes.kt:339-343`, reaching `trackerFor` at `:442`), and each
`reportLookup`'s `currentEpoch()` brought the stamped indexes up to date before its query
(`FileBasedIndexEx.java:352-357`), so the epoch at tracker start is the build's recorded epoch and the
re-take is a memo hit. The memo makes every re-take one query per key per epoch. A frame built in dumb mode keeps its lookups as recorded
and starts at `Long.MIN_VALUE`, so its first smart check compares them.

### 3.6 `LuaSourceSetTracker.getModificationCount()`
1. `val live = HashSet(tracked.urls)`; `val liveLookups = HashSet(tracked.lookups)`.
2. `val degraded = collectPending(live, liveLookups)`: MAINT-63 design §3.3's walk over
   `tracked.pending`, which also adds each visited frame's `lookups` to `liveLookups`.
3. `val fallback = if (degraded) owner.psiModificationCount() else 0L`.
4. Return `live.sumOf { owner.countOf(it) } + owner.structureCount() + owner.lookupTerm(lookupState, liveLookups) + fallback`.

### 3.7 `LuaNameReference.lookupKeys()`
Mirrors `resolveByText`'s phase order, all keys in `LuaLookupScope.ALL`:
1. `val element = myElement ?: return emptyList()`.
2. If `lexicalTargetOf(element) != null`, return `emptyList()` (`resolveByText` returns before any
   index query).
3. `val qualified = getQualifiedName(element)`; if non-null, return
   `[GLOBAL_DECLARATION(qualified), MEMBER_FIELD(qualified)]`.
4. If `namesATableKey(element)`, return `emptyList()`.
5. Return `[GLOBAL_DECLARATION(name)]`, plus `GLOBAL_ASSIGNMENT(name)` when
   `!isBareWriteTarget(element)`.

`resolveByText`'s `queryFiles` (`LuaFileBindingsIndex`) is not keyed: it reads only the platform
package files and the files this one `require`s (risks Risk 1.2).

## 4. External Data & Parsing
None. Every value is read from this plugin's own indexes through platform APIs.

## 5. Data Flow

### Example 1: an edit inside a function body (requirements TC 1)
`u.lua` gains `local _ = 0; ` in a function body. The preprocessor bumps `u.lua`'s counter. The
`Stubs` stamp moves, so the epoch moves. Reader `r.lua` recorded `GLOBAL_ASSIGNMENT(PROJECT, "G69")`;
its next check re-fingerprints that key (once for every tracker, through the memo), finds the same
containing files, and returns the same count. `r.lua` is kept.

### Example 2: a global declared later (MAINT-63 TC 3)
`b2.lua` recorded `GLOBAL_ASSIGNMENT(PROJECT, "GLOBAL_M63")` and `(ALL, …)` with the hash of an
empty list. `c2.lua` gains `GLOBAL_M63 = 'str'`; the epoch moves, the key's containing files now
hold `c2.lua`, the fingerprint differs, drift goes to 1, and `b2.lua` is rebuilt.

## 6. Edge Cases
- **A query served from a cache recorded no lookup.** Every recorded site sits inside a
  `LuaTypeManagerImpl` memo (`recordInto`), whose frame carries the lookups to later builds; the one
  site behind `ResolveCache` records at its caller (§2.4).
- **Index state changes without a PSI event** (an external change to a file with no loaded PSI):
  the stamp moves, so the next check compares fingerprints; the memoized type-manager answers it
  would replay depend on `MODIFICATION_COUNT`, as today (risks Risk 1.3).
- **Pending frames** add their lookups as they record them; a lookup added after the tracker's
  last check is compared at the next epoch move, like any other.
- **A fingerprint collision** (two different answers with one hash) keeps a stale snapshot; the
  list `hashCode` over sorted file ids makes it as likely as any 32-bit collision (risks Risk 1.4).
- **A lookup replayed from a pinned frame** is re-taken by §3.5, so the reader rebuilds once when
  its answer changes and not again (requirements TC 12).
- **Library snapshots pin less.** `isPinnable` (`LuaTypes.kt:404-417`) refuses a frame that holds
  any URL outside a provisioned library, and §3.2 step 5 records every answering file's URL, so a
  library build whose lookup a project file also answers (a project file that declares the same
  `@class`, or assigns the same global) takes the unpinned branch. Accepted: that snapshot does
  depend on the project file. Measured: risks DR-08.

## 7. Integration Points
No `plugin.xml` change: `LuaSourceChangeTracker` stays the `projectService` and
`LuaSourceChangePreprocessor` stays the `psi.treeChangePreprocessor` MAINT-63 registered. No index,
settings or `build.gradle.kts` change; no index version bump (no indexer changes).

## 8. Requirement Coverage

| Requirement | Priority | Implemented by (section) |
|-------------|----------|--------------------------|
| MAINT-69-01 | M | §2.3, §3.3, §3.4, §3.6 |
| MAINT-69-02 | M | §2.1, §2.2, §2.4, §2.5, §3.1, §3.2, §3.5, §3.7, §6 |
| MAINT-69-03 | M | §3 as a whole; risks DR-03 |
| MAINT-69-04 | S | §3.3 memo; risks DR-02 |

## 9. Alternatives Considered
- **Diff the edited file's index data at edit time** and advance per-key counters. Needs each
  file's data from before the edit; the stub-derived indexes' per-file data is only reachable
  through `SerializedStubTree`, which is `@ApiStatus.Internal`, and a file never read before its
  edit has no prior state, so the first edit of every file would fall back to a global tick.
  Fingerprinting at check time needs neither.
- **Keep the stamps, drop only `Stubs`.** It removes the fan-out of an edit that adds only a
  local, not of one that adds a declaration: MAINT-63 DR-12's `decl` edit (an appended global
  function) ticked `lunar.global.assignment` as well as `Stubs`, which would still make every
  snapshot stale.
- **Record keys inside `LuaNameReference.resolveByText`.** Misses `ResolveCache` hits (§2.4).
- **Record only the files a consumer reads.** Each consumer of an answer would have to report what
  it reads, and one that reads nothing still depends on the answer: `LuaNameReference.resolveByText`
  loads every answering declaration and `resolve()` returns null unless exactly one survives, so
  deleting one of two declarations changes the result through a file no consumer reported (risks
  DR-07). Recording at §2.4's choke point needs no per-consumer rule.

## 10. Open Questions
_None. Deferred items are tracked in [risks-and-gaps.md](risks-and-gaps.md)._
