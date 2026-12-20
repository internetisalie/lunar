---
id: "TYPE-25-DESIGN"
title: "Technical Design"
type: "design"
parent_id: "TYPE-25"
folders:
  - "[[features/type/25-index-link-engine/requirements|requirements]]"
---

# Technical Design: TYPE-25 — Index-Then-Link Type Engine

This is the architecture that stories TYPE-25-01 to TYPE-25-06 of the [implementation plan](implementation-plan.md)
implement. Each story's detailed plan states per-file tasks, test fixtures and mutations. This document fixes the shapes, the
algorithms and the contracts between them, so that no story makes an architectural decision.

## 1. Architecture Overview

### Current State
A file's type snapshot is `LuaTypesSnapshot.forFile(file)`: a `CachedValue` holding the result of
`LuaTypesVisitor.buildSnapshot(file)`, which runs the visitor and `checkTypes()` over the file. The
visitor reads other files through the doors below, and each door builds the other file's snapshot from
inside the current build:

| Door | Reads another file by |
|---|---|
| `LuaTypeManagerImpl.resolveModule` → `getModuleType` | `forFile(module).getFileReturnType()`, unless the module's stub has `exportedTypeString` |
| `LuaTypeManagerImpl.resolveGlobal` → `typeOfGlobalIn` → `globalTypeIn` | `forFile(owner).getGlobalType(name)` |
| `LuaExpectedCallbackResolver.functionTypeOf` | `forFile(declFile).getValueType(decl)` |
| `LuaTypeManagerImpl.resolveType` → `materializeClass`, `materializeUnhostedClass` | stubs, `LuaCatsTypeNameIndex`, `LuaFileDeclarationScan` and `LuaImplicitFields`; no snapshot |

These consumers read another file's snapshot directly: `LuaMemberResolution.requiredModuleType`,
`LuaMethodChainInlayHintProvider.inferredReturnNames`, and `LuaParameterInlayHintsProvider`'s method and
standard-call paths.

Inside a `require` cycle the nested build meets the outer file under construction and gets its partial
snapshot (`LuaTypesVisitor.inProgressSnapshot`). The answer then depends on which file was read first
(DR-01 controls; MAINT-65 DR-06). Invalidation follows every source a nested build touched
(`LuaTypeSourceRecorder`, `LuaSourceChangeTracker`), so an edit rebuilds readers whether or not what they
read changed (MAINT-67 DR-02). Patches to this shape failed: MAINT-65 DR-03, [[MAINT-66]] and
[[MAINT-71]].

### Prior Art in This Repo
| Component | Disposition |
|---|---|
| `LuaTypesVisitor`, `LuaTypeGraph`, `checkTypes` | **kept**: the per-file checker. Its cross-file reads go through the doors, which change |
| `LuaTypeManager` interface and its doors | **kept as the seam**. Under the switch the doors answer from linked exports (§3.7) |
| `LuaTypesVisitor`'s `getAllCatsComments`, `statementCats` and `enclosingStatementCats` (`LuaTypesVisitor.kt:311-387`), and its per-site lookups at `:1319` and `:1611-1613` | **extracted** unchanged into `LuaCatsHosting` (package `lang.psi.types`), which the engine and `LuaSummarizer` both call, so a comment attaches to the same element in both (§3.2) |
| `LuaExpectedCallbackResolver.functionTypeOf` | **extended**: a declaration in another file is answered by `LuaLinkedTypes.declarationType` |
| `LuaCatsTypeNameIndex`, `LuaClassNameIndex`, `LuaAliasIndex`, `LuaGlobalAssignmentIndex` | **kept** for navigation, completion and docs. The linker does not read them: an owner must be exactly a file whose summary declares the name (§3.4), and these indexes define owners differently. `LuaGlobalAssignmentIndex` keeps top-level bare writes only (`LuaGlobalAssignmentIndex.kt`, `Indexer.map`), where rule I2 records a global write anywhere; neither index sees a rule-I5 method part of a class with no `@class` tag |
| `LuaSourceChangePreprocessor` → `LuaSourceChangeTracker.fileChanged` / `structureChanged` / `countOf` / `structureCount`, plus a new `counts(): Map<String, Long>` and a new `totalCount(): Long` | **reused** as the linker's dirty signal (§3.5). The rest of `LuaSourceChangeTracker` is deleted (§4.4) |
| `LuaSnapshotBuildMeter.sink` | **mirrored** by `LuaLinkMeter.sink` and `relinkSink`, the test observables for links and relinks |
| `LuaCatsDeclarations` (`classHeadName`, `parentTypeNames`, `fieldMembers`, `classTypeParameterNames`) | **reused** by the summarizer, so tag meaning is defined once |
| `TypeParser.parse` | **mirrored, not reused**: it builds `LuaType`s bound to a context `PsiElement`, which an index entry cannot hold. `LuaSummaryTypeReader` reads the same `LuaCatsType` PSI into symbolic types |
| `resolveModuleCandidates` (`lang/path/LuaModuleFileResolver.kt`) | **reused** for module names at link time |
| `LuaTypes.tableToLuaType`'s placeholder-and-visited pattern | **mirrored** by `LuaLinkedTypeConverter` for cyclic values |
| DR-01 and DR-02's throwaway `SummaryLink.kt` | **replaced**. Its index rules carry over as §3.2. Its depth-bounded materialisation does not |

### Target State
Three stages, each with one owner:

1. **Index.** `LuaSummaryIndex`, a `FileBasedIndex`, stores one `LuaFileSummary` per Lua file, plus
   owner keys for the names the file declares. The summarizer reads one file's PSI and resolves
   nothing outside it. Cross-file parts are named holes.
2. **Link.** `LuaLinkService`, a project service, resolves holes across summaries. It links the
   strongly connected components of a project-wide file graph in dependency order, each from scratch
   to a fixpoint in one canonical order. It relinks only what an edit changed, and stops at the first
   unchanged result.
3. **Check.** `LuaTypesVisitor` builds one file's snapshot as today. Its doors answer from linked
   exports, and no build ever builds another file's snapshot.

A registry switch selects the engine at runtime until cutover (TYPE-25-06), which turns the linked
engine on and then deletes the recursive cross-file machinery.

## 2. Core Components
All new code is in `net.internetisalie.lunar.lang.psi.types.link`, except the index class, which is in
`net.internetisalie.lunar.lang.indexing` beside the other indexes.

| Class | Kind | Key signatures | Story |
|---|---|---|---|
| `LuaSymType` | sealed class | variants in §3.1 | TYPE-25-01 |
| `LuaSymTable`, `LuaSymFunction`, `LuaSummaryPatch`, `LuaSummaryLocations`, `LuaFileSummary` | plain classes (a data class over identity-equal terms would compare by identity anyway); `LuaSymParam` is a data class | §3.1 | TYPE-25-01 |
| `LuaDeclPaths` | internal object | `fun declarationsOf(file: LuaFile): List<Pair<String, PsiElement>>`; `fun pathOf(decl: PsiElement): String?`; `fun find(file: LuaFile, path: String): PsiElement?` (§3.1) | TYPE-25-01 |
| `LuaSummarizer` | internal class, one per file | `fun summarize(file: LuaFile): LuaFileSummary` | TYPE-25-01 |
| `LuaSummaryTypeReader` | internal object | `fun read(type: LuaCatsType, scope: LuaSummaryTypeScope): LuaSymType` | TYPE-25-01 |
| `LuaSummaryEntry` | sealed class: `Summary(summary: LuaFileSummary)`, `object Owner` | the index's value type | TYPE-25-01 |
| `LuaFileSummaryExternalizer` | `DataExternalizer<LuaSummaryEntry>` | `save`, `read`; `fun digestOf(summary: LuaFileSummary): ByteArray` (§3.1 format) | TYPE-25-01 |
| `net.internetisalie.lunar.lang.indexing.LuaSummaryIndex` | `FileBasedIndexExtension<String, LuaSummaryEntry>` | `getName()` = `lunar.type.summary`; `getVersion()`; `getIndexer()` emitting the keys of §3.4; `getKeyDescriptor()` = `EnumeratorStringDescriptor.INSTANCE`; `dependsOnFileContent()` = true; input filter `DefaultFileTypeSpecificInputFilter(LuaFileType)` | TYPE-25-01 |
| `LuaSummaries` | internal object | `fun of(file: VirtualFile, project: Project): LuaFileSummary?`; `fun owners(key: String, project: Project): List<VirtualFile>`; `fun keysOf(file: VirtualFile, project: Project): Set<String>` | TYPE-25-01 |
| `LuaLinkAtom`, `LuaLinkValue` | sealed class; value class over a sorted atom set | §3.3 | TYPE-25-02 |
| `LuaNodeRef` | data class `(fileId: Int, kind: NodeKind, local: Int)` | — | TYPE-25-02 |
| `LuaLinkGraph` | immutable class | `fun sccOf(fileId: Int): Int`; `fun dependents(scc: Int): IntArray` | TYPE-25-02 |
| `LuaSccLinker` | internal class, one per SCC link | `fun link(scc: LuaLinkScc, inputs: LuaLinkInputs): LuaLinkedScc` | TYPE-25-02 |
| `LuaLinkState`, `LuaLinkFileState` | immutable classes | §3.5 State; `fun empty(): LuaLinkState`, a state with a new `LuaLinkNames` | TYPE-25-04 |
| `LuaLinkKeys`, `LuaLinkKeyOrder`, `LuaLinkNames` | internal object; `Comparator<Long>`; internal class, one per state until a drop | `fun cell(kind: LuaLinkCellKind, fileId: Int, index: Int): Long`; `fun entry(kind: LuaLinkEntryKind, fileId: Int, index: Int): Long`; `fun id(name: String): Int`; `fun name(id: Int): String` (§3.5 Keys) | TYPE-25-04 |
| `LuaLinkReadRecorder` | internal class, one per link or relink | `fun begin()`; `fun end(): LongArray` (§3.5 Recorded reads) | TYPE-25-04 |
| `LuaRelinker`, `LuaLinkShows` | internal classes; `LuaLinkShows(fileId: Int, summary: LuaFileSummary, names: LuaLinkNames)` | `fun relink(seeds: LuaRelinkSeeds): LuaRelinkOutcome`; `LuaLinkShows`' `structs`, `patchKeys`, `declarations`, `classes`, `aliases`, `globals` and `definitions` (§3.5) | TYPE-25-04 |
| `LuaLinkReadOut`, `LuaLinkTermText`, `LuaLinkRanking` | internal objects | `fun of(value: LuaLinkValue): LuaLinkValue` (§3.3 Read-out absorption); `fun of(term: LuaSymType, holeIds: IntArray, entryOf: (LuaSymType) -> Int?): String` (§3.5 Hole keys); `fun of(closure: Collection<Long>, readsOf: (Long) -> LongArray?, order: Comparator<Long>): LuaLinkRanks` (§3.5 Ranks) | TYPE-25-04 |
| `LuaLinkChanges`, `LuaLinkStateBuilder`, `LuaLinkWatching` | internal classes, one per attempt | `fun seeds(): LuaRelinkSeeds?` (§3.5 steps 2 and 3); `fun build(generation: Long): LuaLinkState`; `fun watch(key: LuaExportKey): LuaLinkWatch` and `fun rewatch(outcome: LuaRelinkOutcome, seeds: LuaRelinkSeeds)` (§3.5 Watches) | TYPE-25-04 |
| `LuaLinkMeter` | internal object | `@Volatile var sink: ((IntArray) -> Unit)?`, called with an SCC's file ids each time that SCC is linked; `@Volatile var relinkSink: ((LuaRelinkReport) -> Unit)?`, called after each publish that went past §3.5 step 1 | TYPE-25-02, TYPE-25-04 |
| `LuaLinkService` | project service | `fun export(file: VirtualFile): LuaLinkValue?`; `fun global(name: String): LuaLinkValue?`; `fun linkedClass(name: String): LuaLinkedClass?`; `fun declaration(file: VirtualFile, path: String): LuaLinkValue?`; `fun refresh(): Long` (the published generation); `fun readTracker(keys: Set<LuaExportKey>, generation: Long): ModificationTracker`; `internal fun converted(key: LuaExportKey, convert: (Any, LuaLinkReader) -> Any?): Any?` and `internal fun moduleFile(name: String): VirtualFile?` (§3.7); `@TestOnly fun linkedFileIds(): IntArray` | TYPE-25-02, TYPE-25-04, TYPE-25-05 |
| `LuaCallArgs`, `LuaBindCallee` | internal classes `(file: LuaLinkFile?, env: LuaGenericEnv, leading: List<LuaLinkValue>, terms: List<LuaSymType>)` with `withLeading(value)` and `NONE`, a call's self-inclusive arguments; `(file: LuaLinkFile, function: LuaSymFunction)`, a called function | read by R5 (§3.3 R4, Receiver alignment) | TYPE-25-03 |
| `LuaHoleKey` | internal data class `(fileId: Int, term: LuaSymType, envKey: String)`, `term` compared by identity | the key of a recorded re-evaluation (§3.3 Cells) | TYPE-25-03 |
| `LuaGenericBinder`, `LuaBindArg`, `LuaBindResult` | internal class, one per `LuaLinkEval` (it reads a table argument's members and calls a function argument); data class `(value: LuaLinkValue, literal: String?)`; class `(bound: Map<String, LuaLinkValue>, pending: Set<String>)` | `fun bind(callee: LuaBindCallee, args: LuaCallArgs): LuaBindResult`; `fun mentioned(file: LuaLinkFile, term: LuaSymType): Set<String>`; `fun mentionedByValue(file: LuaLinkFile, term: LuaSymType): Set<String>` (§3.3 R5) | TYPE-25-03 |
| `LuaExportKey` | sealed class: `Module(fileId)`, `Global(name)`, `Class(name)`, `Declaration(fileId, path: String)` | — | TYPE-25-04 |
| `LuaLinkReadTracker` | `ModificationTracker` | `getModificationCount()` (§3.5) | TYPE-25-04 |
| `LuaLinkedTypeConverter` | internal class `(reader: LuaLinkReader, context: PsiElement)`, one per door call | `fun toLuaType(value: LuaLinkValue): LuaType`; `fun toClassType(linked: LuaLinkedClass): LuaType` (§3.7 Conversion) | TYPE-25-05 |
| `LuaLinkedTypes` | object | `fun moduleType(name: String, context: PsiElement): LuaType`; `fun globalType(name: String, context: PsiElement): LuaType?`; `fun classType(name: String, context: PsiElement): LuaType?`; `fun declarationType(decl: PsiElement): LuaType?` | TYPE-25-05 |
| `LuaLinkedSnapshots`, `LuaCrossFileTypes` | internal object; object | `fun result(psiFile: PsiFile): CachedValueProvider.Result<LuaTypes>`; `fun valueTypeOf(decl: PsiElement, from: PsiFile): LuaType?` | TYPE-25-05 |
| `LuaTypeEngineSwitch` | object | `const val KEY = "lunar.types.linkedEngine"`; `fun isLinked(): Boolean` (§4.1) | TYPE-25-05 |

TYPE-25-01's internal helpers (`LuaCanonicalForm`, `LuaRawSummary` with its raw nodes, and the
summarizer's statement and expression halves) are defined in its detailed plan.

Fields-only holders seen only in these signatures (`LuaSummaryTypeScope`, `NodeKind`, `LuaLinkScc`,
`LuaLinkInputs`, `LuaLinkedScc`, `LuaLinkedClass`, `LuaLinkedClassShape`, `LuaLinkedGenerics`, `LuaLinkMapped`, `LuaDeclTable`, `LuaLinkPass`, `LuaSettle`, `LuaLinkEntryKind`, `LuaLinkWatch`, `LuaRelinkSeeds`,
`LuaRelinkOutcome`, `LuaRelinkReport`, `LuaRelinkKind`, `LuaDropCause`, `LuaHoleMemo`, `LuaModuleMemo`, `LuaOwnersMemo`, `LuaLinkLookups`, `LuaLinkSemantics`) are defined by the owning story's detailed plan.

Apart from `LuaLinkService`, which is constructed with its `Project` as `LuaSourceChangeTracker` is, no
class holds a `Project`, `PsiFile` or `VirtualFile` in a field that outlives a call. Files are
identified by `FileBasedIndex.getFileId(file)` (an `Int`) and resolved back with
`VirtualFileManager.getInstance().findFileById(id)` at use.

## 3. Algorithms

### 3.1 The summary model
A summary is a flat file-local graph. Tables, functions and variables are numbered in the file
(`local` ids from 0), and every reference between them is by id, so a recursive value is a cycle of
ids, not an infinite tree. Terms are a DAG: one `LuaSymType` object may be the child of several
parents, and the summarizer never copies a subterm to reuse it. A summary holds no source offset in any
part its digest covers.

`LuaSymType` variants:

| Variant | Meaning |
|---|---|
| `Prim(kind)` | `nil`, `boolean`, `number`, `integer`, `string`, `any`, or an opaque `table` / `function`. A numeric literal is `Prim(number)`; `integer` comes only from a declared type |
| `Str(value)` | a string literal passed as a call argument; evaluates as `Prim(string)` except in R5's capture. Every other string literal is `Prim(string)` |
| `Unknown(reason)` | one of `dynamic-require`, `dynamic-index`, `loop-var`, `parameter`, `vararg`, `multi-return`, `opaque` |
| `TableRef(local)`, `FunctionRef(local)`, `VarRef(local)` | a file-local node |
| `ClassRef(name, args)` | a named class, with type arguments as `LuaSymType`s |
| `Generic(name, scope)` | a `@generic` or class type parameter in scope; `scope` is its declaration: `f<id>` for the function with id `<id>` in this summary, `c:<class>` for a class's type parameter. Its env name (`key`) is `<name>@<scope>` |
| `Capture(name, scope)` | a `` `T` `` parameter type, `T` a `@generic` in scope: evaluates as `Generic(name, scope)`, and R5 binds it from a string-literal argument |
| `Union(members)` | a union, members in source order |
| `Require(module)` | hole: the export of module `module` |
| `Global(name)` | hole: the global `name`; it occurs only where this file does not declare `name`, except as the root of a patch, which stays a `Global` even where the file declares the name later, so the key `pg:<name>` can be built from it |
| `Field(base, name)` | hole: field `name` of `base` |
| `Index(base)` | hole: a non-constant index of `base` |
| `Call(callee, args, slot)` | hole: return slot `slot` of calling `callee` with `args` |
| `MethodCall(recv, name, args, slot)` | hole: return slot `slot` of the method call `recv:name(args)`; `recv` occurs once, and `args` excludes it |

`LuaSymTable(local, className: String?, fields: Map<String, LuaSymType>, bases: List<LuaSymType>,
indexValue: LuaSymType?, nameFromBase: Int, methodPart: Boolean, declaredFields: Set<String>)`. `nameFromBase` is
the index of the base whose class names an unnamed table takes (−1 for none). `methodPart` marks a part that holds
only members attached to a class by name. `declaredFields` names the fields a declaration typed (I4, I8): their
value is the declared type alone, as the recursive engine reads a declared member (TYPE-25-06).

`LuaSymFunction(local, generics: List<String>, params: List<LuaSymParam>, declaredReturns:
List<LuaSymType>?, inferredReturns: List<LuaSymType>, declaredSignature: Boolean, implicitSelf: Boolean,
paramTagged: Boolean, bounds: List<LuaSymType?>)`, and `LuaSymParam(name, type: LuaSymType?, optional: Boolean)`. `optional` is the recursive
engine's rule: `LuaCatsDeclarations.isOptionalParam` of a parameter's `---@param` tag, or `isOptionalArgument` of a
`fun(...)` argument (`p?: T` or `p: T?`). `paramTagged` is true for a function whose own comments carry a `---@param`
tag and no `@overload` tag, the recursive engine's argument-counting rule (`LuaTypesVisitor.countsArguments`); a
`fun(...)` type never sets it, though it sets `declaredSignature`. `bounds[i]` is the `: Bound` of `generics[i]`'s
`---@generic` tag (the last such tag, as `LuaCatsDeclarations.genericParameters` keeps), or null (BUG-151).
Return lists are per slot. `implicitSelf` is true for a function declared `function a:m()`, whose `params`
exclude `self`; TYPE-25-03 adds it. `declaredSignature` is true for a `fun(...)` type, and, from TYPE-25-05, for
a declared function when some entry of its `params` has a type, that is, a `---@param` tag names one of its
parameters. That is the recursive engine's rule (`declaredSignature = params.isNotEmpty()` over the tag
parameters less an implicit `self`, `LuaTypeManagerImpl.kt:841`, `:736`), except for a tag that names no
parameter (risks-and-gaps Gap 2.11), and it is derivable from the digest rendering's parameter types (§3.5).
TYPE-25-05's `testDeclaredSignatureFromParamTags` is what separates it from a rule counting every tag. `inferredReturns[i]` is the `Union` of slot `i` over every `return` in the body.

