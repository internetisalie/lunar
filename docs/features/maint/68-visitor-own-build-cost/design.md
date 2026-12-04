---
id: "MAINT-68-DESIGN"
title: "Technical Design"
type: "design"
parent_id: "MAINT-68"
folders:
  - "[[features/maint/68-visitor-own-build-cost/requirements|requirements]]"
---

# Technical Design: MAINT-68 — Per-File Declaration Scan

## 1. Architecture Overview

### Current State
`LuaTypeManagerImpl.resolveType` caches each class in `typeCache`, which depends on
`PsiModificationTracker` (`LuaTypeManagerImpl.kt:61`), so every edit anywhere empties it. The next
build re-materializes every class it meets. Each materialization walks the whole PSI of every file
that declares the class:

- `materializeUnhostedClass` → `catsClassTags` (`LuaTypeManagerImpl.kt:544`) runs
  `PsiTreeUtil.findChildrenOfType(file, LuaCatsClassTag::class.java)` and filters by
  `LuaCatsDeclarations.classHeadName` (`LuaCatsDeclarations.kt:191`).
- `materializeClass` and `materializeUnhostedClass` → `LuaImplicitFields.collect`
  (`LuaImplicitFields.kt:86`) runs `findChildrenOfType(file, LuaAssignmentStatement::class.java)`
  over every file whose AST is loaded or whose index marks an assignment to the receivers.

A file declaring N classes is therefore walked N times per walk kind after every edit. Risks DR-01
measures these two walks as the largest bucket of post-edit visit time.

### Prior Art in This Repo
- `LuaDeclarationSite.fileScopeLocalNames` (`LuaDeclarationSite.kt:151`): a per-file
  `CachedValuesManager.getCachedValue(file) { Result.create(…, file) }`. This design uses the same
  pattern and dependency. It is not extended, because it caches a different fact.
