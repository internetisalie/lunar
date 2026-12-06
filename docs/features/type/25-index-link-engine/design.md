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
| `LuaSourceChangePreprocessor` → `LuaSourceChangeTracker.fileChanged` / `structureChanged` / `countOf` / `structureCount`, plus a new `counts(): Map<String, Long>` | **reused** as the linker's dirty signal (§3.5). The rest of `LuaSourceChangeTracker` is deleted (§4.4) |
| `LuaSnapshotBuildMeter.sink` | **mirrored** by `LuaLinkMeter.sink`, the test observable for relinks |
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
| `LuaLinkState` | immutable class | linked SCCs, graph, summary digests and key sets, export versions | TYPE-25-04 |
| `LuaLinkMeter` | internal object | `@Volatile var sink: ((IntArray) -> Unit)?`, called with an SCC's file ids each time that SCC is linked | TYPE-25-02 |
| `LuaLinkService` | project service | `fun export(file: VirtualFile): LuaLinkValue?`; `fun global(name: String): LuaLinkValue?`; `fun linkedClass(name: String): LuaLinkedClass?`; `fun declaration(file: VirtualFile, path: String): LuaLinkValue?`; `fun refresh(file: VirtualFile)`; `fun readTracker(keys: Set<LuaExportKey>): ModificationTracker`; `@TestOnly fun linkedFileIds(): IntArray` | TYPE-25-02, TYPE-25-04 |
| `LuaCallArgs`, `LuaBindCallee` | internal classes `(file: LuaLinkFile?, env: LuaGenericEnv, leading: List<LuaLinkValue>, terms: List<LuaSymType>)` with `withLeading(value)` and `NONE`, a call's self-inclusive arguments; `(file: LuaLinkFile, function: LuaSymFunction)`, a called function | read by R5 (§3.3 R4, Receiver alignment) | TYPE-25-03 |
| `LuaHoleKey` | internal data class `(fileId: Int, term: LuaSymType, envKey: String)`, `term` compared by identity | the key of a recorded re-evaluation (§3.3 Cells) | TYPE-25-03 |
| `LuaGenericBinder`, `LuaBindArg`, `LuaBindResult` | internal class, one per `LuaLinkEval` (it reads a table argument's members and calls a function argument); data class `(value: LuaLinkValue, literal: String?)`; class `(bound: Map<String, LuaLinkValue>, pending: Set<String>)` | `fun bind(callee: LuaBindCallee, args: LuaCallArgs): LuaBindResult`; `fun mentioned(file: LuaLinkFile, term: LuaSymType): Set<String>`; `fun mentionedByValue(file: LuaLinkFile, term: LuaSymType): Set<String>` (§3.3 R5) | TYPE-25-03 |
| `LuaExportKey` | sealed class: `Module(fileId)`, `Global(name)`, `Class(name)`, `Declaration(fileId, path: String)`, `Patch(key: String, path: List<String>)` | — | TYPE-25-04 |
| `LuaLinkReadTracker` | `ModificationTracker` | `getModificationCount()` (§3.5) | TYPE-25-04 |
| `LuaLinkedTypeConverter` | internal class, one per conversion | `fun toLuaType(value: LuaLinkValue): LuaType` | TYPE-25-05 |
| `LuaLinkedTypes` | object | `fun moduleType(name: String, context: PsiElement): LuaType?`; `fun globalType(name: String, context: PsiElement): LuaType?`; `fun classType(name: String, context: PsiElement): LuaType?`; `fun declarationType(decl: PsiElement): LuaType?` | TYPE-25-05 |
| `LuaTypeEngineSwitch` | object | `fun isLinked(): Boolean` = `Registry.is("lunar.types.linkedEngine")` | TYPE-25-05 |

TYPE-25-01's internal helpers (`LuaCanonicalForm`, `LuaRawSummary` with its raw nodes, and the
summarizer's statement and expression halves) are defined in its detailed plan.

Fields-only holders seen only in these signatures (`LuaSummaryTypeScope`, `NodeKind`, `LuaLinkScc`,
`LuaLinkInputs`, `LuaLinkedScc`, `LuaLinkedClass`) are defined by the owning story's detailed plan.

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
indexValue: LuaSymType?, nameFromBase: Int, methodPart: Boolean)`. `nameFromBase` is the index of the
base whose class names an unnamed table takes (−1 for none). `methodPart` marks a part that holds only
members attached to a class by name.

`LuaSymFunction(local, generics: List<String>, params: List<LuaSymParam>, declaredReturns:
List<LuaSymType>?, inferredReturns: List<LuaSymType>, declaredSignature: Boolean, implicitSelf: Boolean)`.
Return lists are per slot. `implicitSelf` is true for a function declared `function a:m()`, whose `params`
exclude `self`; TYPE-25-03 adds it. `inferredReturns[i]` is the `Union` of slot `i` over every `return` in the body.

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
`LuaSummaryLocations(tables: IntArray, functions: IntArray)` holds the start offset of each table and
function by local id: a table's constructor (or the call that makes it, or the comment that names its class), a function's declaration or function expression (its `function` keyword for an expression), a function type's `fun`, and -1 for a class part made by a write. It is the only place a summary holds an offset.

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
deferred I5 write. Canonical numbering and serialization are one further walk, over the summary, not the PSI.

Rules, each one an engine behaviour the summary must keep:

| Rule | Source construct | Summary |
|---|---|---|
| I1 | `return e` at top level | `export` gets slot 0 of `e` |
| I2 | `local x = e`, `x = e`, `function x()`, Lua 5.5 `global x = e` and `global function x()` (`LuaGlobalVarDecl`, `LuaGlobalFuncDecl`) | the variable's cell gets `e`; the 5.5 forms always make a `globals` entry; a variable stays a `VarRef` in every expression that reads it (it is never folded into its value). A free name not declared in the file becomes `Global(name)` on read and a `globals` entry on write |
| I3 | `{ k = v, ... }` | a `LuaSymTable` with those fields; positional values join `indexValue` |
| I4 | `---@class C: A, B<T>` with `@field`s, hosted or bare | the annotated table (or a new table inheriting the host's non-table value) gets `className = C`, bases `ClassRef(A)`, `ClassRef(B, [T])`, fields from `LuaCatsDeclarations.fieldMembers`; listed in `classParts[C]` |
| I5 | `function C:m`, `function C.f`, `C.x = v`, `self.x = v` in a method of C | the field joins C's table when C names an in-file table. When `C` is not declared in the file, the write is a class part **only if** the file has a `---@class` tag whose `LuaCatsDeclarations.classHeadName` is `C`: then a `methodPart` table for class C, listed in `classParts[C]`. Otherwise it is a `pg:C` patch (I12). Whether `C` is declared is decided at the write, during the walk: `C` is declared when a local `C` is in scope or `C`'s variable has a table value written before the write. The `@class` test reads only the file's own text, and is decided after the walk from the heads it collected. Every direct member write rooted at `C` is deferred this way, whatever form it takes (`function C:m`, `C.x = v`, `self.x = v`); a deeper write such as `C.a.b = v` is always a `pg:C` patch, and the patches that were not class parts are added after the walk, in walk order |
| I6 | `X:extend()`, `:derive()`, `:inherit()`, `:new_class()`, `:subclass()`; `Class(Base)`, `class("Name", Base)`, `subClass(Base)`; `setmetatable(t, mt)` | a table inheriting `X`, the first non-string, non-constructor argument, or `Field(mt, "__index")`; `nameFromBase` points at that base. A table-constructor argument (`Class{ ... }`, `class("N", Base, { ... })`) holds the class's members and is the class table itself, walked like any table, so its methods and writes appear; every non-string argument is walked in source order, and the first one that is not a table constructor is the base |
| I7 | `p.k = v` where `p` is declared `---@param p C` or `---@type C` | attached to class C as a `methodPart` **only if** `v` is a function definition, or `p` is `self` inside a method of C. Otherwise it is a `pc:C` patch (I12), seen only through reads rooted at a `C`-typed variable, never as a class member (Risk 1.3) |
| I8 | `---@type T`, `---@return T`, `---@param p T`, `---@alias N T` | `LuaSummaryTypeReader.read` of the tag's `LuaCatsType`: a declared type replaces the inferred one, as the engine's declaration wins |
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
a cell, so its record is never cleared; it reads only published cells, which do not change.

**Evaluation.** `eval(t, env)` maps a `LuaSymType` to a `LuaLinkValue` using the current cell values:

| `t` | `eval(t, env)` |
|---|---|
| `Prim`, `Str`, `Unknown` | the atom (`Str` gives `Prim(string)`) |
| `TableRef`, `FunctionRef` | `Node(ref, env)` |
| `VarRef(v)` | the cell of `v`; but when `env` binds a name that `v`'s terms mention by value (R5's `mentionedByValue`), the union of `v`'s terms evaluated under `env`, re-evaluated as Cells states |
| `ClassRef(n, args)` | the alias target if `n` is an alias (R6); else `Class(n, args.map(eval))` |
| `Generic(n, s)`, `Capture(n, s)` | `env[n@s]`, or `Unknown("generic")` if unbound |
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
    owner of `c:n`: if any part has `k`, the join of those parts' `fields[k]`, one contribution per part;
    else the join over every part's bases, one contribution per base as above;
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
    `LuaBindArg(value = {t}, literal = null)`;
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
  so that name stays unbound and evaluates to `Unknown("generic")`, as without R5.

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

**Joining contributors: a known value absorbs `Unknown`.** R2, R3 and R4 each take one answer from
several alternative sources: a global's owners, a class's parts and bases, a callable table's instance
and its `__call`. Each source gives one contribution, and the contributions are joined so:
- a contribution whose atoms are all `Unknown` is dropped when another contribution has a known
  (non-`Unknown`) atom; an empty contribution contributes nothing;
- if no contribution has a known atom, the union of the contributions is kept, so a member with only
  `Unknown` sources is `Unknown`;
- the known contributions join by set union, so a genuine conflict between two known values (`number`
  from one base, `string` from another) gives both;
- a contribution that holds known atoms keeps its own `Unknown` atoms.

So a base that cannot be resolved (`Class(X)` on an external global) or is opaque (`setmetatable`'s
declared `table` return, taken as a base by rule I4) adds nothing to a member another base declares.
The join is applied where the rule is evaluated. A cell still joins its evaluations by set union, so an
`Unknown` evaluated in an earlier pass, before a known contribution was available, stays in the cell.

The engine resolves several choices first-wins: the first owner of a global, the first base with the
member, the instance over `__call`, a later write over an inherited field. Here each is the join above,
or a patch seen only through its root. DR-09 measures what that changes against the engine; its round 1
measured a plain union, which failed on R3.

**Linking an SCC.** An SCC is linked from scratch, always as one unit: every cell starts empty, the
upstream SCCs' final cells are inputs, and the cells are evaluated in one canonical order, sorted by
`(file URL, cell id)`; a file's cells are numbered variables by canonical id, then the export, globals by
name, hole entries in term-table order (one cell per entry, shared by every parent of that entry), then patches in order. Repeat full passes in that order until a pass changes nothing. Cells only grow
over a finite universe, so this ends; if 64 passes do not, every cell that changed in the last pass gets
`Unknown("link-cap")` added. `ProgressManager.checkCanceled()` runs before each pass. There is no
depth-bounded expansion and no recursion cut: a recursive class is a `Class` atom whose members refer
back to it by name, and a recursive table is a node whose field holds its own `Node` atom.

**Determinism (TYPE-25-R-02).** An SCC's link reads only its own summaries, the upstream SCCs' final
cells (every rule reads along an edge, §3.4), and the order above, which depends only on URLs and
canonical cell ids. So its result is a function of its summaries and its upstream SCCs' results. The
graph is a function of the link inputs (§3.4), so by induction in topological order every SCC's result
is fixed by those inputs, whatever order queries arrive in and whatever was linked before. The rules
are not claimed monotone (an atom can carry a value, as `Node(ref, env)` does), so another evaluation
order inside an SCC may give another result; DR-05 measures how often, and gates only determinism.

### 3.4 The file graph
The graph is defined over **every** file with a summary in `GlobalSearchScope.allScope(project)`, so
library and definition-library files are linked like project files. A query links only the part
reachable from its file, and that part's SCCs are the graph's SCCs.

**Keys.** For each file, `LuaSummaryIndex` emits `#` → `LuaSummaryEntry.Summary(summary)` (`Owner` instead when the walk overflowed the indexing thread's stack, which is logged: that outcome depends on the stack size, and the file then has no summary), and
`LuaSummaryEntry.Owner` under:
- `g:<name>` for each `globals` key; `c:<name>` for each `classParts` and `aliases` key;
- for each patch, by the root of its target: `p:<module>` for `Require(module)`, `pg:<name>` for
  `Global(name)`, `pc:<class>` for a variable declared `---@type <class>` or `---@param p <class>`.