`LuaFileSummary(export: LuaSymType, globals: Map<String, LuaSymType>, classParts: Map<String,
List<Int>>, classGenerics: Map<String, List<String>>, aliases: Map<String, LuaSymType>, patches:
List<LuaSummaryPatch>, declarations: Map<String, LuaSymType>, vars: List<List<LuaSymType>>, tables,
functions, terms: List<LuaSymType>, locations: LuaSummaryLocations)`. `terms` is the term table: every
`LuaSymType` the summary holds, each once, in canonical order (below); every other field's terms are
elements of it. `vars[i]` lists every value assigned to variable `i`.
`declarations` maps each declaration path (below) to the declared value, for `declarationType`, and is
sorted by path; the walk's registration order shows only in each path's `#n`.
`LuaSummaryPatch(root: LuaSymType, path: List<String>, value: LuaSymType)` is a write into a table this
file does not own (rule I12).
`LuaSummaryLocations(tables: IntArray, functions: IntArray, fields: List<IntArray>)` holds the start offset of each table and
function by local id: a table's constructor (or the call that makes it, or the comment that names its class), a function's declaration or function expression (its `function` keyword for an expression), a function type's `fun`, and -1 for a class part made by a write. `fields[t][i]` is the start offset plus one of the `@field` tag that declared table `t`'s `i`th `declaredFields` name in sorted order, 0 when no tag did (a `---@type` field write) (BUG-150). It is the only place a summary holds an offset.

**Declaration paths.** `LuaDeclPaths.declarationsOf(file)` enumerates, in source order: every
`LuaLocalVarDecl` name and `LuaLocalFuncDecl` whose nearest enclosing function body is none (the chunk,
including its nested `do`, `if` and loop blocks); every `LuaGlobalVarDecl` name and `LuaGlobalFuncDecl`
there too; every `LuaFuncDecl`, anywhere; and every assignment
target with a dotted or indexed-by-constant suffix, anywhere. An entry's path is `<kind>:<text>#<n>`.
`kind` is `local`, `global`, `func` or `field`. `text` is the declared name, the function name's text (`M.f`,
`C:m`), or the target's text with whitespace removed. `n` counts the earlier entries with the same kind
and text. `pathOf(decl)` returns the path of `decl` when `decl` is an enumerated element or its name identifier,
else null; it never walks to an enclosing declaration. `find(file, path)` returns the enumerated element with that path, or null. Both use the one
enumeration, so `find(file, pathOf(d)) == d` for every enumerated `d`. A path depends on names and the
order of same-named declarations, never on offsets, so an edit that adds a statement elsewhere leaves
every path unchanged.

**Canonical form.** After the walk the summarizer keeps only the nodes and variables reachable from
the summary's roots, and renumbers them. The roots, in this order: `export`; `globals` by name;
`classParts` tables by class name, then list order; `aliases` by name; `patches` in list order (walk order, then the deferred I5 writes in walk order);
`declarations` by path. Reachability follows every `TableRef`, `FunctionRef` and `VarRef` inside a
reached node's `LuaSymType`s (fields in name order, bases, `indexValue`, parameter types, declared then
inferred returns) and inside a reached variable's `vars` entry. Tables, functions and variables are each
renumbered from 0 in first-visit order of a depth-first walk of the roots. An id therefore depends on
what the roots reach, not on where things are in the source: an unused local added to a function body is
dropped, and a node's id is unchanged by edits before it. `locations` is renumbered with the tables and
functions.

The same walk numbers the term table, hash-consed and post-order. Two entries are equal when they are
the same variant with equal fields, comparing child terms by entry number and `TableRef`, `FunctionRef`
and `VarRef` by node id. `visit(term)` returns at once if the term already has an entry number; else it
visits the term's children in field order (for a node reference: if the node has no id yet, gives it
the next id and then visits its contents in the reach order above; a node that already has an id is not
visited again, so a cycle through a node ends), then looks the entry up by equality and
returns the existing number, or appends the entry with the next number from 0. An entry's children
therefore always precede it, and equal subterms share one entry, so a chain of n method calls is
O(n) entries.

**Unions.** Every union the summary holds is normalized as its entry is numbered: members that are
themselves `Union`s are flattened into it, a member whose entry number equals an earlier member's is
dropped, and the rest keep first-occurrence order (source order), which is the canonical order. A
union left with one member is that member; one left with none is `Prim(nil)`. A union is made wherever
several values meet in one term: the export (slot 0 of every top-level `return`, in source order; no
`return` gives `Prim(nil)`), a table field written more than once, `indexValue`, and each
`inferredReturns` slot. A `vars` entry stays a list.

**Serialization.** Each variant writes a tag byte, then its fields: `Int`s with
`DataInputOutputUtil.writeINT`, strings with `IOUtil.writeUTF`, lists as a count then items, maps as a
count then sorted keys with values. Nullable fields write a 0/1 byte first. Tags: `Prim` 0, `Str` 1,
`Unknown` 2, `TableRef` 3, `FunctionRef` 4, `VarRef` 5, `ClassRef` 6, `Generic` 7, `Union` 8,
`Require` 9, `Global` 10, `Field` 11, `Index` 12, `Call` 13, `MethodCall` 14, `Capture` 15; a new variant
takes the next unused tag. `Generic` and `Capture` write `name`, then `scope`. The canonical form
renumbers functions, so it rewrites a function scope to the function's canonical id (`f<raw>` becomes
`f<functionId(raw)>`; `functionId` numbers a function before building its contents, so a scope met
inside the function's own signature or body already has its id). `LuaSummaryEntry.Owner`
writes tag 0 only; `Summary` writes tag 1, then the **digested part**, then `locations`. The digested
part is `terms` first, as a count then each entry (tag byte, then fields, with each child term written
as its entry number), followed by every other `LuaFileSummary` field except `locations` in declaration
order, with each `LuaSymType` written as its entry number. The reader decodes entries in order, so
each child is already decoded, and the decoded summary shares terms exactly as the table does. `digestOf(summary)` is the SHA-256 of the digested
part's bytes alone. Maps are written in sorted key order, so equal summaries give equal digests.
`LuaSummaryIndex.getVersion()` starts at 1 and is bumped on any change to the summarizer's output, the
keys or the format.

### 3.2 The summarizer
`LuaSummarizer` walks the file's top-level blocks in source order with a lexical scope chain, as
DR-02's prototype did. It never calls `LuaTypeManager`, a reference's `resolve()`, or any index; the
platform forbids index access inside an indexer, and resolution would make the summary depend on other
files.

**One walk.** The summarizer reads the file's PSI in a single pass in source order: no second visitor,
and no `PsiTreeUtil` search except inside a parse-error node and the bounded lookups of comment
hosting below. In that pass it:
- collects each LuaCATS comment that is a direct child of the file, a block, a statement, a
  `LuaFuncDef`, a `LuaTableConstructor` or its field list, and every one inside a parse-error
  `DummyBlock` (whose statements it does not evaluate), with the set of their `@class` head names (I5).
  A comment above a file's first statement is a direct child of the file (measured by a probe: the
  default left binder leaves it outside the root block); the note at `LuaFile.kt:42` that a file's
  children are blocks and whitespace only holds for a file that opens with code;
- registers each I13 path on entering the declaring element, before evaluating its value, and binds the
  value when it is evaluated. `LuaDeclPaths.declarationsOf(file)` is this same walk, returning its
  registrations (path and element) without building the summary, so a summary's `declarations` and `pathOf` /
  `find` cannot disagree about which declarations exist or how they are numbered. A separate enumeration pass
  was measured (DR-10 round 3) at a third of the index time and is not used inside the indexer.