- `LuaImplicitFields.collect` and `LuaTypeManagerImpl.catsClassTags`: their walks are **replaced**
  by reads of the memo. `LuaImplicitFields.mayAssignMembers` (BUG-438's guard) is **kept** and still
  runs before the memo is read, so an unloaded file whose index has no assignment mark is still not
  parsed.
- Other whole-file `LuaCatsClassTag` walks (`LuaCatsTypeDeclarations.kt:182`,
  `LuaCatsTypeNavigation.kt:47`, `LuaDocumentationTargetProvider.kt:287`,
  `LuaCatsDocumentationRenderer.kt:673`) are editor-feature paths and are left unchanged.
- `LuaCatsTypeNameIndex` answers which files declare a name. It is still how `catsClassTags` finds
  candidate files. The memo only replaces the walk inside each file.

### Target State
A new `LuaFileDeclarationScan` holds two `CachedValue`s per `PsiFile`, each computed on first use
and dependent on that file only. `catsClassTags` reads `classTags(file)[name]`; `collect` reads
`fieldWrites(file)` for the receivers and `self` and merges the groups in document order. After an
edit to file A, materializing a class declared in file B reads B's memo without walking B.

## 2. Core Components

### 2.1 `net.internetisalie.lunar.lang.psi.types.LuaFileDeclarationScan` (new)
- **Responsibility**: one walk per file version for `---@class` tags and for `base.field = …` writes.
- **Threading**: called inside the caller's read action. `CachedValuesManager` handles a concurrent
  compute; both scans are deterministic, so a lost race returns an equal value.
- **Collaborators**: `CachedValuesManager.getCachedValue(PsiElement, Key, CachedValueProvider)`,
  `PsiTreeUtil.findChildrenOfType`, `LuaCatsDeclarations.classHeadName`, `LuaAssignmentStatement`,
  `LuaVar`, `LuaExpr`, `LuaCatsClassTag`.
- **Key API**:
  ```kotlin
  internal object LuaFileDeclarationScan {
      class FieldWrite(val order: Int, val base: String, val field: String, val luaVar: LuaVar, val rhs: LuaExpr?)
      private val CLASS_TAGS: Key<CachedValue<Map<String, List<LuaCatsClassTag>>>> // "lunar.fileClassTags"
      private val FIELD_WRITES: Key<CachedValue<Map<String, List<FieldWrite>>>>    // "lunar.fileFieldWrites"
      @VisibleForTesting internal val classTagComputes: AtomicInteger   // AtomicInteger()
      @VisibleForTesting internal val fieldWriteComputes: AtomicInteger // AtomicInteger()
      fun classTags(file: PsiFile): Map<String, List<LuaCatsClassTag>>
      fun fieldWrites(file: PsiFile): Map<String, List<FieldWrite>>
  }
  ```
  `classTagComputes` and `fieldWriteComputes` (`java.util.concurrent.atomic.AtomicInteger`,
  `org.jetbrains.annotations.VisibleForTesting`) count runs of each compute lambda (§3.1 step 0,
  §3.2 step 0). Only TC 10 reads them; it is what proves the callers go through the memo.
  The keys are `private`: the tests read the memo through `classTags` and `fieldWrites`, and the
  retention probe of implementation plan Phase 2 edits this file's compute lambdas, so neither needs
  them. `singleFieldSuffixName(luaVar: LuaVar): String?` moves here from `LuaImplicitFields`
  unchanged, as a `private` function.
  `FieldWrite` is the carrier class that engineering contract's PARAMETER CAP prescribes for more
  than three values. Its five-parameter constructor is called once, in §3.2 step 2; no function takes
  more than three arguments.

### 2.2 `net.internetisalie.lunar.lang.psi.types.LuaImplicitFields.collect` (edited)
- **Responsibility** unchanged. The loop body becomes §3.3. `collectFromAssignment`, `fieldNameFor`
  and `singleFieldSuffixName` are deleted. `mayAssignMembers`, `isInClassMethod` and
  `lightInferType` stay. The KDoc of `mayAssignMembers` keeps its BUG-438 text, except the sentence
  that links the deleted `fieldNameFor`: `` `SELF` joins the receiver set because rule two of
  [fieldNameFor] collects `self.field = …` `` becomes `` `SELF` joins the receiver set because
  `collect` accepts a `self.field = …` write `` (the rest of that sentence, "inside a method of the
  class, …", is kept).
- **Imports**: `net.internetisalie.lunar.lang.psi.LuaAssignmentStatement` becomes unused and is
  removed. `PsiTreeUtil`, `LuaVar` and `LuaExpr` stay in use (`isInClassMethod`, `lightInferType`).

### 2.3 `net.internetisalie.lunar.lang.psi.types.LuaTypeManagerImpl.catsClassTags` (edited)
The two lines `.flatMap { PsiTreeUtil.findChildrenOfType(it, LuaCatsClassTag::class.java) }` and
`.filter { LuaCatsDeclarations.classHeadName(it) == name }` become
`.flatMap { LuaFileDeclarationScan.classTags(it)[name].orEmpty() }`. The `record(...)` call and the
index query before them do not change.

### 2.4 `net.internetisalie.lunar.lang.types.LuaFileDeclarationScanTest` (new, test)
A `BasePlatformTestCase` (JUnit4 runner, as `LuaImplicitFieldsTest`) holding TC 1, TC 2, TC 4 and
TC 10. TC 10 calls `IdempotenceChecker.disableRandomChecksUntil(testRootDisposable)` first: in
unit-test mode the platform re-runs a cached computation about once in 1 000 reads to check it, and
that re-run would increment the counters.

## 3. Algorithms

### 3.1 `classTags(file)`
0. Inside the compute lambda, first: `classTagComputes.incrementAndGet()`.
1. `PsiTreeUtil.findChildrenOfType(file, LuaCatsClassTag::class.java)`: document order.
2. `groupBy { LuaCatsDeclarations.classHeadName(it) }`. `groupBy` keeps each group in encounter
   order, so a reopened class lists its tags in document order, as the old filter did.
3. Cache with `CachedValueProvider.Result.create(map, file)`.

### 3.2 `fieldWrites(file)`
0. Inside the compute lambda, first: `fieldWriteComputes.incrementAndGet()`.
1. `order = 0`; `writes = []`.
2. For each `assignment` in `findChildrenOfType(file, LuaAssignmentStatement::class.java)`, with
   `exprs = assignment.exprList.exprList`, for each `(index, luaVar)` of
   `assignment.varList.varList`:
   - `field = singleFieldSuffixName(luaVar)`, else skip;
   - `base = luaVar.nameRef?.text`, else skip;
   - append `FieldWrite(order++, base, field, luaVar, exprs.getOrNull(index))`.
3. Return `writes.groupBy { it.base }`; cache with `Result.create(map, file)`.

No receiver is known here. That is why the memo keys on the base name, and why `self` writes are kept
without checking their enclosing function.

### 3.3 `collect(receivers, files, into)`
For each `file` in `files`, in order:
1. If `!mayAssignMembers(receivers, file)`, continue.
2. `byBase = LuaFileDeclarationScan.fieldWrites(file)`.
3. `candidates = (receivers + SELF).flatMap { byBase[it].orEmpty() }.sortedBy { it.order }`. The
   sort restores document order across groups. Without it a receiver group would precede an earlier
   `self` write (mutation 4).
4. For each `write`: `accepted = write.base in receivers || isInClassMethod(receivers, write.luaVar)`.
   Skip if not accepted or if `into.containsKey(write.field)`. Otherwise
   `into[write.field] = LuaTypeMember(write.field, lightInferType(write.rhs), sourceElement = write.luaVar)`.

This is the old rule: a base in `receivers` is taken first, a `self` base only inside a method of the
class, the first write of a field wins, and an existing (`@field`) member is never overwritten.

### 3.4 Invalidation
Both memos depend on the `PsiFile` alone. The platform moves a `PsiFile` dependency when that file's
PSI changes. That makes the memo correct: it is a function of the file's own PSI. A project-wide
tracker would invalidate it on every edit, which is the cost this item removes (risks DR-04 executes
both halves).

## 4. External Data & Parsing
None. The feature reads only PSI.

## 5. Data Flow

### Example 1: an edit, then a rebuild that meets a library class
1. The user edits `a.lua`. `PsiModificationTracker` moves, so `typeCache` is emptied, and `a.lua`'s
   snapshot is rebuilt.
2. The rebuild of `a.lua` resolves a class `Lib` declared by a bare `---@class Lib` in an unchanged
   library file `lib.lua`.
3. `catsClassTags` finds `lib.lua` through `LuaCatsTypeNameIndex` and reads
   `classTags(lib.lua)["Lib"]`. The memo is still valid, because `lib.lua` did not change, so nothing
   is walked. `collect` reads `fieldWrites(lib.lua)` the same way.

### Example 2: the first materialization in a session
Same as today, except the walk result is stored. Every later class of the same file reads it.

## 6. Edge Cases
- **`self` in `receivers`**: `receivers + SELF` is a set, so the `self` group is read once, and
  `base in receivers` accepts it without the method check, as `fieldNameFor` did.
- **Several targets in one assignment** (`A.x, A.y = 1, 2`): each gets its own `order` in
  left-to-right order, and `rhs` is `exprs.getOrNull(index)` as before.
- **The file being edited**: its AST is loaded, so `mayAssignMembers` lets it through, and the memo
  is recomputed once after each edit to it.
- **An unloaded file with no index mark**: skipped before the memo is read (BUG-438 guard). The memo
  is never computed for it, so it does not load the AST.
- **Invalid PSI**: the memo depends on its file, so it cannot outlive a change to that file. It holds
  no PSI of another file.

## 7. Integration Points
No `plugin.xml` registration, service or index changes. The memo is user data of the `PsiFile`
under the two keys of §2.1.

## 8. Requirement Coverage

| Requirement | Priority | Implemented by (section) |
|-------------|----------|--------------------------|
| MAINT-68-01 | M | §2.1, §3.1, §3.2, §3.4 |
| MAINT-68-02 | M | §2.2, §2.3, §3.1, §3.3 |
| MAINT-68-03 | M | §3.3, §3.4 |
| MAINT-68-04 | M | §2.1–§2.3 (measured: risks DR-07) |
| MAINT-68-05 | M | §2.1–§2.3 (measured: risks DR-03) |
| MAINT-68-06 | M | §2.1, §3.4 (measured: risks DR-06) |

## 9. Alternatives Considered
- **One memo for both walks** (prototype v1a, risks DR-02): one sweep, no worse, but a class-tag
  lookup then paid the assignment walk too. Two memos let each caller pay only for its own walk.
- **Finer invalidation of `typeCache`** by re-verifying each cached answer: the shape MAINT-71
  measured as worse than the base (MAINT-71 risks DR-04). Not repeated.
- **Indexing implicit fields and class members in a stub or file-based index**: it would remove the
  walk on cold builds too. But it changes the stub format, needs re-indexing, and duplicates
  `LuaReceiverMemberIndex`. Out of proportion to the measured share.
- **Storing offsets or `SmartPsiElementPointer`s instead of PSI** to avoid pinning ASTs: it adds
  work per element on every read, for a retention that DR-06 measures as bounded.

## 10. Open Questions
_None._