`LuaSummaries.of` reads `getFileData(NAME, file, project)["#"]` (DR-03: the committed document's entry).
`LuaSummaries.owners(key)` is `FileBasedIndex.getContainingFiles(NAME, key, allScope(project))` sorted
by URL. Owners are exactly the files whose summary declares the name or carries the patch. A `p:` key is the module string as written, so two spellings of one module do not match.

**Wants.** A summary wants, for every occurrence in its roots and reachable nodes: for `Require(m)`, module
`m` and key `p:m`; for `Global(g)`, `g:g` and `pg:g`; for `ClassRef(n)`, a table's `className = n` and a
`---@type`/`---@param` class root, `c:n` and `pc:n`; for `Str(v)`, `c:v`. Every summary also wants
`c:string`, for R3 on `Prim(string)`.

**Edges** go from a file to R1's module file for each wanted module, and to every file of `owners(key)`
for each wanted key. A patch's cell belongs to the patcher, and every reader whose chain can match it
wants its key, so it reads the cell along an edge, after the patcher's SCC is final or inside it.

**Closure and SCCs.** A query's closure is a breadth-first walk from the queried file over the edges.
SCCs are Tarjan's algorithm over the closure, iterative, with neighbours visited in URL order.

**Link inputs.** The graph and R1/R2 are functions of the summaries and of: `PathConfiguration
.getProjectSourcePathPatterns(project)` (R1), `ProjectRootManager.getInstance(project)`'s modification
count (R1, R2's content test) and `LuaProjectSettings`' `targetModificationTracker`. `LuaLinkState`
stores them; when any differs at a query, every linked SCC is dropped, every key's version is
bumped, and the closure relinks.

### 3.5 Incremental relink
`LuaLinkState` holds: per linked file, its summary digest, owned and wanted key sets, and the
`countOf(url)` it saw; per SCC, its member set, its sorted member-URL list, its edges, its linked cells and a digest per
`LuaExportKey` it defines; a `Long` version per key; the link inputs (§3.4); and the last
`structureCount()` it saw. An SCC defines `Module(f)` and `Declaration(f, path)` for each member `f`,
`Global(g)` for each global a member owns, `Class(n)` for each class with a part in a member, and
`Patch(key, path)` for each patch a member carries; a reader of a matching chain (R7) records `Patch`.

`refresh(file)` and every query run these steps; `linkedClass(name)` uses the closures of the owners of
`c:name`:
1. **Changes.** If `structureCount()` moved, every file in the state is changed. Otherwise the changed
   files are the URLs in `LuaSourceChangeTracker.counts()` whose count differs from the state's, project-wide.
   **Cutoff 1:** a changed file whose `digestOf(LuaSummaries.of(file))` equals its stored digest is clean
   again; a file with no stored digest stays changed. On a structure move, every file whose count moved is
   recorded too.
2. **Graph rebuild.** Rebuild the graph of every file in the state (wants to owners, R1, SCCs: index reads
   only) when the structure count moved (a file created, deleted, moved, or changed on disk unloaded), a
   changed file's owned or wanted key set differs, or a changed file absent from the state owns a key. The
   state then records every changed file's count and key sets, linked or not. Every SCC whose member set,
   edges or sorted member-URL list changed is stale, so a rename or move inside an SCC relinks it.
3. **Stale.** Every SCC containing a file whose digest changed is stale. Other SCCs keep their values.
4. **Relink.** Relink the stale SCCs of the queried closure in topological order (§3.3); stale SCCs
   outside it stay marked. `LuaLinkMeter.sink` is called once per SCC linked.
5. **Cutoff 2.** After relinking an SCC, compare each key's digest with the previous. A changed key's
   version is bumped, and so is the version of a key the SCC defined before and no longer defines; every
   SCC with an edge into the relinked SCC is stale. Staleness travels along
   edges, patch-read edges included; an unchanged key propagates nothing.
6. **Publish.** Build the new state aside and publish it with `compareAndSet` on an `AtomicReference`.
   The loser repeats steps 1 to 6 from the winner's state, checking cancellation before each attempt. A
   cancelled relink publishes nothing.

Leaks this rule closes: a file outside a reader's closure gaining `g = true` changes its owned keys
(step 2); a created `u.lua` moves the structure count, so R1 is re-resolved (step 2); an unloaded file
changed on disk moves the stored structure count, so the next refresh, whatever its closure, re-digests
every file (step 1); renaming `a.lua` to `z.lua` inside a cycle formed only by globals or classes changes
the SCC's member-URL list, so it relinks in the new order (step 2). TYPE-25-R-13 tests the result.
TYPE-25-04 may replace the full rebuild with an incremental graph update only behind DR-07, DR-08 and
the same test.

An export digest is SHA-256 over the key's **digest rendering**: its atoms in canonical order, and
for each reachable table or function node its fields, bases, parameters and returns, followed through
nodes with a visited set and no depth limit, numbered in first-visit order. A `Class` atom renders as
its name and arguments only, because a reader of a class's members records `LuaExportKey.Class`.

**The read tracker never links.** `LuaLinkReadTracker(keys)` is the dependency a snapshot records under
the switch. `getModificationCount()` returns the sum of the published versions of its keys, plus
`structureCount()`, plus `DumbService.getInstance(project).modificationTracker.modificationCount`. It
reads the published `LuaLinkState` only: it does no linking, no index read and no `checkCanceled()`, so
it cannot throw. It holds keys and longs only. The relink that moves versions runs before the
`CachedValue` is consulted: under the switch, `LuaTypesSnapshot.forFile` calls
`LuaLinkService.refresh(file)` and then `CachedValuesManager.getCachedValue`, both in the caller's read
action.

`refresh(file)` in dumb mode, or when `LuaSummaries.of` throws `IndexNotReadyException`, publishes nothing
and returns; the snapshot then answers from the published state, and the `DumbService` term moves when
indexing ends, which rebuilds it. A `ProcessCanceledException` in `refresh(file)` publishes nothing and
propagates to the snapshot read, which the platform retries.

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
| `resolveType(name, context)` for a class or alias | `LuaLinkedTypes.classType`: `linkedClass(name)` converted to a `LuaClassType` with `superTypes`, members, `typeParameters` and `methodTemplates`; an alias converts its target |
| `functionTypeOf(decl)`, decl in another file | `LuaLinkedTypes.declarationType(decl)`: `LuaLinkService.declaration(fileOf(decl), LuaDeclPaths.pathOf(decl))`, converted; null when the path is null |
| `functionTypeOf(decl)`, decl in the same file | unchanged: `forFile` serves the in-progress snapshot |
| `LuaMemberResolution.requiredModuleType`, `LuaMethodChainInlayHintProvider.inferredReturnNames`, `LuaParameterInlayHintsProvider` declaration reads, declaration in another file | `LuaLinkedTypes.moduleType` or `declarationType`; a same-file declaration stays on `forFile` |

**Conversion.** `LuaLinkedTypeConverter` keeps a map from atom to the `LuaType` it produced, and
registers each table placeholder before filling its members, as `LuaTypes.tableToLuaType` does, so a
cyclic value converts to a cyclic object graph in one pass:
- `Prim` → the matching `LuaPrimitiveType` constant;
- a table node → `LuaClassType` named `n` when `names(t) = {n}`; a `LuaUnionType` of one `LuaClassType`
  per name, in name order, when it has several; else `LuaTableLiteralType`;
- a function node → `LuaFunctionType` with `declaredSignature` copied;
- `Class(n, args)` → `LuaTypeReference(n)`, instantiated by `LuaGenericSubstitution.instantiate` when
  `args` is non-empty, so class members are resolved lazily through `classType`;
- several atoms → `LuaUnionType`;
- `Unknown`, or an empty value → `LuaPrimitiveType.UNKNOWN`.

A member's `sourceElement` is found from `locations` (risks-and-gaps Gap 2.2). The **parity rendering**
writes the converted structure as text, with members in name order, for comparison with the recursive
engine only; digests use §3.5's rendering.

**Snapshot dependencies.** Under the switch, `LuaTypesSnapshot.forFile` records the `LuaExportKey`s that
its build read and depends on `psiFile`, `LuaLinkReadTracker(keys)` and the target-modification tracker.
It does not open a `LuaTypeSourceRecorder` frame. `LuaTypeManagerImpl`'s answer caches are bypassed,
because the link state is the cache.

### 3.8 Threading, read actions and cancellation
- The indexer runs on the platform's indexing threads with the file's PSI from `FileContent.psiFile`,
  as `LuaCatsTypeNameIndex` does.
- Every `LuaLinkService` query and `refresh(file)` runs inside the caller's read action, and asserts that it
  holds one. Linking uses no write action and no lock; concurrent links meet at §3.5 step 6.
- In dumb mode, `LuaLinkedTypes` returns null, as `resolveType` and `resolveGlobal` do today, and
  `refresh(file)` returns without linking (§3.5).
- A `LuaLinkService` query returns null, meaning no answer, in dumb mode, for a file with no summary, for
  a declaration path its summary does not hold, and for a class name with no owner of `c:<name>`; every
  other query returns its linked value, `Unknown` atoms included. An uncommitted document needs no gate:
  its PSI and its index entry are the same committed version (DR-03).
- `ProgressManager.checkCanceled()` runs before each fixpoint pass, each SCC, each closure step and each
  re-evaluation under a non-empty env (§3.3 Cells). A
  `ProcessCanceledException` propagates, and the published state is unchanged.
- No new EDT work: the linker runs wherever the snapshot build runs today.

## 4. Migration

### 4.1 The switch
`<registryKey key="lunar.types.linkedEngine" defaultValue="false" restartRequired="false"
description="Type engine: answer cross-file types from linked summaries"/>` in `plugin.xml`. Tests set it
with `Registry.get("lunar.types.linkedEngine").setValue(true, testRootDisposable)`. Changing the value
increments `LuaProjectSettings`' `targetModificationTracker` for every open project, so every snapshot
rebuilds under the new engine. Both engines stay complete and selectable until TYPE-25-06.

### 4.2 The parity measure
The parity measurement is TYPE-25-06's first step and its acceptance gate (DR-11). It runs both engines
over the type corpus in one opt-in sweep, `-PwithLinkParity`, and writes every sample it draws with its
seed:
- **Exports.** DR-02's paths, compared as DR-02 compared them (kinds at depth 2), so requirement
  TYPE-25-R-05(a) is on DR-02's scale. The exact parity renderings to depth 3 are also compared and
  reported, not gated.
- **Findings.** Per file, the errors digest the MAINT-60 sweep records, under each engine; every file
  whose digest differs, listed with the differing findings.
- **Corpus baselines.** `-PwithCorpus` with the switch on, against the committed baselines.
- **Speed.** The MAINT-60 sweep (`LuaSnapshotCostSweepTest`) with the switch on.

**Samples.** Each sample is drawn uniformly with `java.util.Random(25)` from the sorted population it
names in TYPE-25-R-05. The engine-error exclusion of (a) is the mismatch count times the **lower** bound
of the 95% Wilson interval of the sample's engine-wrong share, so sampling error can only shrink the
exclusion.

**Classification.** Each sampled export path, differing finding and baseline change gets exactly one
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
corpus baselines with every change classified, and verifies each surface live.

### 4.4 Deletion
Deletion is the second half of TYPE-25-06, after the default is on. It removes the switch and, with it:
- `LuaTypeSourceRecorder` and `LuaDoorRead`;
- every part of `LuaSourceChangeTracker` except `fileChanged`, `structureChanged`, `countOf`, `counts` and
  `structureCount`;
- `LuaTypeFingerprint`;
- `LuaIndexLookups` (`LuaLookupIndex`, `LuaLookupScope`) and their recording calls;
- in `LuaTypeManagerImpl`: `CachedAnswer`, the answer caches, `recordInto`, `reportTypeAnswer`,
  `typeFingerprint`, `getModuleType`, `classExportOf`, `typeOfGlobalIn`, `globalTypeIn`,
  `materializeClass`, `materializeUnhostedClass` and the method-collection helpers they alone use;
- in `LuaTypesSnapshot`: `isPinnable`, `churnDependencyFor`, and the in-progress reporting in `forFile`
  (the same-file `inProgressSnapshot` guard stays);
- `LuaSnapshotRetention`, whose purpose was keeping other files' snapshots alive for readers;
- `LuaFileStub.exportedTypeString` and its builder in `LuaFileElementType`, with a stub version bump,
  after rewiring its reader `LuaExportStyleDetector.kt:32`;
- the tests that assert the removed mechanisms.

`LuaImplicitFields` and `LuaFileDeclarationScan` stay if anything outside the deleted code still calls
them; TYPE-25-06's plan decides by grep at that commit.

## 5. Data Flow

### Example 1: a cycle, read in either order
`a.lua`: `local b = require("b"); local M = { name = "a" }; M.other = b.name; return M`.
`b.lua`: the same with the names swapped. Both summaries have a `Require` hole. The graph has one SCC
`{a, b}`, linked in URL order. In pass 1, `a`'s `b.name` reads `b`'s still-empty export, so `a.M.other` stays
empty; `b`'s `a.name` reads `a`'s export, just evaluated, so `b.M.other = {Prim(string)}`. Pass 2 gives
`a.M.other = {Prim(string)}`; pass 3 changes nothing. Reading `a` first or `b` first gives the same state.

### Example 2: a body edit
The user types `local _ = 0;` inside a function body in `util.lua`. `fileChanged` bumps `util.lua`'s
counter. The next snapshot read of a reader calls `refresh(file)`; step 1 finds `util.lua` dirty and reads its
summary. The new local is reachable from no root, so canonical form drops it; the offsets that moved are
in `locations`, outside the digest. The digest is equal, so no SCC relinks and no version moves, and the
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
- **Order-independent linking inside an SCC.** Deferred: atoms that carry values (`Node(ref, env)`,
  `Class(n, args)`) make the rules non-monotone under set inclusion, so it needs a lattice redesign.
  TYPE-25-R-02 requires determinism (§3.3); DR-05 measures the gap.

## 10. Open Questions
None. Each measurement the design depends on is a DR in [risks-and-gaps.md](risks-and-gaps.md).