**Malformed code.** A half-typed file is summarized, not rejected. The generated getters that return a required
child (`getFuncName`, `getNameRef` of an `AttName`, `getExprList` of an assignment, and the like) are
`@NotNull`, and log an error when the child is missing, which an indexer must never do. So the summarizer, and
`LuaDeclPaths` with it, read PSI only through the null-answering accessors of `LuaSummaryPsi`, and skip what they cannot
read. A parse error therefore degrades only the innermost unit that holds it: a field whose value is missing
reads as `Unknown("opaque")`, an operand that is missing reads as `Unknown("opaque")`, a statement inside a
function body that cannot be read is skipped and its neighbours are not, and only a `DummyBlock` is skipped
whole (its comments are still collected). The parser decides how much structure survives: an error in a place
the grammar does not recover (a table field with no value, for one) leaves the rest of the file as loose tokens,
and nothing after it can be summarized. A file's summary is a function of its PSI, whatever the PSI is.

**Comment hosting.** Each site hosts comments exactly as the engine's site does, through the same
`LuaCatsHosting` function:

| Site | Engine | Lookup | Applied |
|---|---|---|---|
| `local` (`LuaLocalVarDecl`) | `visitLocalVarDecl`, `LuaTypesVisitor.kt:853` | `catsComment` (`LuaPsiImplUtil.getCatsComment`, `LuaPsiImplUtil.kt:15-50`): the nearest LuaCATS comment before the statement past whitespace and plain comments, none across a blank line; when nothing but those precedes it in its parent, the search continues before the parent, so a comment above a body's first statement (a child of the `LuaFuncDecl`) is found | that one comment (I4, I8) |
| assignment | `visitAssignmentStatement`, `:1319` | `LuaCatsHosting.assignmentCats`: `getAllCatsComments(statement)`, the LuaCATS comments among the statement's previous siblings back to the first other sibling, across blank lines, never climbing; so the first statement of a block or file hosts nothing | only the last comment with a `@type` or `@class` tag (BUG-557); the earlier ones are not hosted |
| function (`LuaLocalFuncDecl`, `LuaFuncDecl`, `LuaFuncDef`) | `visitFunctionBody`, `:1611-1613` | `LuaCatsHosting.functionCats`: the owner's `catsComment`; if none, `getAllCatsComments(element)` (no blank-line stop); if empty, `enclosingStatementCats(element)`, which for the sole right-hand side of an assignment or `local` is `statementCats` of that statement (`catsComment`, else climbing while the element is a first child) | every returned comment's `@param`, `@return` and `@generic` |
| Lua 5.5 `global` declarations | no override in `LuaTypesVisitor` | none | none |

A collected comment that no site hosts is a bare tag.

After the pass it processes only what it collected: bare `@class` and `@alias` tags, then each
deferred I5 write, then the first-write rule of I5 over every table with a `className`. Canonical numbering and serialization are one further walk, over the summary, not the PSI.

Rules, each one an engine behaviour the summary must keep:

| Rule | Source construct | Summary |
|---|---|---|
| I1 | `return e` at top level | `export` gets slot 0 of `e` |
| I2 | `local x = e`, `x = e`, `function x()`, Lua 5.5 `global x = e` and `global function x()` (`LuaGlobalVarDecl`, `LuaGlobalFuncDecl`) | the variable's cell gets `e`; the 5.5 forms always make a `globals` entry; a variable stays a `VarRef` in every expression that reads it (it is never folded into its value). A free name not declared in the file becomes `Global(name)` on read and a `globals` entry on write |
| I3 | `{ k = v, ... }` | a `LuaSymTable` with those fields; positional values join `indexValue` |
| I4 | `---@class C: A, B<T>` with `@field`s, hosted or bare | the annotated table (or a new table inheriting the host's non-table value) gets `className = C`, bases `ClassRef(A)`, `ClassRef(B, [T])`, fields from `LuaCatsDeclarations.fieldMembers`, each named in `declaredFields` and replacing any value written to it before (so a repeated `@field` is last-wins); listed in `classParts[C]`. A bare tag whose head `C` is a global the file assigns (as `---@class wx` above a file's first statement `wx = {}`, which hosts nothing) also takes the fields of the tables the file assigns to that global, except those its `@field`s declare, and declares those the global's table declares; the global's own value is unchanged (BUG-152) |
| I5 | `function C:m`, `function C.f`, `C.x = v`, `self.x = v` in a method of C | the field joins C's table when C names an in-file table, unless the table's `declaredFields` holds it, when the write adds nothing. When `C` is not declared in the file, the write is a class part **only if** the file has a `---@class` tag whose `LuaCatsDeclarations.classHeadName` is `C`: then a `methodPart` table for class C, listed in `classParts[C]`. Otherwise it is a `pg:C` patch (I12). Whether `C` is declared is decided at the write, during the walk: `C` is declared when a local `C` is in scope or `C`'s variable has a table value written before the write. The `@class` test reads only the file's own text, and is decided after the walk from the heads it collected. Every direct member write rooted at `C` is deferred this way, whatever form it takes (`function C:m`, `C.x = v`, `self.x = v`); a deeper write such as `C.a.b = v` is always a `pg:C` patch, and the patches that were not class parts are added after the walk, in walk order. A field of a table with a `className` keeps only its first write in source order, a method body's `self` writes included, as the engine's class door keeps the first (BUG-162); other tables keep the union of their writes |
| I6 | `X:extend()`, `:derive()`, `:inherit()`, `:new_class()`, `:subclass()`; `Class(Base)`, `class("Name", Base)`, `subClass(Base)`; `setmetatable(t, mt)` | a table inheriting `X`, the first non-string, non-constructor argument, or `Field(mt, "__index")`; `nameFromBase` points at that base. A table-constructor argument (`Class{ ... }`, `class("N", Base, { ... })`) holds the class's members and is the class table itself, walked like any table, so its methods and writes appear; every non-string argument is walked in source order, and the first one that is not a table constructor is the base |
| I7 | `p.k = v` where `p` is declared `---@param p C` or `---@type C` | attached to class C as a `methodPart` **only if** `v` is a function definition, or `p` is `self` inside a method of C. Otherwise it is a `pc:C` patch (I12), seen only through reads rooted at a `C`-typed variable, never as a class member (Risk 1.3) |
| I8 | `---@type T`, `---@return T`, `---@param p T`, `---@alias N T` | `LuaSummaryTypeReader.read` of the tag's `LuaCatsType`: a declared type replaces the inferred one, as the engine's declaration wins. `---@type T` on a field write `t.k = v` into an own table also names `k` in `declaredFields`, replacing what was written to it before |
| I9 | `---@generic T`, `---@class Box<T>` | the names are in scope for I8, read as `Generic(T, f<id>)` within the declaring function (its signature and body) and `Generic(T, c:Box)` within the class's own tags; an inner declaration of a name shadows an outer one |
| I10 | `require("m")` with a string literal; `require(e)` otherwise | `Require("m")`; `Unknown("dynamic-require")` |
| I11 | a field write into an opaque call result held by a local (`local o = f(); o.x = 1`) | the local becomes a table inheriting the call, as DR-02 did |
| I12 | a write the file cannot attach to an own table or class part | a `LuaSummaryPatch(root, path, value)`: the target's root (a `Require`, a `Global`, or a `---@type`/`---@param` class variable, read through single-hole `VarRef`s as in R7) and the field names from it; `require("m").k.j = v` has root `Require("m")` and path `[k, j]`, and `p.a.k = v` through `---@param p C` has root `p` and path `[a, k]`, filed under `pc:C`. A global the file itself assigns is still a `Global` root: `Foo = require("a"); Foo.x = 1` is a `pg:Foo` patch, exactly as when the two lines are in different files (requirements case 4b). A write with any other root, or a non-constant key, is dropped |
| I13 | each entry of `LuaDeclPaths.declarationsOf(file)` | `declarations[path]` = the declared variable's `VarRef`, the function's `FunctionRef`, or the assigned value. The walk registers each path as it enters the declaration, in walk order, which is source order except where a class call's arguments are walked (also source order), and `declarationsOf` returns the walk's registrations |

`LuaSummaryTypeReader` covers every `LuaCatsType` form `TypeParser.parse` handles: names, unions,
`T[]`, `table<K, V>`, `{ k: T }` table literals, `fun(...): R`, parameterized names, and string-literal
captures (`` `T` `` reads as `Capture(T, scope)`, the scope of the `T` in scope). `self` in a tag of a method of class C reads as `ClassRef(C)`, and so does `---@return self` of such a method (`function C:m`); where the receiver has no single class name (`function a.b:m()`), `---@return self` reads as the receiver term. Arrays and dictionaries become anonymous tables with `indexValue`; table literals become
tables; `fun(...)` becomes a `LuaSymFunction` with `declaredSignature = true`.

### 3.3 The linker's values and rules
**Atoms.** `LuaLinkAtom` is one of:
- `Prim(kind)`;
- `Node(ref: LuaNodeRef, env: LuaGenericEnv)`, a table or function node, with the generic bindings it was
  reached under;
- `Class(name, args: List<LuaLinkValue>)`;
- `Unknown(reason)`.

A `LuaLinkValue` is a set of atoms with a total order (by kind, then ref or name, then env), so two
equal values have one canonical form. `LuaGenericEnv` maps names to `LuaLinkValue`s. Type arguments and
environments nest at most `GENERIC_DEPTH = 3` deep; an atom deeper than that is replaced by
`Unknown("generic-depth")`. A summary has finitely many nodes and names and nesting is bounded, so the
atom universe of a link is finite.

**Cells.** Every variable, every hole entry of the term table (one cell per entry, shared by every
parent of that entry), each file's export, each declared global and each
patch's value is a cell. A patch's cell belongs to the patcher's SCC. A cell starts empty and only grows:
each evaluation is joined (set union) into it. A hole evaluated under a non-empty `env` (a node reached
through a class's type arguments, or a call that bound generics), and a variable evaluated under one
(the `VarRef` rule below), is **re-evaluated** rather than read from its cell. Every re-evaluation goes
through one guard, keyed `LuaHoleKey(fileId, term, env.key)` (`term` the hole or the `VarRef`):
1. a key already recorded in the current cell's evaluation gives the recorded value;
2. more than `HOLE_DEPTH = 48` nested re-evaluations give the empty value (a depth cut);
3. `ProgressManager.checkCanceled()`;
4. the key is recorded as the empty value, the term is evaluated, and the result is recorded.

The record is cleared when the next cell's evaluation starts. `HOLE_DEPTH` bounds depth, and the record
bounds the total: a recursion that calls itself more than once per level, or variables written from
several others (`local d = b or c` over `b = a`, `c = a`), costs one evaluation per distinct
`(term, env)`, not one per path. A result computed while any cut held is recorded: the in-progress
empty value of step 4, a depth cut, R3's member stack, and R6's alias stack. Each of those cuts depends only on the
order of evaluation within the cell, which the rules and the canonical cell order fix, so the recorded
value is the same on every run, an approximation of the unrolled value that is deterministic as §3.3
requires. Recording every result is what keeps the total bounded: a depth cut that removed records
would let a non-cyclic chain deeper than `HOLE_DEPTH` re-evaluate once per path again. The cost is
that such a chain's tail past depth 48 is the empty value, and a key first reached near that depth is
recorded with that cut-short value, which a later, shallower read of the key in the same cell also
gets. The TYPE-25-03 sweep's comparisons were unchanged; it does not count depth cuts. The reader's `LuaLinkEval` (`LuaLinkSession`) never computes
a cell, so its record is never cleared; it reads only published cells, which do not change. A record also
keeps the reads made while computing it, which a later hit replays (§3.5 Recorded reads), so a second query
in the same session that hits it records what the first did.

**Evaluation.** `eval(t, env)` maps a `LuaSymType` to a `LuaLinkValue` using the current cell values:

| `t` | `eval(t, env)` |
|---|---|
| `Prim`, `Str`, `Unknown` | the atom (`Str` gives `Prim(string)`) |
| `TableRef`, `FunctionRef` | `Node(ref, env)` |
| `VarRef(v)` | the cell of `v`; but when `env` binds a name that `v`'s terms mention by value (R5's `mentionedByValue`), the union of `v`'s terms evaluated under `env`, re-evaluated as Cells states |
| `ClassRef(n, args)` | the alias target if `n` is an alias (R6); else the bare `Class(n, [])` plus one `Class(n, as)` per combination `as` of single atoms of `args.map(eval)` (R5, Monotone instantiation), so only the bare atom when an argument evaluates to the empty value; past `MAX_COMBINATIONS` the bare atom and one joint `Class(n, args)`; `Class(n, [])` when `args` is empty |
| `Generic(n, s)`, `Capture(n, s)` | `env[n@s]`; if unbound, the empty value in a link and `Unknown("generic")` in the reader (Read-out absorption) |
| `Union(ms)` | union of `eval(m, env)` |
| `Require(m)` | R1 |
| `Global(g)` | R2 |
| `Field(b, k)` | union over atoms `a` of `eval(b, env)` of `member(a, k)` (R3), plus matching patches (R7) |
| `Index(b)` | union over atoms: a table node's `indexValue`; `Unknown("dynamic-index")` for any other atom |
| `Call(c, args, i)` | union over atoms of `eval(c, env)` of `call(a, args, i)` (R4) |
| `MethodCall(r, m, args, i)` | as `Call(Field(r, m), args, i)`, with `r` evaluated once and passed to R4 as the receiver |

**Rules.**
- **R1, require.** The module file is the first file, in `resolveModuleCandidates(project, m)` order
  with the candidates past the source-path patterns sorted by URL,
  that has a summary. If there is none, `Unknown("require-external")`. Otherwise the module's export
  cell.
- **R2, global.** `Global(g)` occurs only in a file that does not declare `g`. Owners are
  `LuaSummaries.owners("g:" + g)` (§3.4). The value is the join of the owners' `globals[g]` cells, one
  contribution per owner, over the owners inside project content (`ProjectFileIndex.isInContent`); if
  there are none, over library owners; if there are none, `Unknown("global-external")`.
- **R3, member.** `member(a, k)` per atom:
  - a table node of table `T`: `eval(T.fields[k])` if `T` has field `k`; else, if `T.className = n`,
    `member(Class(n, []), k)`; else the join over the bases of `T`, where a base's contribution is the
    union of `member(b, k)` over its atoms `b`;
  - `Class(n, args)`, with `n`'s class generics bound to `args` (as `<T>@c:<n>`), over every `classParts[n]` table of every
    owner of `c:n`: if any part has `k`, the join of those parts' `fields[k]`, one contribution per part, restricted
    to the parts whose `declaredFields` holds `k` when any does;
    else the join over every part's bases, one contribution per base as above. Except: when no part declares `k`
    and some owner of `pf:k` has a function-valued patch of path `[k]` under `pg:n`, the answer is the join of
    those patches (`LuaLinkPatches.classFunctions`), as the engine's class door reads `function n.k()` anywhere
    before a write to the declaring local (BUG-163); a class's member names include the names of every `pg:n`
    owner's such patches (`LuaLinkPatches.classFunctionNames`), and a class query links the closure of each `pg:n`
    owner as well as each `c:n` owner (`LuaLinkSession.linkClass`, BUG-164);
  - `Prim(string)`: `member(Class("string", []), k)`, as the string metatable does;
  - any other atom: `Unknown("field-of-<kind>")`.

  A recursion stack of `(atom, k)` stops inheritance cycles: a lookup already on the stack is the
  empty value, and a lookup leaves the stack when it returns.
- **R4, call.** `call(a, args, i)` per atom, with `args` the call's argument **terms**:
  - a function node: `declaredReturns[i]` if the function declares returns, else `inferredReturns[i]`,
    evaluated under `env` extended by R5's `bound`, restricted to the names the returned term
    mentions, for the call's aligned arguments, each a `LuaBindArg(eval(it), (it as? Str)?.value)`; the
    empty value when a name in R5's `pending` is one the returned term mentions;
  - `Class(n, as)`: `Class(n, as)`, the instance;
  - a table node `t`: the join of the instance `{ Class(n, []) | n ∈ names(t) }` and, one contribution
    each, the calls of every atom of `member(t, "__call")`, with `t` prepended as a
    `LuaBindArg(value = {t}, literal = null)`. A recursion stack of `(t, i)` stops `__call` cycles
    (`t.__call = t`): a call already on the stack is the empty value;
  - any other atom: `Unknown("call-of-<kind>")`.

  `names(t)` is `{T.className}` when set; else, when `T.nameFromBase = j ≥ 0`, the class names of the
  atoms of `eval(T.bases[j])`; else empty.

  **Receiver alignment.** The arguments given to `bind` start from the call's self-inclusive list: `[r] +
  args` for a `MethodCall` with receiver `r`, `args` for a `Call`, and `[t] + args` for `__call`. When the
  called function has `implicitSelf`, the first element is dropped. So `o:m(x)` and `C.m(o, x)` bind
  `x` to `function C:m(x)`'s `x` and to `function C.m(self, x)`'s `x` alike. Arguments are read only by
  `bind`, so this is TYPE-25-03's; TYPE-25-02 evaluates no argument.
- **R5, generics.** A function with no `generics` binds nothing, and its arguments are not evaluated.
  Otherwise `bind` matches each parameter's declared type against its aligned argument (a parameter with
  no argument matches nothing), and several bindings of one name join (set union):
  - `Generic(T, s)`: when `s` is the called function's own scope, `T@s` gets the argument's value; a
    type parameter of any other scope (an enclosing function's, a class's) matches nothing;
  - `Capture(T, s)`: likewise, `T@s` gets `Class(literal)` when the argument's `literal` is set, else nothing;
  - `Union(ms)`: each member is matched against the whole argument;
  - a `TableRef` (`T[]`, `{ k: T }`, `{ [K]: V }`; the reader keeps no key type, so `K` there is never
    bound): for each table-node atom `a` of the argument, the table's `indexValue` against `a`'s
    index value (the `Index` rule) and each field `k` against `member(a, k)` (R3);
  - `ClassRef("table", [K, V])` (`table<K, V>`): for each table-node atom, `K` against `Prim(number)` when
    it has an `indexValue` and `Prim(string)` when it has fields, `V` against the union of its index value
    and the member value of every field;
  - any other `ClassRef(n, as)`: for each `Class(n, bs)` atom of the argument, each `as[j]` against `bs[j]`;
  - a `FunctionRef` with declared returns (`fun(...): T`): for each function-node atom of the argument,
    return slot `j` against R4's `call` of that atom with no arguments;
  - any other term: nothing. Only table-node atoms are read by the two table rules.

  **Empty values.** A name whose bindings join to the empty value is not in `bound`. When a parameter's
  aligned argument evaluates to the empty value, every name that parameter's type mentions is added to
  `pending` unless it is in `bound`. A non-empty argument from which an empty value is derived (`{}`
  matched against `T[]`, a missing field, a member lookup stopped by R3's recursion stack) adds nothing,
  so that name stays unbound (the Evaluation table says what an unbound name gives).

  **Monotone instantiation (DR-12, DR-14).** The returned term is evaluated once per combination of single
  atoms of the bound names it mentions (one env per combination, each name bound to one atom), and the results
  are unioned; a `ClassRef` with arguments gives the bare `Class(n, [])` and one `Class` atom per combination
  of single argument atoms. Below the cap, a new argument atom then adds atoms and never replaces one, and an empty argument
  leaves only the bare atom, which no later argument removes. Dropping the class atom on an empty argument lost
  the class of every zero-argument call to a function returning a generic class (`Result<T, E>`; DR-14, Gate 0
  premises). Past `MAX_COMBINATIONS` (256) combinations, the returned term evaluates once under the union env,
  and a `ClassRef` gives the bare `Class(n, [])` and one joint `Class(n, args)` whose arguments are the whole
  argument values (`Dr12.classAtoms`; DR-12: never reached on the corpus). Crossing the cap replaces the
  per-combination atoms with the joint one, and a cell joins `old ∪ computed` (`LuaSccLinker.kt:56`), so a value
  that passed through the below-cap stage keeps atoms one that did not never had: a re-derivation that crosses
  the cap drops (§3.5, COMBINATION_CAP).

  **Pending and projection.** A call whose returned term mentions a name in `pending` gives the empty
  value. Cells only grow, so the call is evaluated again in a later pass, once its argument is filled; an
  argument still empty at the fixpoint leaves the call empty. Otherwise the returned term is evaluated
  under the atom's env shadowed by the part of `bound` whose names the returned term mentions
  (`LuaGenericEnv.shadowedBy`: a name in both takes `bound`'s value), so a name the returned term does
  not mention never enters the key of a node built from it (Gap 2.7). When the function declares no
  generics, `bind` returns `NONE` and the returned term is evaluated under the atom's env, with no
  mention walk.

  **Mentions.** `mentioned(file, t)` is the set of `Generic` and `Capture` env names (`n@s`) reached from `t` through
  union members, class arguments, the base of `Field` and `Index`, the callee and arguments of `Call`, the
  receiver and arguments of `MethodCall`, the terms of a `VarRef`'s variable, the fields, bases and
  `indexValue` of a `TableRef`'s table, and the parameter types and returns (declared if any, else
  inferred) of a `FunctionRef`'s function, all in `file`'s summary, each term visited once.
  `mentionedByValue` is the same walk except that it does not enter a `FunctionRef`: a function held in a
  variable is a value, and evaluating it under `env` would give its own recursive calls a growing env.
  Both are cached per term. This is TYPE-25-03.
- **R6, alias.** `@alias N T` makes `ClassRef(N)` evaluate to `eval(T)` in the declaring file, through
  a visited set of alias names; an alias reached again through its own target is `Unknown("alias-cycle")`.
- **R7, patches.** A patch's cell is `eval(value)` in the patcher's SCC. A patch is identified by its key
  (§3.4) and its field path. A `Field` hole whose chain has the same root and path reads the union of
  every matching patch's cell. A chain's root and path are read through each `VarRef` whose `vars` entry
  is a single hole chain, so `local m = require("m"); m.k` matches `require("m").k = v`. A patch never
  changes a table node or a class: it is seen only through its own root, so `Foo = require("a")`, then
  `Foo.x = 1`, is visible as `Foo.x` and not as `require("a").x`, and a write whose target evaluates to a
  `Class(n)` atom is visible only through its `pc:` root.

**Joining contributors.** R2, R3 and R4 each take one answer from several alternative sources: a global's
owners, a class's parts and bases, a callable table's instance and its `__call`. In a link and in the reader,
the contributions join by set union (`LuaLinkJoin.join`), so every cell computation is monotone in its join
(below `MAX_COMBINATIONS`, and a relink whose re-derivation crosses it drops (§3.5)).

**Read-out absorption, never in a cell.** A value leaving the linker is passed through `LuaLinkReadOut.of`:
if it holds any known (non-`Unknown`) atom, its `Unknown` atoms are dropped, and a bare `Class(n, [])` is
dropped when an instantiated `Class(n, as)` of the same name is present. A value of `Unknown` atoms only is
kept, so a member with only `Unknown` sources is `Unknown`; a genuine conflict between two known values gives
both; and a base that cannot be resolved (`Class(X)` on an external global) or is opaque (`setmetatable`'s
declared `table` return, taken as a base by rule I4) adds nothing a consumer sees beside a member another base
declares. Absorbing inside a cell is not monotone: a cycle through it can have two fixpoints, and a link from
empty and a relink find different ones (DR-13 fuzzer, class J). The same holds for `Unknown("generic")` on an
unbound name, which a later binding replaces (DR-14, the man.lua residue), so a link evaluates an unbound name
to the empty value and the reader to `Unknown("generic")`. `LuaLinkEval(inputs, readOut: Boolean)` carries the
difference: `LuaSccLinker` and the relink use `readOut = false`; `LuaLinkSession.reader` uses `readOut = true`.

The read-out sites, each applying `LuaLinkReadOut.of` to the value it returns (not to values inside the
evaluation): `LuaLinkSession.export`, `declaration` and `global`; `linkedClass`'s members
(`LuaLinkReader.classMembers`); `LuaLinkReader.member` and `call`; `LuaLinkReader.evalAt`, so
`LuaLinkRendering` and every digest rendering (§3.5) show the read-out; and the corpus sweep's `LinkedKinds`,
which walks through the reader. Absorption also hides a cut marker (`link-cap`, `generic-depth`,
`alias-cycle`) that sits beside a known atom; an SCC's cap stays visible through `LuaLinkedScc.capped`. Cells
stay a plain union: the cells of `LuaLinkedScc`, which the state adopts,
and the test-only `cellValues()` are raw. DR-14's Gate 0 premises measure engine-equal coverage over raw cells,
with this read-out, and for today's linker. TYPE-25-04's Gate 0 lists
every export path the change moves; whether a lost `Unknown("generic")` leaves a consumer worse off is
TYPE-25-06's parity gate's question (DR-11).

The engine resolves several choices first-wins: the first owner of a global, the first base with the
member, the instance over `__call`, a later write over an inherited field. Here each is the join above,
or a patch seen only through its root. DR-09 measures what that changes against the engine; its round 1
measured a plain union with no read-out absorption, which failed on R3.

**Linking an SCC.** An SCC is linked from scratch, always as one unit: every cell starts empty, the
upstream SCCs' final cells are inputs, and the cells are evaluated in one canonical order, sorted by
`(file URL, cell id)`; a file's cells are numbered variables by canonical id, then the export, globals by
name, hole entries in term-table order (one cell per entry, shared by every parent of that entry), then patches in order. Repeat full passes in that order until a pass changes nothing. Cells only grow
over a finite universe, so this ends; if 64 passes do not, every cell that changed in the last pass gets
`Unknown("link-cap")` added. `ProgressManager.checkCanceled()` runs before each pass. There is no
depth-bounded expansion and no recursion cut: a recursive class is a `Class` atom whose members refer
back to it by name, and a recursive table is a node whose field holds its own `Node` atom.

**Settling an SCC.** With the union join, monotone instantiation (below `MAX_COMBINATIONS`, and a relink whose re-derivation crosses it drops (§3.5)) and the empty fallback, a union fixpoint
from empty is the least fixpoint, whatever the order, except where a cell's evaluation is cut short:
`HOLE_DEPTH`, R3's member stack and R6's alias stack record a value that depends on the order of evaluation
within the cell (§3.3 Cells), so a pass history can still leave an atom that `compute` over the final cells
does not give. DR-14 ran the settle in every run, so it does not show the settle unneeded; TYPE-25-04
keeps it only on a fixture it changes, or a fuzzer or sweep failure without it, and otherwise removes it
(implementation plan, TYPE-25-04 Phase 3). So a
fixpoint that was not capped is settled: in the same canonical order, each cell is set to `compute(cell)`
over the current cells (not `old ∪ compute`), and rounds repeat until a round changes nothing, at most 8.
If the last union pass found `compute(cell)` equal to the cell for every cell, the first round would change
nothing, so the settle is skipped. If round 8 still changes a cell, every cell gets back its union value and the reads of its last
union-pass evaluation (the settle rounds' reads are discarded with their values), the SCC is recorded as unsettled and `LOG.warn` names its first member's URL. `checkCanceled()` runs per
cell. A settled SCC's every cell equals `compute` over the final cells. That a relink equals a from-scratch
link rests on the monotone rules (below `MAX_COMBINATIONS`, and a relink whose re-derivation crosses it drops (§3.5)), this settle, the relink's settle of its re-derived cells and history-free
ties (§3.5), and on their measurement (DR-14, TYPE-25-04's fuzzer and relink sweep).

**Determinism (TYPE-25-R-02).** An SCC's link reads only its own summaries, the upstream SCCs' final
cells (every rule reads along an edge, §3.4), and the order above, which depends only on URLs and
canonical cell ids. So its result is a function of its summaries and its upstream SCCs' results. The
graph is a function of the link inputs (§3.4), so by induction in topological order every SCC's result
is fixed by those inputs, whatever order queries arrive in and whatever was linked before. Only the
in-cell cuts above are order-dependent, so another evaluation order inside an SCC may give another result
there; DR-05 measures how often, and gates only determinism. No
unsorted iteration reaches a value: the linker's hash sets and identity maps are membership tests, and
atoms, owners, class names and bindings are sorted; the relink breaks ties by the history-free key order (§3.5).

### 3.4 The file graph
The graph is defined over **every** file with a summary in `GlobalSearchScope.allScope(project)`, so
library and definition-library files are linked like project files. A query links only the part
reachable from its file, and that part's SCCs are the graph's SCCs.

**Keys.** For each file, `LuaSummaryIndex` emits `#` → `LuaSummaryEntry.Summary(summary)` (`Owner` instead when the walk overflowed the indexing thread's stack, which is logged: that outcome depends on the stack size, and the file then has no summary), and
`LuaSummaryEntry.Owner` under:
- `g:<name>` for each `globals` key; `c:<name>` for each `classParts` and `aliases` key;
- for each patch, by the root of its target: `p:<module>` for `Require(module)`, `pg:<name>` for
  `Global(name)`, `pc:<class>` for a variable declared `---@type <class>` or `---@param p <class>`;
- `pf:<k>` as well, for a `pg:` patch of path `[k]` whose value is a function (`function name.k()`, BUG-164).

`LuaSummaries.of` reads `getFileData(NAME, file, project)["#"]` (DR-03: the committed document's entry).
`LuaSummaries.owners(key)` is `FileBasedIndex.getContainingFiles(NAME, key, allScope(project))` sorted
by URL. Owners are exactly the files whose summary declares the name or carries the patch. A `p:` key is the module string as written, so two spellings of one module do not match.

**Wants.** A summary wants, for every occurrence in its roots and reachable nodes: for `Require(m)`, module
`m` and key `p:m`; for `Global(g)`, `g:g` and `pg:g`; for `ClassRef(n)` and a `---@type`/`---@param` class root,
`c:n`, `pc:n` and `pg:n`; for a table's own `className = n`, `c:n` and `pc:n` only; for `Str(v)`, `c:v` and `pg:v`;
for `Field(b, k)` and `MethodCall(r, k, …)`, `pf:k`. Every summary also wants `c:string`, for R3 on `Prim(string)`.

R3's class functions are read along the `pf:` wants: a summary that reads member `k` wants every file declaring
`function n.k()` on a name it does not declare, whatever `n` is, so the lookup stays on an edge whichever class the
receiver turns out to be. The file that declares a class does not want the functions patched onto it (BUG-164). A
definition library declares `---@class table`, `_G`, `package` and `string` on its own tables, and every file reaches
it through `c:string` and `g:` wants; a `pg:<class>` want there made it depend on every file that patches those
names, which merged each patcher's require closure with the library into one SCC (snabb 26 to 44 files, ldoc 3 to
6). Without it a definition library depends on nothing it patches, as before BUG-163. A class query, which reads
every member name and so cannot want by name, links the `pg:` owners itself (R3).

**Edges** go from a file to R1's module file for each wanted module, and to every file of `owners(key)`
for each wanted key. A patch's cell belongs to the patcher, and every reader whose chain can match it
wants its key, so it reads the cell along an edge, after the patcher's SCC is final or inside it.

**Closure and SCCs.** A query's closure is a breadth-first walk from the queried file over the edges.
SCCs are Tarjan's algorithm over the closure, iterative, with neighbours visited in URL order.

**Link inputs.** The graph and R1/R2 are functions of the summaries and of: `PathConfiguration
.getProjectSourcePathPatterns(project)` (R1), `ProjectRootManager.getInstance(project)`'s modification
count (R1, R2's content test) and `LuaProjectSettings`' `targetModificationTracker`. `LuaLinkState`
stores them; when any differs at a query, the state is dropped (§3.5, Drop) and the closure relinks. The root
count does not cover R2's content test for a file that moves between a content root and a library root: the
move changes no root. Each state file's `isInContent` is therefore an input of its own, checked on every
structure move (§3.5 step 2).

### 3.5 Incremental relink
The relink is delete-and-rederive over cells (DR-14): an edit wipes the transitive reader closure of what it
changed and re-derives those cells from empty, reading every other cell as fixed. A cell outside the closure
reads nothing the edit changed, so its value is the from-scratch value already. That the re-derived closure
ends where a from-scratch link ends is not proved: it rests on §3.3's Settling an SCC, whose basis is measured
(DR-14's fuzzer and sweep, and TYPE-25-04's gates), not derived. There is no value cutoff inside the closure:
one that stops past an SCC whose value is unchanged fails once an edit creates a cycle (DR-14, seed 282).

**Keys.** A cell key is a `Long`: `kind shl 59 or fileId shl 28 or index`, kind 0 to 4 for VAR, EXPORT,
GLOBAL, HOLE, PATCH (`LuaLinkCellKind.ordinal`). A GLOBAL cell's index is its name's id in the state's
`LuaLinkNames`, an append-only table, because a sorted position moves when a global is added. A drop
starts a new table (the new state holds no key), so the table grows only between drops. An **entry** key has
kind 5 to 15 for STRUCT_VAR, STRUCT_TABLE, STRUCT_FUNCTION, CLASS, ALIAS, GLOBAL_DECL, PATCH_KEY, OWNERS,
MODULE, DECL and SUMMARY. The STRUCT kinds carry a file id and the variable's, table's or function's canonical id; CLASS,
ALIAS and GLOBAL_DECL a file id and a name id; DECL a file id and the name id of a declaration path; SUMMARY a
file id and index 0; PATCH_KEY the patcher's file id and the name id of `<key>|<path>`
(the patch key of §3.4, `LuaPatchKeys.keyOf`, and the dotted field path), or of `<key>|`, whose rendering is the
sorted names of the file's one-step function patches under that key, read by R3's member names; OWNERS and MODULE file id 0 and the
name id of the index key or module string. Entries are fine-grained because a per-file STRUCT or PATCHES entry
seeds every reader of anything in the file: a patch in a file owning `pg:vim` keys then reseeds every `vim.*`
lookup (DR-14, Coarse entries). An index must fit 28 bits: `LuaLinkKeys` rejects a larger one, and the relink
or link that met it drops, which also starts a new `LuaLinkNames`.

**Hole keys.** A HOLE cell's index is the name id of its **hole text**, not its entry number. Entries after
an inserted or deleted term are renumbered, and a reader whose definition is unchanged keeps its recorded
read of the old number, which now names another hole (DR-13 fuzzer, class C). The hole text is `#`
followed by the hole's term in `LuaLinkShows`' grammar with each child hole written `h<id>`, the name id of
the child's own hole text; children precede their parents in the term table (§3.1), so they are named
first. The grammar writes every raw text (a string literal, a name, a reason, a module, a scope) as
`<length>:<text>` and every list with its count first, so it is injective: each production starts with its
own tag and every field is self-delimiting, so a text parses back to exactly one term. The term table is
hash-consed on the same fields, so within one summary two entries are equal exactly when their texts are:
the text names one cell per entry, and an edit elsewhere in the file leaves it alone. A hole is shared by
every parent that holds it (§3.3 Cells), and its value is a function of its term. Its text changes only when
its term does, a renumbered local, table or function it mentions included; then the old key is a removed cell
and the new one an added cell (step 3), and every definition that holds it renders the new text.

**Key order** (`LuaLinkKeyOrder`) is history-free (DR-13's executed order, `Dr08.compareKeys`): file URL,
then kind, then the index for VAR, EXPORT and PATCH, the current entry number for HOLE, and the name text for
GLOBAL. A HOLE key with no current entry (a removed cell) sorts after every HOLE of its file that has one, and
such keys by name id; a removed cell is only deleted, which commutes, so that order reaches no value.
Otherwise a file id, a name id or the order names were first seen never orders anything. It orders the
re-derivation, the settle and Tarjan's neighbours, which are cells only.

**Recorded reads.** While a cell is computed, or a query answered, `LuaLinkReadRecorder` collects what it
reads: each cell (`LuaLinkCellStore.readCell` and `global`); STRUCT_VAR of each variable `LuaLinkEval.variable`
reads and of each variable `LuaLinkPatches`' chain resolution reads; STRUCT_TABLE or STRUCT_FUNCTION of each
node `LuaLinkEval.fileOf` resolves; CLASS of each owner and STRUCT_TABLE of each part `LuaLinkMembers.classParts`
returns; the STRUCT entries of every item the binder's mention walk visits (`LuaGenericBinder.mentioned` and
`mentionedByValue`), which the mention cache stores with its answer and replays on a hit; STRUCT_TABLE of each
parameter table `LuaGenericBinder.matchTable` matches and STRUCT_FUNCTION of each parameter function type
`matchFunction` matches (a `{ k: T }` or `fun(): T` parameter is a node of the callee's file, read by no other
hook); GLOBAL_DECL of each
owner R2 reads; ALIAS of each owner of `c:n` that `classRef` reads; PATCH_KEY of each owner and chain
`LuaLinkPatches.matching` reads; OWNERS for `LuaLinkFiles.owners(key)` and MODULE for `LuaLinkFiles.module(name)`,
each of the last two answered from a lookup entry (State, Lookups); and DECL of
`(file, path)` for each `LuaLinkSession.declaration(file, path)`, recorded before the path is looked up, so an
absent path is a read too; and SUMMARY of each file whose summary's existence an answer depended on:
each candidate `LuaLinkFiles.module` examines, and the file of `LuaLinkSession.export` and `declaration`,
recorded before their early return on a missing summary (`LuaLinkSession.kt:36`, `:60`). An owners or module
lookup entry stores its reads, and every call, hit or miss, replays them: the session's link graph resolves
modules before any cell is computed (`LuaLinkGraph.kt:69`), and an entry may come from an earlier query, so
without the replay no cell would record a MODULE read. A
re-evaluation's record (§3.3 Cells) stores, with its value, the reads made while computing it, and a hit
replays them, as the mention cache does. Each watched answer has a session of its own (Watches), and a link's evaluator
clears its records per cell, so a record hit only repeats reads already made in the same scope; the stored
reads keep a record's value and reads together. A cell keeps the reads of its last evaluation. `LuaSccLinker` records during a link, so every linked cell has reads.

**State.** `LuaLinkState` is immutable and published through an `AtomicReference`. It holds: per linked
file (`LuaLinkFileState`) its `LuaLinkFile`, digest, the `countOf(url)` it saw, owned keys (`keysOf`),
wants (`LuaLinkWants.of`), its definition renderings (`LuaLinkShows`) and its cells; the read graph
(each cell's reads and each key's readers, sharded by the key's file id, shard 0 for OWNERS and MODULE);
the lookups (below); the watches; the wanted counts and the named and filed maps (step 2); the
seen stamp (`totalCount()`, `structureCount()`, every URL count it compared, the link inputs); a generation;
its `LuaLinkNames`; per file its `isInContent`; and per file `exact`, false when the file's SCC did not settle in its last from-scratch
link. A drop discards every flag; a file is inexact again only if its next link fails to settle too. The
state is **closed**: every want of a state file resolves only to state files. A query whose closure is
outside the state links the missing SCCs with `LuaSccLinker` against the state's cells (upstream SCCs are
in the state or in the same link) and adds them.

**Lookups.** `LuaLinkLookups` holds the index answers a session would otherwise resolve for itself, so each
query reuses what earlier queries resolved:
- `owners`: per index key (`g:<name>`, `c:<name>`, …) a `LuaOwnersMemo`: the owner file ids in URL order and its
  reads, the OWNERS entry of the key;
- `modules`: per module name a `LuaModuleMemo`: R1's file id (-1 for none) and its reads, the MODULE entry of the
  name and the SUMMARY entry of each candidate examined;
- `noSummary`: the ids of files whose summary is null. A state file's summary is its `LuaLinkFileState.file`.

Entries hold file ids, never a `VirtualFile`; a hit resolves them with `findFileById`, and an id with no file
makes the entry a miss. A session answers from the base state's lookups, then from its own new entries, then
from the index; the attempt adds the new entries to the state it publishes, through the same `compareAndSet`.
`owners` and `modules` are sharded into 64 maps by key hash and copied on first write, as the watches are.
These entries are the recorded OWNERS and MODULE answers that step 3 takes again. An entry is **suspect**
when one of its reads is a dirty entry, or is the SUMMARY entry of a changed file, or OWNERS of a key a changed
file owns now or owned at its last link (step 2 collects these for every changed file, in the state or not,
whatever its summary did); on a structure move every entry is suspect. Step 3 takes every suspect entry again
before the relink: it resolves from the index (`LuaSummaries.owners`, or R1's candidates with `LuaSummaries.of`
each), never through the lookups or `noSummary`, which would return the entry itself, and the result, with the
reads of that resolution, **replaces** the entry. A result that differs makes the entry's OWNERS or MODULE entry
dirty. A result naming a file outside the state drops (OWNER_OUTSIDE) when that OWNERS or MODULE entry has a
reader (a cell or a watch), and otherwise removes the entry, which constrains nothing. Other entries carry
forward. `noSummary` only answers `summary`: step 2 removes every changed file's id from it and empties it on
a structure move. A drop empties all three. Taking an entry again is not a seed: its readers are seeded through
the dirty entry, or are watches step 2 bumps.

No entry outlives a change to what it read. An owners answer is a function of which files own its key; a
modules answer, of the candidate list and whether each examined candidate has a summary. A file's owned keys
and its summary change only with its content, which moves its count and makes it a changed file, so every
entry that read its SUMMARY or the OWNERS of a key it owns or owned is suspect. The candidate list, a file's
name or type, and a file appearing or going change only with the structure count, which makes every entry
suspect. Source-path patterns and content roots are link inputs or CONTENT_ROOTS, which drop. An entry a
session filled while an edit landed carries the attempt's stamp, taken before the session ran, so the next
`refresh()` sees that file as changed. Taking every suspect entry again therefore leaves no entry resting on a
read that changed, whether or not any cell still reads it.

**Ranks.** Each relink ranks its own closure: Tarjan's algorithm over the closure's cells and the reads between
them, roots and neighbours in key order (a new iterative Tarjan over `Long` keys: `LuaLinkTarjan` is private
to `LuaLinkGraph.kt`, works on file ids and orders by URL, and stays as it is); a cell's rank is its SCC's
position in completion order (readers after what they read). Ranks only order evaluation, and the state holds
none. The closure is reader-closed, so no cell outside it reads a closure cell. A cycle through a closure cell,
and a read path between two closure cells, therefore lies wholly inside the closure, and restricting the
Tarjan to the closure keeps every SCC that touches it and every order between its cells. Ties fall to key
order inside the closure, so the order stays free of history (DR-13).

**Definition renderings.** `LuaLinkShows` renders a summary's parts as strings (grammar in the
implementation plan, TYPE-25-04 Phases 1 and 2): each term by structure, with locals by id and each hole as
`h<id>` (Hole keys); per variable, table and function its STRUCT rendering; per `<key>|<path>` the file's
patches with that key and path; per declaration path (DECL) its term's text, holes as `h<id>` and locals as
`V<id>`, so an edit that keeps the path but binds it to another local or hole changes it; CLASS one string per
`classParts` and `classGenerics` key; ALIAS per alias; and per cell key the definition: a variable's assignment list, the export term, a global's value, a hole's
term, a patch's root, path and value.

`refresh()` and every query run these steps:
1. **Fast path.** If `LuaSourceChangeTracker.totalCount()`, `structureCount()` and the link inputs equal
   the seen stamp, nothing changed: return the published generation.
2. **Changes.** If the link inputs differ, drop. The changed URLs are those of `LuaSourceChangeTracker
   .counts()` whose count differs from the seen one (absent is 0). On a structure move every state file is
   changed too: it is found again by id (`findFileById`), its URL updated, and with no file or no
   summary it is deleted. Its `ProjectFileIndex.isInContent` is taken again too (R2's content test,
   `LuaLinkEval.global`); if any state file's differs from the stored one, drop (CONTENT_ROOTS), since every
   global it owns may change owner class. If the updated URLs put the state files in another URL order, drop: the order is a
   link input (§3.3's canonical order, Key order, Ranks), the in-cell cuts make a result depend on it, and no
   DR measured a relink under a changed order; a rename is a rare user action and the drop costs one cold
   link, which Gate 1 bounds. A rename that keeps the order changes no input, so the file keeps its cells.
   **Cutoff 1:** a changed state file whose summary digest equals the stored one is clean, its count and URL
   recorded. A changed file outside the state is checked against two structures, each kept up to date as
   files and watches are added, replaced and removed (never by scanning): **wanted**, a count per index key
   of the state files whose wants name it, and **named**, a map from index key to the watches whose recorded
   OWNERS reads name it. If the file now owns a key with a non-zero wanted count, drop; else, if it owns a key
   in named, bump those watches, clear their reads and remove them from named (the next query of each links
   the new owner and records it again). A reader of a changed read is invalidated whether or not its file is
   in the state: **filed**, a third structure kept the same way, maps a file id to the watches with a read
   keyed to that file (any read but OWNERS and MODULE, which carry no file), and every watch filed under a
   changed file outside the state is bumped too. This is how a declaration path added to an unlinked file
   reaches the watch that read it as absent. On a structure move, every watch with a SUMMARY read of a file
   outside the state is also bumped, since a rename can gain or lose a summary without moving any count. A cell
   can read a file outside the state only through the SUMMARY entry of an absent module candidate, which a
   module answer's replay records; that SUMMARY entry is suspect (Lookups), so step 3 takes the answer again and
   the cell is a reader of the MODULE entry if the answer moves. A drop empties all three: the new state has no
   files and every watch's reads are cleared. Any other changed file only has its count recorded (a module it
   may now answer is step 3's).
3. **Seeds.** A changed state file whose summary is now null (on a content edit as on a structure move) is
   deleted, as below, and its SUMMARY entry is dirty. For each other changed state file, new `LuaLinkFileState`
   and cells; a cell whose key and
   definition rendering are unchanged keeps its value and reads. Dirty entries: each STRUCT item whose
   rendering differs or that was added or removed, each PATCH_KEY whose patch set differs, each DECL whose
   rendering differs or whose path was added or removed, CLASS or ALIAS per name whose rendering differs or that
   is present on one side only,
   GLOBAL_DECL per global added or removed, OWNERS per key added to or removed from the owned set. Every suspect lookup entry is taken again (Lookups: on a structure move, all of them); one that differs
   is a dirty entry, and one naming a file outside the state drops (OWNER_OUTSIDE) or is removed, as Lookups says.
   A key "has a reader" when a cell's reads, a watch's reads in the builder after step 2's bumps, or a changed file's
   new wants hold it. Only then are the new wants checked, each resolved from the index, never through the lookups or
   `noSummary`: if one names a key with an owner outside the state, or a module outside it, drop (OWNER_OUTSIDE). A
   gain or loss of a summary moves R1's first candidate with one, and every module answer records the SUMMARY
   entry of each candidate it examined; a changed file's SUMMARY entry is suspect and a deleted one's dirty, so
   each answer the change can move is taken again before any reader is re-derived, and no re-derivation reaches
   a file outside the state through `LuaLinkFiles.module`. A deleted file's cells are removed, and every entry of its last
   renderings is dirty: each STRUCT item, PATCH_KEY, DECL, CLASS, ALIAS and GLOBAL_DECL, OWNERS for each
   key it owned, and its SUMMARY. The **seeds** are every cell whose definition changed or that was added, every reader of a removed cell and
   every reader of a dirty entry.
4. **Relink** (below). Hitting the evaluation cap, crossing `MAX_COMBINATIONS` in `classRef` or R5 during
   re-derivation or settle, a failed settle, an off-edge read, or evaluating a cell of an inexact file drops.
   Kept cells equal a from-scratch link's because the prior state's did, and a drop links from scratch.
5. **Ranks**: nothing to keep; the relink ranked its closure (Ranks, above).
6. **Watches** (below), then **publish**: `compareAndSet` from the state step 1 read. The loser repeats
   from step 1 on the winner's state, calling `checkCanceled()` first. A cancelled relink publishes
   nothing.

**Drop.** The published state is replaced by an empty one whose generation is one more, with every
watch bumped (`bumpedAt` that generation) and its reads cleared; the query then links its
closure from scratch. A watch with cleared reads is never recomputed: every tracker that holds its key was
created before the drop and is already stale, and the next query of the key records it again.
The causes are `LuaDropCause`: INPUTS, OWNER_OUTSIDE, URL_ORDER, CONTENT_ROOTS, INDEX_OVERFLOW, EVAL_CAP,
COMBINATION_CAP, SETTLE, OFF_EDGE, INEXACT.
An INDEX_OVERFLOW drop retries the query once on the dropped state; a second overflow in that retry is
rethrown.

**The relink** (`LuaRelinker`, DR-14's rule):
1. **Closure.** The transitive reader closure of the seeds over the read graph's cell readers (a reader of a
   seed, a reader of that reader, …), ignoring values. Every closure cell is set to the empty value; the
   values of all other cells are not touched.
2. **Re-derive.** A priority queue of the closure's cells, ordered by the closure's ranks (Ranks, above), then
   key order. Popping `c`: its evaluation count goes up, and above 64 the relink drops
   (EVAL_CAP); compute `c` over the current cells, recording its reads (replacing its old ones in the read
   graph); its value becomes `old ∪ computed`; if that changed, every reader of `c` in the closure is
   enqueued. A reader outside the closure cannot exist: the closure is reader-closed, and a cell outside it
   is not evaluated, so its reads do not change.
3. **Settle** (DR-14's measured rule, `Dr08B.settle`). Up to 4 times: run rounds over the closure in (rank,
   key order), each setting every cell to `compute(cell)`, until a round changes nothing or 8 rounds have run;
   if none of those rounds changed a cell, the closure is settled. Four times with a change drops (SETTLE).
   Settling evaluations do not count towards the cap. The reasons are §3.3's Settling an SCC.

**Watches.** A `LuaExportKey` is tracked only once a query answered it. A query is answered once, in a
session of its own over the published state. It links the key's missing closure first. When the key needs a
watch, it then answers and renders that answer inside one recorder level (the linker's per-cell
`begin`/`end` would otherwise overwrite the query's set): the answer is the value the query returns, and its
**watch** is the SHA-256 of the answer's digest rendering, those reads, and `bumpedAt`, the current
generation. A key whose watch stands is answered with no level. A query records the watch when it has none,
its reads are cleared, or one of its reads is dirty in this attempt; the digest decides, as below, whether that is a bump. **The generation rises only on a drop or
a bump**, so a watch added during a snapshot's first build has `bumpedAt` no greater than the generation
the build started from. An answer is rendered by
`LuaLinkRendering`; a class is its member names and renderings, `name=rendering;` in name order; no
answer renders as the empty string. The rendering is the read-out (§3.3, Read-out absorption), not
the raw cells: a watch stands for what a consumer is given, a cell change that the read-out hides needs no
bump, and every cell the read-out read is in the watch's reads. After a relink, every watch whose reads hold a cell whose value
changed, a removed cell or a dirty entry is answered again against the new state, each in a `LuaLinkSession`
of its own, so no memo filled for one watch answers another (`LuaLinkWatching.rewatch`, in the order kind
(`Module`, `Global`, `Class`, `Declaration`), then file URL or name, then path); if the digest differs, the watch is **bumped**: `bumpedAt` becomes the new generation. Watches are sharded into 64 maps by key hash, so a
publish copies only the shards it touched. `Module(f)` is answered by `export`, `Global(n)` by `global`,
`Class(n)` by `linkedClass`, `Declaration(f, path)` by `declaration`. A patch has no key of its own: a
reader of a patch reads its PATCH cell, so the watch of whatever the reader asked holds it.

**The read tracker never links.** `LuaLinkReadTracker(keys, generation)` is the dependency a snapshot
records under the switch; `generation` is what `refresh()` returned before the build.
`getModificationCount()` returns -1 when any of its keys has no watch or a watch with `bumpedAt` greater
than `generation`, else `structureCount()` plus
`DumbService.getInstance(project).modificationTracker.modificationCount`. `CachedValueBase
.isDependencyOutOfDate` treats a count below 0 as out of date, so a bump published while the snapshot was
being built makes the stored stamp stale at once: `CachedValueBase.computeData` takes
dependency stamps after the computation, so a stamp that summed per-key versions would include that bump.
The tracker must be a dependency of its own, never summed into another tracker
(`ModificationTracker` composites add counts, and -1 plus a positive count is not negative). It reads the published `LuaLinkState` only: no linking, no index read, no `checkCanceled()`, so it cannot
throw. It holds keys, longs and a `WeakReference` to the service; a cleared one reads as -1. The
relink that bumps watches runs before the `CachedValue` is consulted: under the switch, `LuaTypesSnapshot.forFile` calls `LuaLinkService.refresh()` and then
`CachedValuesManager.getCachedValue`, both in the caller's read action.

Leaks this rule closes: a file gaining `g = true` changes its owned keys, so OWNERS(`g:g`) is dirty
(step 3) or, outside the state, drops it (step 2); a created `u.lua` moves the structure count, so the
MODULE answers are taken again (step 3); an unloaded file changed on disk moves the structure count, so
every state file is re-digested (step 2); a rename that reorders the state files' URLs drops (step 2).
TYPE-25-R-13 tests the result.

An export digest is SHA-256 over the key's **digest rendering**: its atoms in canonical order, and
for each reachable table or function node its fields, bases, parameters and returns, followed through
nodes with a visited set and no depth limit, numbered in first-visit order. A function node also renders its
implicit `self` and its own generic names, which `toLuaType` converts (§3.7): `F<n>`, then `S` when
`implicitSelf` is true, then `P` when `paramTagged` is, then `G[<generics joined by ,>]` when it has any, each
generic with a bound followed by `:` and the bound's evaluated rendering (BUG-151), then
`(<params>)->…`, an optional parameter as `name?:`. Each is omitted at its default, so a function with none of them
renders as before. A table node renders a field in `declaredFields` as `!name=`. A `Class` atom renders as
its name and arguments only, because a reader of a class's members records `LuaExportKey.Class`.
A `LuaLinkedClass` (the answer of `Class(n)`) renders its shape and then its members:
`B[<bases joined by ,>]G[<generic names joined by ,>]F[<field>=<generic>; …]A<alias rendering, or nothing>;`,
then `name=rendering;` per member in name order. The shape is what `classType` converts besides the members
(§3.7), so a change to it bumps the watch.

`refresh()` in dumb mode, or when `LuaSummaries.of` throws `IndexNotReadyException`, publishes nothing
and returns the published generation; the snapshot then answers from the published state, and the
`DumbService` term moves when indexing ends, which rebuilds it. A `ProcessCanceledException` in
`refresh()` publishes nothing and propagates to the snapshot read, which the platform retries.

### 3.6 Fidelity: each remaining bucket of DR-02
| Bucket (DR-02) | Approach | Story |
|---|---|---|
| Complex annotations: generics, `fun(...)`, table literals | `LuaSummaryTypeReader` reads every form (§3.2); generic calls are instantiated by R5 | TYPE-25-01, TYPE-25-03 |
| Library class members; outside-member globals | library and definition-library files are summarized by the same index and linked over `allScope` (§3.4) | TYPE-25-01, TYPE-25-02 |
| Recursion cuts in cyclic class graphs | there are none: classes are named atoms, tables are nodes (§3.3) | TYPE-25-02 |
| Dynamic `require(expr)` | stays `Unknown("dynamic-require")`, a deliberate deferral (risks-and-gaps, Technical Debt) | — |
| Writes through declared types (Risk 1.3) | rule I7 | TYPE-25-01 |
| Union against single kind; class against table | parity cases; the parity gate measures and classifies them (requirements TYPE-25-R-05) | TYPE-25-06 |
| Answers that depend on which cycle member is read first ([[MAINT-66]]) | deterministic SCC links (§3.3) over a project-wide graph (§3.4) | TYPE-25-02 |

### 3.7 Checking against linked exports
`LuaLinkedTypes` is the only bridge from the linker to `LuaType`. Under the switch:

| Today | Under the switch |
|---|---|
| `resolveModule(name, context)` | `LuaLinkedTypes.moduleType`: R1's module file, `LuaLinkService.export`, converted |
| `resolveGlobal(name, context)` | `LuaLinkedTypes.globalType`: `LuaLinkService.global(name)`, converted |
| `resolveType(name, context)` for a class or alias | `LuaLinkedTypes.classType`: `linkedClass(name)` converted by `toClassType`, with no guard, since a class's bases are cut to a DAG before conversion (Cycle cut, below); a name holding `<` keeps `resolveParameterized`, whose head comes back through this door |
| `functionTypeOf(decl)`, decl in another file | `LuaCrossFileTypes.valueTypeOf(decl, from)` → `LuaLinkedTypes.declarationType(decl)`: the `Declaration(fileOf(decl), LuaDeclPaths.pathOf(decl))` answer, converted; null when the path is null or `LuaDeclPaths.isCurrent` is false (the summary's declaration keys differ from the file's paths) |
| `functionTypeOf(decl)`, decl in the same file | unchanged: `forFile` serves the in-progress snapshot |
| `LuaMemberResolution.requiredModuleType`, `LuaMethodChainInlayHintProvider.inferredReturnNames`, `LuaParameterInlayHintsProvider` declaration reads, declaration in another file | `LuaLinkedTypes.moduleType`, or `LuaCrossFileTypes.valueTypeOf`; a same-file declaration stays on `forFile`; `inferredReturnNames` reads return slot 0 only |

**Conversion.** A door converts in the `LuaLinkSession` that answered it: `LuaLinkService.converted(key,
convert)` runs the key's own answer (`LuaLinkWatching.answerOf`) and then `convert(answer, session.reader)`,
inside the watch's read level when the watch is new. The watch renders the unconverted answer.

**Conversion cache.** Converted answers are cached on the `LuaLinkState` they were answered over, keyed by
`LuaExportKey`. The state is immutable, so a cached answer is valid exactly as long as its state is published, and
it is dropped with the state. `converted` first calls `refresh()`, so a hit is never served over a state an edit
has outdated; then a hit on the published state's cache is the answer, with no query. On a miss the query runs,
and its converted answer is stored in the cache of the state the query answered over (the state it published, or
the one it started from when it published none); when an entry is already there, that entry is the answer. So,
within one published state, every door call for a key returns the same instance, and every `LuaTypeReference` to a
class `n` resolves to the same `LuaClassType`. `LuaGraphType.fromLuaType`'s `visited` map and the `LuaClassType`
walks are keyed by instance, and a converted named table is a class whose base is a reference to its own name
(Per atom, below), so without that identity each resolution yields a new instance and those walks do not end
(executed: TYPE-25-05's plan, Executed before this plan). A linked snapshot build also keeps each door answer, by
key, for its duration (`LuaLinkedTypes.withinBuild`), so a class is one instance to that build's graph even across
the states its door misses publish, because each new state's cache starts empty while the build's read action
leaves every answer unchanged; the key is still reported on every call. Every reference held by a cached type, `context`
and `sourceElement` included, therefore lives no longer than the state, which the next source change replaces, as
today's `typeCache` entry lives until the next `PsiModificationTracker` tick (`LuaTypeReference.kt`, Lifetime). The converter
reads only through `reader.evalAt`, `reader.evalIn`, `reader.names`, `reader.fileOf` and `reader.classParts`, on a
node's fields, bases, index value, parameters, generic bounds and returns, and on a class's parts, which are the reads
§3.5's digest rendering and the class shape make, so a stored watch's reads cover its conversion. A part's base
arguments are read from its table's base terms, whose STRUCT_TABLE entry the shape records. The class rendering
holds base names, not arguments, so an edit that changes only a base's arguments moves the class digest only through
an inherited member's value; when none depends on them, a reader keeps the earlier arguments until another change
bumps it (BUG-151). A conversion calls no door and no `LuaLinkService` query: a class is a lazy `LuaTypeReference`,
resolved later through `resolveType` and so through `classType`.

**Cycle cut.** This paragraph is the rule's one home. `LuaClassType`'s `visited` sets restart at each
`LuaTypeReference` (`LuaStructuredTypes.kt:61`, `:82`, `:109`), so `getMembers`, `resolveMember` and
`isAssignableTo` on `@class A : B` / `@class B : A` recurse until the stack overflows: today's engine does so with
the switch off (TYPE-25-05's plan, Executed before this plan). Under the switch no converted class has a cyclic
base chain, because `classShape(n).bases` (Class shape, below) is already cut. The cut applies to a class's
`superTypes` only. Its members are the linker's flattened answer (`LuaLinkReader.classMembers`, which reaches
inherited members over the uncut bases and terminates on a cycle), so the cut changes no member set:
- The class-base graph has an edge `a → b` for each name `b` in `a`'s uncut bases.
- The edge `n → b` is dropped when `b` reaches `n` in that graph and `b < n` by `String.compareTo`.
- `b` reaches `n` exactly when the edge closes a cycle, so `n` and `b` share an SCC. Within an SCC only edges
  from a lower to a higher name survive, and those cannot form a cycle. An edge between SCCs is never dropped.

Every name `n`'s SCC is reachable from `n`, so the cut computed from `n`'s reachable bases equals the cut of the
whole graph. It depends only on the published state, never on which class was converted first. The state links
closures on demand and holds no complete class graph, so the cut is computed per class, inside the query that
answers `Class(n)`. It is stored with the state as part of that answer, which the conversion cache holds. The
reads it makes are the reachable classes' shape reads, so they are in `Class(n)`'s watch, and a change that
moves the cut changes `n`'s digest rendering.

The linked `resolveType` branch therefore has no guard and forces no resolution. `@class A : B` / `@class B : A`
keeps `A → B` and drops `B → A`: both `A` and `B` have members `a` and `b`; `A`'s `superTypes` is `[B]` and `B`'s is
empty, so `A.isAssignableTo(B)` is true and `B.isAssignableTo(A)` is false. A cyclic hierarchy is an error
in the source; what it loses is risks-and-gaps Gap 2.11's.

`toLuaType(value)` keeps a map from `LuaLinkAtom.key` to the `LuaType` it produced. A table registers its
placeholder before its fields are converted, as `LuaTypes.tableToLuaType` does, and a function registers
`LuaPrimitiveType.FUNCTION` until it is built, so a cyclic value converts to a cyclic object graph in one pass.
A value's atoms convert one by one, in atom order, into a set of distinct types: no type is
`LuaPrimitiveType.UNKNOWN`, one is that type, and several are a `LuaUnionType` of them in that order. Per atom:
- `Prim(k)` → `LuaPrimitiveType.PRIMITIVES[k]`; `thread` and `userdata`, which the bundled `builtin.lua` declares
  as classes, → `LuaTypeReference(k, context)`, the lazy class reference, so the conversion calls no door; any
  other `k` (`lightuserdata`) → `UNKNOWN`; `Unknown` → `UNKNOWN`.
- `Class(n, [])` → `LuaTypeReference(n, context)`; `Class(n, args)` → `LuaParameterizedType(LuaTypeReference(n,
  context), args.map(toLuaType))`, instantiated lazily (`LuaComplexTypes.kt:112`).
- A TABLE node `t` with members map `m`:
  - `names(t) = [n]` → `LuaClassType(n, superTypes = [LuaTypeReference(n, context)], localMembers = m)`. The
    reference brings the class's members and bases from every part; `m` holds `t`'s own fields, which win.
  - several names → a `LuaUnionType` of one such `LuaClassType` per name, in name order, sharing `m`.
  - no name, no fields, no bases, an index value `i` → `LuaArrayType(slotType(t, i))`.
  - otherwise → `LuaTableLiteralType(m)`; after its own fields, each base value's converted
    `LuaTableLiteralType` or `LuaClassType` members are added where `m` has no such name (a `LuaTypeReference` base
    is not expanded, since that would call a door).

  `m` holds, for each field `f` in name order, `LuaTypeMember(f, slotType(t, term), sourceElement)`, where
  `sourceElement` is the name of `sourceOf(value)`'s declaration inside its `LuaFuncName` (its `LuaFuncNameMethod`,
  else its last `LuaFuncNameProperty`), as the recursive engine's value route anchors a method, else `fieldTag(t, f)`
  (BUG-150). `slotType(t, term)` is `termType(t, term)` for a `Generic` or `Capture` term, so `T[]` and `{ k: T }`
  keep `T` while it is unbound, and `toLuaType(evalAt(t, term))` otherwise (BUG-151).
- A FUNCTION node with summary function `fn` → `LuaFunctionType(params, returnType, typeParameters,
  declaredSignature = fn.declaredSignature, implicitSelf = fn.implicitSelf, countsArguments)`: each
  `LuaSymParam(p, type, optional)` is `LuaParameter(p, type?.let { termType(site, it) } ?: UNKNOWN, isOptional =
  optional, isVararg = p == "...")`; `returnType` is
  `termType` of the first of `fn.declaredReturns ?: fn.inferredReturns`; with none, `LuaPrimitiveType.VOID` when
  `fn.declaredReturns` is non-null (a `fun()` that declares no return, as `TypeParser` reads it) and
  `LuaPrimitiveType.UNKNOWN` when it is null (no `---@return` and nothing inferred, as the recursive engine reads a
  method with no `---@return` and an empty body's return slot; BUG-155);
  `typeParameters` is `fn.generics` as `LuaGenericType(g, bound)`, `bound` the converted `fn.bounds[i]`, evaluated
  with `toLuaType`, so a bound naming a generic cannot recurse (BUG-151). `countsArguments` is `fn.paramTagged`
  and the node's file in project content and not in a library (`ProjectFileIndex`), the recursive
  engine's rule for BUG-38 (`LuaTypesVisitor.countsArguments`).
- `termType(site, term)`, `site` a file and an env (a node's, or a class part's file with the empty env): a
  `Generic` or `Capture` term whose evaluation is exactly `{Unknown("generic")}` (unbound)
  is `LuaGenericType(term.name, capture = term is Capture)`, a `Generic` of a function scope with that function's
  converted bound (BUG-151); a `LuaSymType.Union` is the `LuaUnionType` of its
  members' `termType`s; any other term is `toLuaType` of its evaluation.
- `sourceOf(value)` (risks-and-gaps Gap 2.2): for the first FUNCTION node atom of `value`, the element at offset
  `fileOf(ref).summary.locations.functions[ref.local]` of its file (`PsiManager.findFile` then `findElementAt`),
  its `LuaFuncDecl` ancestor-or-self when that starts at the offset, else null; null when `value` has no
  function node or `locateSources` is false (a test switch).
- `fieldTag(t, f)` (BUG-150): when `f` is in table `t`'s `declaredFields` and `locations.fields` holds its tag's
  offset, the `LuaCatsFieldTag` starting there, found as `sourceOf` finds a declaration; else null.

`toClassType(linked)`: when `linked.shape.alias` is non-null, `LuaAliasType(name, toLuaType(alias))`. Otherwise
`LuaClassType(name, superTypes, localMembers, typeParameters = shape.generics.names.map { LuaGenericType(it) },
methodTemplates)`, over `parts = classParts(n)`. `superTypes` is `shape.bases` in order, each a
`LuaTypeReference(b, context)`, or, when a part's base term is `ClassRef(b, args)` with arguments, the first such
part's `LuaParameterizedType(LuaTypeReference(b, context), args.map { termType((part's file, empty env), it) })`, so
`---@class S<X> : Base<X, string>` keeps `X` symbolic for `S<number>` to bind (BUG-151). `localMembers` holds, for
each `(f, value)` of `linked.members` in name order, `LuaTypeMember(f, type, sourceElement)`, where `type` is
`LuaGenericType(g)` when `shape.generics.fields[f] = g`, so a generic class instantiates
(`LuaGenericSubstitution.instantiate`), and `toLuaType(value)` otherwise; and `sourceElement` is `sourceOf(value)`,
the declaration, else `fieldTag` of the first part declaring `f` (BUG-150). A member no part holds (an inherited
one) whose `type` is `UNKNOWN` is left out when some `superTypes` entry is parameterized: the flattened answer
evaluated it with the class's generics unbound, and the parameterized base answers it with them bound (BUG-151). `methodTemplates` holds each `localMembers`
entry whose type is a `LuaFunctionType` with `declaredSignature` and non-empty `typeParameters`. What this
conversion does not carry is risks-and-gaps Gap 2.11.

**Class shape.** `LuaLinkReader.classShape(n)` computes a `LuaLinkedClass`'s shape in its session, over
`parts = eval.members.classParts(n)` (`LuaLinkMembers.kt:92`), the class's tables from every owner of `c:<n>`:
- `bases`: for each part `(file, table)` and each term `b` of `table.bases`, the atoms of
  `readOut(eval.eval(file, b, LuaGenericEnv.EMPTY))`; a `Class` atom gives its name, a TABLE `Node` gives
  `names(node)`. Names are kept first-seen, with duplicates and `n` itself dropped, so the
  `setmetatable(M, { __index = M })` idiom does not make a class its own base. Then the Cycle cut (above) drops
  each `b` with `b < n` that reaches `n`. Reachability is a breadth-first walk over the same uncut base lists of
  the names it meets, each computed once per call. `LuaLinkReader.uncutBases(name)` is this bullet before the
  cut.
- `generics.names`: the first non-empty `file.summary.classGenerics[n]` over the parts, else empty.
- `generics.fields`: each `(field, term)` of each part's `table.fields` with `term` a `LuaSymType.Generic` whose
  `scope == classScope(n)` (`LuaSymType.kt:106`), as `field → term.name`; the first part's entry wins.
- `alias`: R6's pre-filter as `classRef` runs it (`LuaLinkEval.kt:207-227`): for every file of
  `eval.inputs.files.owners("c:$n")`, an ALIAS read is recorded (`recordNamed(LuaLinkEntryKind.ALIAS, owner, n)`,
  made `internal`), then the owners whose `eval.cells.summaryOf(owner).summary.aliases` holds `n` are kept. None
  kept: null. Otherwise `readOut(eval.eval(first, LuaSymType.ClassRef(n, emptyList()), LuaGenericEnv.EMPTY))`,
  which is R6 with its cycle guard. Recording every owner, not only the alias holders, is what bumps the watch when
  an alias is added to a file that already owns the class name: that edit moves no OWNERS or CLASS entry.

The parity rendering writes the converted structure as text, with members in name order, for comparison with the
recursive engine only; digests use §3.5's rendering.

**Snapshot dependencies.** Both engines store their snapshot under `LuaTypesVisitor.KEY`. `forFile`'s provider
reads the switch when it computes, and again after (§4.1): under it, `LuaLinkedSnapshots.result` takes `generation =
refresh()`, builds the snapshot inside `LuaTypeSourceRecorder.recordingFor(psiFile)`, registers the frame in
`LuaTypeSourceRecorder.snapshotFrames` as `forFile` does today, and depends on `psiFile`,
`LuaLinkReadTracker(frame.linkKeys, generation)` (§3.5) and the target-modification tracker, and, when the build
recorded MAINT-69 index lookups, on `LuaSourceChangeTracker.lookupTrackerFor(frame)`: a callback's callee that
`LuaExpectedCallbackResolver` resolves by name is a read no link key covers (risks-and-gaps Gap 2.13), so the snapshot
follows the files answering those lookups and whether that set of files moves. A flip bumps the target
tracker (§4.1), so whatever the other engine stored is recomputed; one key keeps `forFile`'s in-progress and
retention handling, and the MAINT-60 sweep's prebuilt probe, engine-independent. `LuaTypeManagerImpl`'s answer
caches and type-door frames are bypassed: the link state and its conversion cache are the cache.

The keys ride the source frames `LuaTypeReference` already memoizes and replays (`LuaTypeReference.kt:43`, `:53`).
`LuaTypeSourceRecorder.SourceFrame` gains `linkKeys: MutableSet<LuaExportKey>`, copied by `absorb` and
`absorbCovered` and counted by `isEmpty`; `LuaTypeSourceRecorder.reportLinkKey(key)` adds a key to every open
frame. Every door reports its key before it consults the conversion cache, so a hit reports too. A reference
resolves inside a frame of its own and replays that frame on every read, so a reference resolved once, in an
earlier build or outside any build, still delivers `Class(n)` and the keys its resolution read to each later build
that reads through it. With the conversion cache, references are shared across every build over one state, so a key
recorded only on a reference's first resolution would leave every later build without it (risks-and-gaps Gap 2.4).
Each reported key was queried by a door, so each has a watch. A door in dumb mode returns before reporting anything;
the `DumbService` term of the tracker moves when indexing ends. With the switch off no door reports a key, and
`linkKeys` stays empty.

### 3.8 Threading, read actions and cancellation
- The indexer runs on the platform's indexing threads with the file's PSI from `FileContent.psiFile`,
  as `LuaCatsTypeNameIndex` does.
- Every `LuaLinkService` query and `refresh()` runs inside the caller's read action, and asserts that it
  holds one. Linking uses no write action and no lock; concurrent links meet at §3.5 step 6.
- In dumb mode, `LuaLinkedTypes` returns null, as `resolveType` and `resolveGlobal` do today, and
  `refresh()` returns without linking (§3.5).
- A `LuaLinkService` query returns null, meaning no answer, in dumb mode, for a file with no summary, for
  a declaration path its summary does not hold, and for a class name with no owner of `c:<name>`; every
  other query returns its linked value, `Unknown` atoms included. An uncommitted document needs no gate:
  its PSI and its index entry are the same committed version (DR-03).
- `ProgressManager.checkCanceled()` runs before each fixpoint pass, each SCC, each closure step and each
  re-evaluation under a non-empty env (§3.3 Cells). A
  `ProcessCanceledException` propagates, and the published state is unchanged.
- The conversion cache (§3.7) is read and written inside the caller's read action, with a
  `ConcurrentHashMap` per state; two threads that miss on one key both convert, and the first stored entry is
  what both return.
- `LuaTypeReference` keeps its synchronized `by lazy` (`LuaTypeReference.kt:43`). A reference the converter made
  is shared, through the conversion cache, by every thread reading the state, so its lock is the one that could
  deadlock. While a thread holds it, the lazy body runs `resolveType(n)`, then `classType(n)`, then a cache hit or
  one query and its conversion. None of these reads a `LuaTypeReference`, and none waits for another thread:
  - the conversion calls no door (§3.7);
  - the linked branch forces no base, because bases are cut before conversion (§3.7, Cycle cut);
  - the cache is a `ConcurrentHashMap.putIfAbsent`, and publication is a `compareAndSet`;
  - neither holds a lock while it calls out.

  So a holder of a converter reference's lock takes no other lock and always finishes, and no wait-for cycle can
  form. A guard plus forced bases inside the lazy is what would deadlock: two threads would each hold one
  reference of a cyclic pair and wait on the other's. `LazyThreadSafetyMode.PUBLICATION` is not needed, and it
  would change the switch-off engine's concurrency.
- No new EDT work: the linker runs wherever the snapshot build runs today. The one EDT task is a flip's daemon
  restart (§4.1): `LuaTypeEngineSwitch.isLinked()` runs wherever `forFile` runs, often inside a read action and
  inside a `CachedValue` provider, so it never restarts the daemon itself. It schedules
  `ApplicationManager.getApplication().invokeLater({ DaemonCodeAnalyzer.getInstance(p).restart(reason) },
  p.disposed)` per project, as `LuaRockspecTrustListener.kt:17-20` schedules its restart, with the
  non-deprecated `restart(Object reason)` (`DaemonCodeAnalyzer.java:64`; the no-argument `restart()` at `:55` is
  `@Deprecated`).

## 4. Migration

### 4.1 The switch
`<registryKey key="lunar.types.linkedEngine" defaultValue="false" restartRequired="false"
description="Type engine: answer cross-file types from linked summaries"/>` in `plugin.xml`. Tests set it
with `Registry.get("lunar.types.linkedEngine").setValue(true, testRootDisposable)`; a test JVM started with the
system property `lunar.types.linkedEngine=true` (`-PlinkedEngine`) reads it on (DR-15). **Flip detection.**
`LuaTypeEngineSwitch.isLinked()` compares the registry value with the last value it stored. On a difference it
first increments `LuaProjectSettings`' `targetModificationTracker` for every open project, so every snapshot
rebuilds under the new engine, and schedules a restart of each project's `DaemonCodeAnalyzer` on the EDT (§3.8),
so open editors re-highlight; only then does it store the new value. A thread that finds the stored value already equal to the registry's returns
without bumping, and it can find it equal only after some thread has bumped. `forFile` calls `isLinked()` before it
consults the cache, so every `forFile` that answers under the new value reads the cache after the bump, with no
registry listener to deliver. Two threads that both see the difference both bump, which costs one extra
recomputation. A build already running when the flip lands would otherwise be stored as current, because
`CachedValueBase` stamps the dependencies after computing (`CachedValueBase.java:50-52`), after the bump; so
`forFile`'s provider reads the switch again after the build and, when it changed, stores the result with
`ModificationTracker.EVER_CHANGED`, which the next read recomputes. Both engines stay complete and selectable until TYPE-25-06.

### 4.2 The parity measure
The parity measurement is TYPE-25-06's acceptance gate (DR-11). It runs both engines over the type corpus at
one commit, with the sweeps that already exist plus one opt-in findings probe (the plan's Phase 2 builds the
tooling, and its Phase 3 names each run and its output):
- **Exports.** DR-02's paths, compared as DR-02 compared them (kinds at depth 2), by the link export sweep
  (`-PwithLinkSweep`), so requirement TYPE-25-R-05(a) is on DR-02's scale. The sweep also lists each mismatched
  path, which is the population the sample is drawn from.
- **Findings.** Per file, the errors digest the MAINT-60 sweep records, under each engine; every file
  whose digest differs is read again by the findings probe (`-PwithLinkParity`) under each engine, and its
  user-visible findings (severity other than `HYPOTHESIS`, which is not a diagnostic, `LuaTypeGraph.kt:1615`)
  that differ form TYPE-25-R-05(b)'s population.
- **Corpus baselines.** `-PwithCorpus` under each engine. A changed baseline line is expanded to the corpus
  findings that differ between the engines' runs; TYPE-25-R-05(c)'s population is those findings, sampled as (b)'s
  is.
- **Speed.** The MAINT-60 sweep (`LuaSnapshotCostSweepTest`) with the switch on.

**Samples.** Each sample is drawn uniformly with `java.util.Random(25)` from the sorted population it
names in TYPE-25-R-05. The engine-error exclusion of (a) is the mismatch count times the **lower** bound
of the 95% Wilson interval of the sample's engine-wrong share, so sampling error can only shrink the
exclusion.

**Classification.** Each sampled export path, sampled differing finding and sampled corpus finding gets exactly one
class, decided by tracing the value to source lines under Lua semantics and citing them:
`engine-wrong` (the linked answer is right, the recursive one wrong), `linked-wrong` (the reverse),
`both-wrong`, or `equivalent` (both denote the same values). A row with no cited source line is
`linked-wrong`. The classifier is the Step 9 reviewer of TYPE-25-06's PR, who did not implement
TYPE-25-02 or TYPE-25-05. The gate's thresholds are requirement TYPE-25-R-05.

### 4.3 Cutover
All surfaces cut over together, because they all read through the doors of §3.7: inlay hints,
completion, navigation (member and colon-call resolution), diagnostics (the type inspections) and
documentation. There is no per-surface switch: a surface on one engine and its inspection on the other
would disagree in front of the user. Once DR-11 passes, TYPE-25-06 changes `defaultValue` to `true`, re-records the
corpus baselines with a sample of their changed findings classified (§4.2), and verifies each surface live.

### 4.4 Deletion
Deletion is the second half of TYPE-25-06, after the default is on. It removes the switch and, with it:
- `LuaTypeSourceRecorder`, except what linked snapshots record their keys and lookups through (§3.7 Snapshot
  dependencies): `SourceFrame` with `linkKeys` and `lookups` only, the frame stack, `recording`, `recordingFor`,
  `replay`, `reportLinkKey`, `reportLookup` and `snapshotFrames`; and `LuaDoorRead`;
- every part of `LuaSourceChangeTracker` except `fileChanged`, `structureChanged`, `countOf`, `counts` and
  `structureCount`, the fields `fileCounters` and `structureEpoch` that those methods read, and `totalCount` with its
  `total` field, which `LuaLinkRefresh` reads as the change total of §3.5 step 1 (`LuaLinkRefresh.kt:25`), and the
  lookup tracker (`lookupTrackerFor` and what it uses; the plan's Phase 6 names each);
- `LuaTypeFingerprint`;
- in `LuaTypeManagerImpl`: `CachedAnswer`, the answer caches (`typeCache`, `moduleCache`, `globalCache`),
  `recordInto`, `reportTypeAnswer`, `typeFingerprint`, `getModuleType`, `classExportOf`, `typeOfGlobalIn`,
  `globalTypeIn`, `materializeClass`, `materializeUnhostedClass` and the method-collection helpers they alone use
  (the plan's Phase 6 names each);
- in `LuaTypesSnapshot`: `isPinnable`, `churnDependencyFor`, and the in-progress reporting in `forFile`
  (the same-file `inProgressSnapshot` guard stays);
- `LuaSnapshotRetention`, whose purpose was keeping other files' snapshots alive for readers;
- `LuaFileStub.exportedTypeString` and its builder in `LuaFileElementType`, with a stub version bump,
  after rewiring its reader `LuaExportStyleDetector.kt:32`;
- the tests that assert the removed mechanisms.

`LuaImplicitFields` and `LuaFileDeclarationScan` are deleted too: only `LuaTypeManagerImpl`'s deleted code calls
them (the plan's Phase 6 has the grep).

## 5. Data Flow

### Example 1: a cycle, read in either order
`a.lua`: `local b = require("b"); local M = { name = "a" }; M.other = b.name; return M`.
`b.lua`: the same with the names swapped. Both summaries have a `Require` hole. The graph has one SCC
`{a, b}`, linked in URL order. In pass 1, `a`'s `b.name` reads `b`'s still-empty export, so `a.M.other` stays
empty; `b`'s `a.name` reads `a`'s export, just evaluated, so `b.M.other = {Prim(string)}`. Pass 2 gives
`a.M.other = {Prim(string)}`; pass 3 changes nothing. Reading `a` first or `b` first gives the same state.

### Example 2: a body edit
The user types `local _ = 0;` inside a function body in `util.lua`. `fileChanged` bumps `util.lua`'s
counter. The next snapshot read of a reader calls `refresh()`; step 2 finds `util.lua` changed and reads its
summary. The new local is reachable from no root, so canonical form drops it; the offsets that moved are
in `locations`, outside the digest. The digest is equal (cutoff 1), so nothing is seeded and no watch is bumped, and the
reader's snapshot stays cached. Only `util.lua`'s own snapshot rebuilds, because it depends on its own
`psiFile`.

## 6. Edge Cases
- **A file with no summary** (not a Lua file, or excluded): R1 skips it; it owns no global or class.
- **Two `@class` parts with the same name in a project and a library** ([[BUG-136]]): parts are merged by
  the declared class name, never by the host local's name, so `love.Object` and `Object` stay apart.
- **A global assigned in both a project file and a stdlib stub** (BUG-427): R2 takes project owners
  only.
- **A declaration inside a function body** (a local there): it has no path, so `declarationType` is null;
  no other file can name it.

## 7. Integration Points
`plugin.xml`:
- `<fileBasedIndex implementation="net.internetisalie.lunar.lang.indexing.LuaSummaryIndex"/>` (TYPE-25-01);
- `<projectService serviceImplementation="net.internetisalie.lunar.lang.psi.types.link.LuaLinkService"/>`
  (TYPE-25-02);
- the `registryKey` of §4.1 (TYPE-25-05), removed by TYPE-25-06.

## 8. Requirement Coverage
| Requirement | Section |
|---|---|
| TYPE-25-R-01 | §3.1, §3.2 |
| TYPE-25-R-02 | §3.3, §3.4 |
| TYPE-25-R-03 | §3.7 |
| TYPE-25-R-04, TYPE-25-R-13 | §3.1 (canonical form, digest), §3.5 |
| TYPE-25-R-05 | §4.2 (DR-11) |
| TYPE-25-R-06 | §4.1 |
| TYPE-25-R-07 | §4.3, §3.7 |
| TYPE-25-R-08 | §4.4 |
| TYPE-25-R-09 | §3.5, §4.2 |
| TYPE-25-R-10 | §3.5, §3.8 |
| TYPE-25-R-11 | §3.6 |

## 9. Alternatives Considered
- **Summaries in the stub tree.** The file stub could carry the summary, as it carries
  `exportedTypeString`. Rejected: a summary is per file, while stubs are per stubbed element; any change to
  the format would bump the stub version and re-index every stub index; and LuaCATS tags are not stubbed.
- **Summaries in a `CachedValue` on each `PsiFile`.** Rejected: linking would parse every file in the
  closure, which costs several times the index time (DR-01), and the index persists across restarts.
- **Depth-bounded materialisation with memoised cuts** (the prototypes' linker). Rejected: its answers
  depend on traversal order inside cyclic class graphs, and its cost on druid is a large share of a
  cold build (DR-02).
- **Owners from the existing name indexes** (`LuaGlobalAssignmentIndex`, `LuaCatsTypeNameIndex`).
  Rejected: their owner definitions differ from the summarizer's (§1, Prior Art), so the graph would
  miss owners that a summary declares.
- **Order-independent linking inside an SCC.** Not claimed. The link's rules are monotone (§3.3: the union
  join, monotone instantiation, the empty fallback; below `MAX_COMBINATIONS`, and a relink whose re-derivation crosses it drops (§3.5)), but the in-cell cuts (`HOLE_DEPTH`, R3's member stack, R6's
  alias stack) depend on evaluation order, so the canonical order stays and the settle covers what a pass
  history leaves (§3.3, Settling an SCC). Removing the cuts would need another bound on re-evaluation.
  TYPE-25-R-02 requires determinism (§3.3); DR-05 measures the gap.

## 10. Open Questions
None. Each measurement the design depends on is a DR in [risks-and-gaps.md](risks-and-gaps.md).
