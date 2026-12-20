---
id: "TYPE-25-PLAN"
title: "Implementation Plan"
type: "plan"
parent_id: "TYPE-25"
folders:
  - "[[features/type/25-index-link-engine/requirements|requirements]]"
---

# TYPE-25: Implementation Plan

TYPE-25 is one feature: nothing reaches users until cutover. It is delivered as the stories below, in
order. Each story lands as its own PR (TYPE-25-06 as two, below), merges with the switch off (until TYPE-25-06), and changes no
user-visible answer before TYPE-25-06. Each story gets a detailed plan, with per-file tasks, test cases and
their mutations, added to this feature's documents before its PR. **A story that owns an unrun DR is
planned in detail only after that DR has run**; each story below says which.

## Stories

### TYPE-25-01: Summary index
- **Scope:** the `LuaSymType` model, `LuaDeclPaths`, `LuaSummarizer` (rules I1 to I13, canonical form), `LuaSummaryTypeReader`, the externalizer with `digestOf`, and `LuaSummaryIndex` with its owner keys (design §3.1, §3.2, §3.4 Keys).
- **Size:** M. **Depends on:** nothing.
- **DRs before its detailed plan:** DR-06 (passed), DR-10 (passed in round 2); see [risks-and-gaps](risks-and-gaps.md).
- **Status:** done. Phases 1 to 4 landed; nothing reads the index yet (TYPE-25-02 does).

#### Detailed plan
New code is in `net.internetisalie.lunar.lang.psi.types.link` (a new package under the existing
`lang/psi/types/`), except `LuaSummaryIndex`, which joins the indexes in `lang/indexing/`. Tests go in
`src/test/kotlin/net/internetisalie/lunar/type/link/`, beside the type-engine tests in `type/`. Prior
art: `LuaCatsTypeNameIndex` and `LuaReceiverMemberIndex` for the index shape (instantiated
`DefaultFileTypeSpecificInputFilter(LuaFileType)`, `indexDirectories() = false`, a private `ID` val);
`LuaCatsDeclarations.classHeadName`, `fieldMembers` and `genericParameters` for I4, I5 and I9;
`LuaTypesVisitor`'s comment hosting, extracted in Phase 3. Nothing existing is replaced. Every
class holds no `Project`, `PsiFile` or `VirtualFile` in a field. Threading is design §3.8: the indexer
runs on indexing threads with `FileContent.psiFile`; `LuaSummaries` runs in the caller's read action.

**Phase 1: model and format.**
- `LuaSymType.kt`: `sealed class LuaSymType` with the variants of §3.1, each with the tag
  listed under §3.1 Serialization. Variants are plain classes, not data classes: equality is identity, so no
  `equals` or `hashCode` recurses over a shared DAG. Structural equality is the term table's.
- `LuaFileSummary.kt`: `LuaSymTable`, `LuaSymFunction`, `LuaSymParam(name: String, type: LuaSymType?)`,
  `LuaSummaryPatch`, `LuaSummaryLocations`, `LuaFileSummary` (§3.1, with `terms`), and
  `LuaSummaryEntry`. `Summary.equals` compares `digestOf(summary)` with `contentEquals` and `locations`;
  `hashCode` is the digest's `contentHashCode()`. `LuaSummaryLocations` overrides `equals` and
  `hashCode` with `contentEquals` and `contentHashCode` over its two `IntArray`s, since a data class
  compares arrays by reference. That is the value contract `FileBasedIndex` checks after a round trip.
- `LuaCanonicalForm.kt` (§3.1 Canonical form): `internal object LuaCanonicalForm { fun of(raw:
  LuaRawSummary): LuaFileSummary }`. `LuaRawSummary`, an internal class in the same file, holds the
  walk's output before numbering: the roots (`export: MutableList<LuaSymType>`, `globals`,
  `classParts: Map<String, MutableList<Int>>`, `classGenerics`, `aliases`, `patches`, `declarations`)
  and three node lists, `tables: MutableList<LuaRawTable>`, `functions: MutableList<LuaRawFunction>`
  and `vars: MutableList<LuaRawVar>`. The raw nodes are mutable classes in the same file with the
  fields of `LuaSymTable`, `LuaSymFunction` and a `vars` entry; a raw table or function also holds its
  source offset, a raw variable none. `globals: MutableMap<String, Int>` maps a name to the raw index
  of its variable, which becomes `VarRef(canonical id)`. During the
  walk a `TableRef(i)`, `FunctionRef(i)` or `VarRef(i)` holds the node's index in its raw list, given
  by `fun newTable(offset: Int): Int`, `fun newFunction(offset: Int): Int` and `fun newVar(): Int` on
  `LuaRawSummary`. `of` walks the roots once, numbering nodes and term entries together, and rebuilds
  each term with canonical ids (an identity map from raw term to canonical term), normalizing unions
  and making the export per §3.1 Unions. Each entry is
  keyed by its encoded bytes (`ByteBuffer.wrap`) in a `HashMap` for hash-consing, and an identity map
  from term object to entry number makes a shared term visited once.
- `LuaFileSummaryExternalizer.kt`: `save`, `read`, `digestOf` (§3.1 Serialization). `save` writes
  `terms` in list order, every other term as its index in `terms`. `read` decodes entries in order
  into an `Array<LuaSymType>`, resolving each child number to the decoded object.
- Test support: `LuaSymRender` in the test sources, `fun render(term: LuaSymType): String`, writes a
  term as its variant name and fields in parentheses, separated by `, `: every `String` field in double
  quotes, every `Int` bare, every list as `[a, b]`, every map as `{key: value}` with keys bare, an enum or primitive kind as its name in double quotes (`Prim("number")`), a node reference as its kind and id
  (`MethodCall(VarRef(0), "a", [Prim("number")], 0)`). Every expected term below is in this form. Every test that asserts a term's shape compares `render` output, since terms compare by identity.
- Tests, `LuaFileSummaryExternalizerTest` (through `LuaCanonicalForm.of` on hand-built raw summaries):

  | Test | Given | Then | Mutation that turns it red |
  |---|---|---|---|
  | `testRoundTripSharesTerms` | a raw summary with one table, one function and one variable; export `Union([TableRef(0), FunctionRef(0), VarRef(0), f])` with `f = Field(Require("u"), "g")`; one global `G` whose variable is raw variable 0, written `f` (the same object) | `read(save(s))` has the same digest; its export renders `Union([TableRef(0), FunctionRef(0), VarRef(0), Field(Require("u"), "g")])`; `G`'s write and the export's last member read back as one object | giving the three node references one tag reads back three `TableRef`s; encoding children inline reads back two objects |
  | `testSharedTermsAreLinear` | export = 25 nested levels of `Call(Global("f"), [t, t], 0)` over one `Require("o")`, each level's two arguments one object (call arguments are not a union, so §3.1 Unions cannot collapse them) | 27 term entries (the probe's count); the digested part under 300 bytes | writing a child inline at each occurrence (a tree) writes 2^25 terms |
  | `testDigestIgnoresSourceOrder` | raw A creates table `t1` (offset 10) then `t2` (offset 20); raw B creates `t2` then `t1`, same offsets. In both, the export is `TableRef(t2)` and `t2`'s field `x` is `TableRef(t1)` | equal `digestOf` and equal `locations` (`tables = [20, 10]`) | numbering nodes by raw (creation) index instead of first visit from the roots gives A and B different table ids |

**Phase 2: declaration paths and the type reader.**
- `LuaDeclPaths.kt` (§3.1 Declaration paths): `declarationsOf`, `pathOf`, `find`.
- `LuaSummaryTypeReader.kt` (§3.2), with `LuaSummaryTypeScope(generics: Set<String>, selfClass:
  String?, raw: LuaRawSummary)` in the same file; `read` registers the tables and functions it creates
  through `scope.raw`. It reads `LuaCatsType` PSI directly, covering the forms
  `TypeParser.parse` handles; it never calls `TypeParser`, which builds `LuaType`s.
- Tests, `LuaDeclPathsTest` and `LuaSummaryTypeReaderTest`:

  | Test | Given | Then | Mutation that turns it red |
  |---|---|---|---|
  | `testPathsInSourceOrder` | `local a = 1; do local a = 2 end; local function f() end; function f() end; function M.g() local b = 3 end; M.x = 1; t[k] = 2` | `declarationsOf` gives, in order, `local:a#0`, `local:a#1`, `local:f#0`, `func:f#0`, `func:M.g#0`, `field:M.x#0`; no `b`, no `t[k]` | counting `n` across kinds gives `func:f#1` |
  | `testFindInvertsPathOf` | the same file | `find(file, pathOf(d)) == d` for every enumerated `d`; `pathOf` of `local b`'s `LuaLocalVarDecl` is null | `pathOf` walking to the enclosing declaration gives `func:M.g#0` for `b` |
  | `testReaderForms` | `---@type string\|Box<T>[]\|(fun(x: T): T)\|{ k: integer }` read with `generics = {T}` into an empty raw summary. The function type is parenthesized: a bare `fun(...): T` return is the greedy `optionalType` (`luacats.bnf:205-210`) and would take the rest of the union | renders `Union([Prim("string"), TableRef(0), FunctionRef(0), TableRef(1)])`; raw table 0's `indexValue` renders `ClassRef("Box", [Generic("T")])`; raw function 0 has one param, `x`, whose type renders `Generic("T")`, `declaredReturns` `[Generic("T")]` and `declaredSignature`; raw table 1's fields are `{k: Prim("integer")}` | reading `Box<T>` without its arguments gives `ClassRef("Box", [])` |

**Phase 3: the summarizer.**
- `net.internetisalie.lunar.lang.psi.types.LuaCatsHosting`, an internal object: move
  `getAllCatsComments`, `statementCats` and `enclosingStatementCats` out of `LuaTypesVisitor`
  (`LuaTypesVisitor.kt:311-387`) unchanged, and add two functions holding the engine's own site
  expressions: `assignmentCats(statement): LuaCatsComment?` (`:1319`) and
  `functionCats(element): List<LuaCatsComment>` (`:1611-1613`). The engine's sites call them in place
  of the inline code. The existing suite is the guard for the move.
- `LuaSummarizer.kt`, one instance per file. At each site it calls what the engine calls (design §3.2
  Comment hosting): a `local`'s `catsComment`, `LuaCatsHosting.assignmentCats`, and
  `LuaCatsHosting.functionCats`. It keeps an identity set of the comments those return and apply, and
  after the walk treats only the other collected comments as bare tags. `@class` heads come only from
  the comments the walk collects. DR-10's prototype hosted owners through `catsComment` and
  assignments sibling-only; the function fallbacks and the assignment's last-annotation choice are
  bounded sibling lookups DR-10 did not time. `summarize(file)` realizing §3.2: the one walk (statements,
  expressions, the comment collection and I13 registration on entry), then the deferred I5 writes and
  bare tags, then `LuaCanonicalForm.of(raw)`. Split statement and expression handling into `LuaSummarizerStatements` and
  `LuaSummarizerExpressions` (internal classes sharing the walk state) to keep every function under the
  engineering contract's 30 logic lines.
- The hosting expectations below were checked by executing the engine's per-site lookups on each
  fixture ("probe" below; output at `~/.cache/claude-scratch/type-25-01/probe3-hosting.txt`).
- Tests, `LuaSummarizerTest`, each through `LuaSummarizer().summarize(myFixture.addFileToProject(...))`:

  | Test | Given | Then | Mutation that turns it red |
  |---|---|---|---|
  | `testClassHeadAfterMethod` | `function C:m() end` then, as the file's last line, `---@class C` | `classParts["C"]` holds a `methodPart` table with `m`; no `pg:C` patch | deciding the `@class` test during the walk makes it a `pg:C` patch |
  | `testDeclaredAtTheWrite` | `function C:m() end; C = {}` with no `@class` | one patch, key `pg:C`, path `["m"]`; `C`'s table has no field `m` | deciding "declared" after the walk puts `m` in `C`'s table |
  | `testClassTagInsideFunction` | in this order: `function X:m() end`, then `function M.inject(r)` whose body starts with `---@class X` then `X = r` (the opensmce `Configs/*.lua` shape) | the assignment, a block's first statement, hosts nothing (probe), so `classParts["X"]` holds a bare class table and a `methodPart` table with `m`; no `pg:X` patch | collecting comments only from blocks misses the tag, which is a `LuaFuncDecl` child, and `m` becomes a `pg:X` patch |
  | `testI7` | `---@class C` / `local C = {}` / `---@param p C` / `function C.use(p) p.k = 1; p.f = function() end end` / `function C:init() self.x = 1 end` (one statement per line) | `classParts["C"]`'s tables hold fields `f`, `init`, `use` and `x`, none holds `k`; among its patches exactly one has key `pc:C`, path `["k"]` | attaching every typed write puts `k` in a part and drops the patch |
  | `testFirstStatementClass` | `function M.make()` / `  ---@class C` / `  local C = {}` / `  return C` / `end` | the `local` hosts the comment (probe): `classParts["C"]` is exactly the table `C`'s variable holds, and its `className` is `"C"` | the `local` site using `getAllCatsComments` (siblings only) instead of `catsComment` leaves the comment bare |
  | `testFirstStatementParam` | `function M.outer()` / `  ---@param p C` / `  M.cb = function(p) p.k = 1 end` / `end` | the function expression hosts the comment through `enclosingStatementCats` (probe): among its patches exactly one has key `pc:C`, path `["k"]` (the two `pg:M` patches for `outer` and `cb` come from I5) | the function site without the `enclosingStatementCats` fallback leaves `p` untyped and the write is dropped |
  | `testAssignmentNearestAnnotation` | `local z = 1` / `---@class K` / blank line / `---@type L` / `x = {}` | the assignment applies `---@type L` only (probe: both returned, `L` applied): `x`'s variable's writes render `[ClassRef("L", [])]`; `---@class K` is bare, so `classParts["K"]` is one table no variable holds | the assignment site applying the first returned comment names `x`'s table `K` |
  | `testBlankLineRule` | `---@class A` / blank line / `local A = {}` / `---@class B` / blank line / `B = {}` | probe: the `local` hosts nothing, the assignment hosts `---@class B`. So `classParts["A"]` is one table `A`'s variable does not hold, and `A`'s table is unnamed; `classParts["B"]` is the table `B` is assigned | the assignment site stopping at a blank line leaves `B` bare (a second mutant, the `local` site not stopping, names `A`'s table) |
  | `testPlainCommentRule` | `---@class A` / `--[[ note ]]` / `local A = {}` / `---@class B` / `--[[ note ]]` / `B = {}`. A plain comment must be a long comment: with `-- note` directly under `---@class A` the probe finds no LuaCATS comment in the file at all | probe: both hosted. `classParts["A"]` is the table `A`'s variable holds; `classParts["B"]` is the table `B` is assigned | the `local` site stopping at a non-LuaCATS comment leaves `A` bare |
  | `testMethodCallForm` | `local o = require("o"); return o:a(1):b()` | export renders `MethodCall(MethodCall(VarRef(0), "a", [Prim("number")], 0), "b", [], 0)`, the receiver occurring once | writing `Call(Field(r, m), [r, ...])` |
  | `testDeclarationsMatchEnumeration` | `M = {}; M.f = function() M.f = 1 end; function M.g() function M.g() return 1 end; return "s" end` | `declarations` keys are `declarationsOf`'s paths sorted: `field:M.f#0`, `field:M.f#1`, `func:M.g#0`, `func:M.g#1`. `field:M.f#0` renders as `FunctionRef(…)`, `field:M.f#1` as `Prim("number")`; the function at `func:M.g#0` has `inferredReturns[0]` `Prim("string")`, the one at `func:M.g#1` `Prim("number")` | registering a path after evaluating its right-hand side or body swaps `#0` and `#1` |
  | `testCyclicNode` | `local M = {}; function M.f() return M end; return M` | one table and one function; the function's `inferredReturns[0]` renders `VarRef(0)`, the variable whose value is `TableRef(0)` | visiting a node's contents on every reference never ends |

**Phase 4: the index.**
- `net.internetisalie.lunar.lang.indexing.LuaSummaryIndex` (design §2, keys §3.4), version 1. Register in
  `src/main/resources/META-INF/plugin.xml` beside the other file-based indexes, after
  `LuaCatsTypeNameIndex`:
  `<fileBasedIndex implementation="net.internetisalie.lunar.lang.indexing.LuaSummaryIndex"/>`.
- `LuaSummaries.kt` (§3.4): `of`, `owners`, `keysOf`.
- Tests, `LuaSummaryIndexTest`: requirements cases 1 and 2, with their mutations, plus:

  | Test | Given | Then | Mutation that turns it red |
  |---|---|---|---|
  | `testOwnerKeys` | one file with a global `G`, `---@class C`, `require("m").k = 1`, `H.x = 1` for an undeclared `H`, and `---@param p C` with `p.k = 1` | `keysOf` is `{#, g:G, c:C, p:m, pg:H, pc:C}`, and `owners("g:G")` is that file | dropping patch keys loses `p:m`, `pg:H` and `pc:C` |
  | `testValueContract` | case 5's `d.lua`, then a newline inserted at offset 0 and committed (paths, values and digest unchanged) | `of(d.lua).locations` are the old offsets plus 1 | `Summary.equals` comparing the digest alone: `MapInputDataDiffBuilder` skips a value that compares equal, so the stale entry stays |

**Exit.** `tooling/gce-builder/gce-builder.sh run test` green, `ktlintCheck` green, and every test class above,
with cases 1 and 2, passes. The switch, the linker and every consumer are untouched.

### TYPE-25-02: Linker
- **Scope:** the project-wide file graph, SCCs, the deterministic per-SCC fixpoint over named atoms, `LuaLinkMeter`, and `LuaLinkService` queries, relinking in full per query, with an opt-in export-coverage sweep (design §3.3, §3.4).
- **Size:** L. **Depends on:** TYPE-25-01.
- **DRs before its detailed plan:** DR-04, DR-05 and DR-09, all passed.
- **Status:** done. Phases 1 to 4 landed; nothing calls the linker yet (TYPE-25-05 does).

#### Detailed plan
New code is in `net.internetisalie.lunar.lang.psi.types.link`. Tests go in
`src/test/kotlin/net/internetisalie/lunar/type/link/`, except the sweep, which joins the corpus sweeps in
`src/test/kotlin/net/internetisalie/lunar/corpus/`. The linker reads only TYPE-25-01's `LuaSummaries.of` and
`owners` and `LuaPatchKeys.keyOf` and `classOf`; for R1, `resolveModuleCandidates`
(`lang/path/LuaModuleFileResolver.kt:28`) and `PathConfiguration.getProjectSourcePathPatterns`
(`lang/path/SourcePathPattern.kt:22`); for R2, `ProjectFileIndex.isInContent`; and, for file ids,
`FileBasedIndex.getFileId` and `VirtualFileManager.findFileById`. It replaces nothing, and nothing calls it
before TYPE-25-05. Its executed reference is the plan probe's copy of the DR prototype, `ProbeLinkService`
in `~/.cache/claude-scratch/type-25-02/planprobe/Type25LinkProto.kt`; each task below names the prototype
function it ports. A value marked † was executed: the plan probe ran the fixture through that prototype
with R5 binding off, as this story has none (`Type25PlanProbeTest`, libvirt builder, `d2b348e1`; output
`~/.cache/claude-scratch/type-25-02/out/plan/fixtures.txt`, cited by its line prefix, `P01` to `P16`). A
value marked ‡ had no prototype run; it was confirmed by executing the production test, and the test
proved by the mutations its row names, each turning it red.

**Where production differs from the prototype.**

| Prototype | Production | Reason |
|---|---|---|
| `bind` binds a `Generic` parameter to the argument's value | no binding: R4 evaluates a return under the atom's own `env`, so an unbound `Generic` is `Unknown("generic")`; no argument is evaluated | R5 and receiver alignment are TYPE-25-03's (Gap 2.5) |
| `ProbeMode`'s counterfactuals and injected faults | none | DR-only |
| an alias cycle gives the empty value | `Unknown("alias-cycle")` | Gap 2.7 |
| a read of a cell, or of the summary of a file, outside the closure is counted | `LOG.error`, then the empty value or no summary; a test fails on it | the rules read only along edges (DR-05, whose counter covered both); a read off them is a defect |
| `catch (StackOverflowError)` gives `Unknown("overflow")` | no catch | the hole guard, the member stack and the alias visited set guarantee termination (`P08`: the guard stopped 4 times) |
| `checkCanceled` before each pass and each closure step | also before each SCC | design §3.8 |
| queries run in the test's `runReadAction`, unchecked | every `LuaLinkService` query asserts read access | design §3.8 |
| one mutable `ProbeLinkService` per query order, caching summaries, owners, modules and edges, holding `VirtualFile`s | the same caches in one `LuaLinkSession` per query; nothing survives a query, and `LuaLinkService` holds only its `Project` | engineering contract §4 (memory); TYPE-25-04 adds published state |
| `!!`, `getValue`, functions over 30 lines and over 3 arguments | none; split into the classes below, with the session's holders as context | engineering contract §1 and §3 |

**No answer**: a `LuaLinkService` query returns null in exactly the cases of design §3.8. A linked `Unknown(...)` and the
empty value of a cell nothing wrote are answers. No state survives a query, so no query can publish a
partly linked state (TYPE-25-R-10). A query relinks its whole closure, up to 1.5 s in the Neovim members
(DR-04, rerun without R5 binding); nothing calls it before TYPE-25-04's incremental relink, and Risk 1.6
stays with DR-08.

**Phase 1: values and the file graph.**
- `LuaLinkValue.kt`: `enum class NodeKind { TABLE, FUNCTION }`; `data class LuaNodeRef(fileId: Int, kind:
  NodeKind, local: Int)`; `sealed class LuaLinkAtom(val key: String, val depth: Int) : Comparable<LuaLinkAtom>`
  with `Prim(kind)`, `Node(ref, env: LuaGenericEnv)`, `Class(name, args: List<LuaLinkValue>)` and
  `Unknown(reason)`, compared, equal and hashed by `key`, built as `PAtom`'s: `0:<kind>`,
  `1:<fileId in 10 digits>:<T|F>:<local><env key>`, `2:<name><args>`, `3:<reason>`. `@JvmInline
  value class LuaLinkValue private constructor(val atoms: List<LuaLinkAtom>)` (`PValue`): `atoms` sorted and
  distinct, so list equality is value equality; `union`, `isEmpty`, `key()`, and `EMPTY` and `of` in its
  companion.
  `LuaGenericEnv` (`PEnv`) with `plus`. `GENERIC_DEPTH = 3`, with `bounded(atom)` replacing a deeper atom by
  `Unknown("generic-depth")`. File ids are fixed for the life of the VFS, and only rendering reads atom order.
- `LuaLinkFiles.kt`, one per session: `summary(file): LuaLinkFile?`, `owners(key)`, `module(name)` (R1, the
  prototype's `module`) and `byId(fileId)`, each memoized. `LuaLinkFile(fileId, url, summary)` holds the
  term index (an `IdentityHashMap` from term to entry number) and each patch's key (`LuaPatchKeys.keyOf`).
- `LuaLinkWants.kt`: `fun of(summary): LuaLinkWants(keys: SortedSet<String>, modules: SortedSet<String>)`,
  over `summary.terms` and table class names (`wantedKeys`, design §3.4 Wants). It is the one place Risk
  1.6's narrowing would change.
- `LuaLinkGraph.kt`: `fun of(root: VirtualFile, files: LuaLinkFiles): LuaLinkGraph`: the breadth-first
  closure, with `checkCanceled` per step, then iterative Tarjan with neighbours in URL order (`closure`,
  `sccs`). It holds `sccs: List<IntArray>`, dependencies first and members by URL, with `sccOf(fileId)` and
  `dependents(scc)`.

**Phase 2: the linker.**
- `LuaLinkCells.kt`: one file's cells (`vars`, `holes` by term index, `export`, `globals`, `patches`),
  written only while its SCC links; `cellsOf(file)` lists them in design §3.3's order (`cellsOf`).
  `LuaLinkCellStore`, one per session, gives a file's final cells once linked, the linking SCC's working
  cells to its members, and for any other file logs the off-edge read and answers the empty value.
  `summaryOf(file)` is how the rules read another file's summary (class parts, alias owners, patch roots):
  it answers `LuaLinkFiles.summary` for a file linked or in the linking SCC, and for any other file logs
  the off-edge read and answers null. `LuaLinkGraph`, the session's lookup of its root file, R1's module
  summary and a node's file (`fileOf`, through `LuaLinkFiles.byId`) read `LuaLinkFiles` directly. The
  off-edge check stays sound: R1's value is the module's export, read through `cells.export`, which logs
  an off-edge module; and a `Node` atom is made only by evaluating a term in a file that is linked or in
  the linking SCC, so a node's file always is too.
- `LuaSccLinker.kt`: `fun link(scc: LuaLinkScc, inputs: LuaLinkInputs): LuaLinkedScc` (`linkScc`):
  `checkCanceled`, then one pass setting each cell to `old ∪ compute(cell)`; repeat until a pass changes
  nothing or `MAX_PASSES = 64`, then add `Unknown("link-cap")` to every cell the last pass changed.
  `LuaLinkScc(files)` lists the members by URL; `LuaLinkInputs(files: LuaLinkFiles, cells:
  LuaLinkCellStore)`; `LuaLinkedScc(cells, passes, capped)`.
- `LuaLinkEval.kt`: `eval(file, term, env)` and `hole(file, term, env)`, design §3.3's table (`eval`,
  `hole`, `require`, `global`, `index`, `classRef`). A hole under the empty env reads its cell; under any
  other env it is evaluated again, to `HOLE_DEPTH = 48` (Gap 2.6).
- `LuaLinkMembers.kt`: R3 (`member`, `memberUncached` without patch targets, `viaBases`, `classMember`,
  `classEnv`, `classParts`) with a recursion stack of `(atom key, k)`, as the prototype's `memberStack`
  (`Type25LinkProto.kt:661-671`): `member` answers the empty value when its key is on the stack, else
  pushes it, computes, and pops it when it returns, in a `finally`. The stack is empty at the start of each
  cell's compute and each reader call, so a result does not depend on which sibling was folded first;
  `names(t)`; and `memberNames(atom)` for `linkedClass`.
- `LuaLinkJoin.kt`: `fun join(contributions: List<LuaLinkValue>): LuaLinkValue`, design §3.3 Joining
  contributors (`joinContributors` with `absorb`). R2 passes one contribution per owner, R3 one per part
  with the member (else one per base), R4 the instance and then one per `__call` atom.
- `LuaLinkCalls.kt` (R4: `call`, `callFunction` without `bind`) and `LuaLinkPatches.kt` (R7: `chainOf`,
  through single-hole `VarRef`s and `LuaPatchKeys.classOf`, depth 10; `patchesFor`).
- `LuaLinkSession.kt`: `export(file)`, `global(name)`, `linkedClass(name): LuaLinkedClass?`,
  `declaration(file, path)`, and `reader: LuaLinkReader`. `ensureLinked(file)` builds the graph and links
  every SCC not yet linked, in order, with `checkCanceled` before each and `LuaLinkMeter.sink` after
  (`ensureLinked`). `global(name)` links the closure of every owner of `g:<name>`, then answers R2's value
  for it (design §3.3, §3.4): the join of the owners' `globals` cells, content owners
  (`ProjectFileIndex.isInContent`) only when there is one, else library owners, else
  `Unknown("global-external")`. `linkedClass` links the closures of the owners of `c:<name>` first.
  `LuaLinkedClass(name, members: SortedMap<String, LuaLinkValue>)`.
- `LuaLinkReader.kt` (`memberOf`, `callOf`, `memberNames`): `member(value, k)`, `call(value, slot)` and
  `memberNames(value)` over a session's linked cells. `call` is the union, over every atom of `value`, of
  R4's `call(atom, slot)` with no arguments, and the empty value when `slot` is past a function's returns;
  the prototype's `callOf` takes only the first function atom.
- `LuaLinkRendering.kt`: `fun render(value: LuaLinkValue, reader: LuaLinkReader): String`, design §3.5's
  rendering, in `ProbeRender.digest`'s format: a value is `{a|b}`; `Prim` is its kind, `Unknown` is
  `?<reason>`, `Class` is `C:<name>` and `<…>` around its rendered arguments; a node's first visit is
  `T<n>[:class]{k=v;…}B[bases][I<index>]` or `F<n>(p:type,…)->[D[…]]I[…]` (a parameter with no type is
  `p:`), numbered by first visit across the whole rendering, and a later visit is `#<n>`.

**Phase 3: the service.** `LuaLinkMeter.kt` (design §2). `LuaLinkService.kt`: `class
LuaLinkService(private val project: Project)` with `getInstance(project)`, and `export`, `global(name)`,
`linkedClass`, `declaration` of design §2, each `ThreadingAssertions.assertReadAccess()`, then
the no-answer gates, then a new `LuaLinkSession`. `refresh`, `readTracker` and `linkedFileIds` are
TYPE-25-04's. Register in `plugin.xml` after `LuaSourceChangeTracker`:
`<projectService serviceImplementation="net.internetisalie.lunar.lang.psi.types.link.LuaLinkService"/>`.

**Phase 4: the export sweep.** `LuaLinkExportSweepTest`, one test per type-corpus member as
`LuaSnapshotCostSweepTest`, behind its own opt-in (BUG-418): in `build.gradle.kts`, beside
`withSnapshotSweep`, `excludeTestsMatching("*LinkExportSweep*")` unless `-PwithLinkSweep`. Move
`applyModuleRoot`, `copyRoots` and `restoreMember` out of `LuaSnapshotCostSweepTest` into an internal
`CorpusMemberFixture(project, repoRoot)` that both classes call. Per member, one session queries every
selected file's export in URL order and another in reverse URL order. **Gates:** every export's rendering is
the same in both; no SCC is capped; nothing is logged as an error. **Reported** in
`build/link-sweep/sweep.jsonl`: files, SCCs, largest SCC, most passes, link time, and coverage. Coverage
is DR-02's comparison, kinds at depth 2 over the paths `R`, `R.f`, `R.f()` and `G:name`: the linked side
walks `LuaLinkReader` (`R` from the export, `R.f()` as `call` over the value's function atoms, `G:name` as the session's R2 value of each global the file's summary declares); the engine side, in its own read action per file, is `LuaTypesSnapshot.forFile(file)`'s
`graphTypeToLuaType(getFileReturnType())` and, per `declaredGlobalNames()` (a `@TestOnly` member of
`LuaTypesSnapshot`, reached by a cast as `TypeGolden.kt` does), `getGlobalType`. The two sides are not symmetric, so the figure can be biased either way: the engine side calls only
the first function of a union, and its `G:name` is this file's own `getGlobalType`, not a join over
every owner. Coverage is reported, not gated. The link statistics (`linkedFiles`, `sccs`,
`largestScc`, `maxPasses`) are a copy taken when the export pass ends, so they count only the export
closure that `linkMs` times, not the owners that the coverage walk's `session.global` links later.
The figure is engine-known paths whose kinds match over engine-known paths, per member and in total. It is
reported, not gated: R5 is TYPE-25-03's, so coverage below DR-02's is expected here, and the engine's
module type is the file's return type rather than DR-02's private `getModuleType`.
DR-04's rerun without R5 binding is the expected outcome for the gates: each passed on every member.

**Tests.** Each linker test queries through a fresh `LuaLinkSession` and compares `LuaLinkRendering`
output; files are named as in the requirements case, or as given.

| Test | Given | Then | Mutation that turns it red |
|---|---|---|---|
| `testCase3CycleEitherOrder` | case 3; one session queries `a`, then `b`, another `b`, then `a` | every export renders `{T0{name={string};other={string};}B[]}` † `P01` | linking each SCC in one pass leaves `other={}` in the file linked first |
| `testCase4GlobalOwners` | case 4 | as case 4: `{number\|string}` † `P02` | case 4's |
| `testCase4bPatchThroughRoot` | case 4b | in both orders `r` renders `{}` and `s` `{number}` † `P03` | case 4b's |
| `testCase6ClassMembers` | case 6's `shape.lua` and `square.lua`, as in the probe's `testP04Case6` (`~/.cache/claude-scratch/type-25-02/planprobe/`) | `linkedClass("Square")` has members `area, id, me, name, side`; `id` is `{number}`, `name` is `{F0()->D[{string}]I[{string}]}`, `reader.call(me, 0)` is `{C:Square}` † `P04` | no base inheritance: no `id` or `name`. Dropping the read-out absorption leaves this test green: `Square`'s only base is `Shape`'s table, so no `Unknown` atom reaches `id` |
| `testCase7StringMethods` | case 7 | `{number}` † `P15` (no off-edge read) | case 7's: dropping the `c:string` want gives `{}` † `P15 dropString`, and 8 off-edge reads are logged |
| `testJoinKeepsOwnUnknown` | `l.lua` = `---@class L` / `local L = {}` / `function L:init(opts)` / `self.items = opts.items` / `self.items = {}` / `end` / `return L` | member `items` is `{T0{}B[]\|?field-of-unknown}` † `P10`: accepted, DR-09 round 2's blinkcmp `provider/list.lua` `R.items` | dropping a known contribution's own `Unknown` atoms gives `{T0{}B[]}` ‡ |
| `testJoinAllUnknownKept` | `m.lua` = `---@return table` / `local function mk() end` / `local T = mk()` / `return T.k`; `n.lua` = `---@return table` / `local function mk() end` / `local B = mk()` / `local T = B:extend()` / `return T.k` | both `{?field-of-table}` († `P10` for `m.lua`) | absorbing an all-`Unknown` contribution when no other is known gives `n.lua` `{}`. `m.lua` alone cannot go red: `T` is the `Call` of `mk`, whose declared `table` return answers `field-of-table` with no join; `n.lua` reaches it through `extend`'s base, one all-`Unknown` contribution |
| `testInheritanceCycleTerminates` | `self.lua` = `local M = {}` / `M.hit = 1` / `setmetatable(M, { __index = M })` / `local o = {}` / `setmetatable(o, { __index = M })` / `local p = o` / `return { a = o.hit, b = p.hit, miss = o.miss }`; `classes.lua` = `---@class A : B` / `local A = {}` / `A.a = 1` / `---@class B : A` / `local B = {}` / `B.b = "s"` / `---@type A` / `local x = A` / `local y = x` / `return { a = x.b, b = y.b, miss = x.miss }` | `self.lua` `{T0{a={number};b={number};miss={};}B[]}`; `classes.lua` `{T0{a={string};b={string};miss={};}B[]}` ‡. `setmetatable` adds the base in either form; the expression form's value is its first argument. The second read goes through another local, as one term read twice is one hole | no early return on a lookup already on the stack: `StackOverflowError` ‡; no `finally` pop: `b={}` in `self.lua` ‡ |
| `testAliasCycle` | `al.lua` = `---@alias A B` / `---@alias B A` / `---@class Box<T>` / `local Box = {}` / `---@type Box<A>` / `local x = Box` / `return x` | `{C:Box<{?alias-cycle}>}` † `P07 unknown` | the empty value from the visited set gives `{C:Box<{}>}` † `P07 empty` |
| `testHoleGuard` | `box.lua` = `---@class Box<T>` / `local Box = {}` / `function Box:get()` / `---@type Box<T>` / `local b = self` / `return b:get()` / `end` / `---@type Box<string>` / `local s = Box` / `return s:get()` | `{}` † `P08` (the guard stops 4 times) | no guard: `StackOverflowError` ‡; the member stack cannot stop it, as `member` has returned before R4 evaluates the return again |
| `testPassCap` | `fwd.lua` = `local t = {}`, then `t.fNN = t.fMM` with `MM = NN + 1` for `NN` = `01` to `69`, `t.f70 = 1`, `return t`; `rev.lua` the same with `MM = NN − 1`, `t.f01 = 1` | `fwd.lua`'s SCC takes 64 passes and is capped: `f01` to `f05` render `{}`, `f06` `{number\|?link-cap}`, the rest `{number}`; `rev.lua` takes 2 passes, uncapped, every field `{number}` † `P06` | not marking the last pass's cells leaves `f06` `{number}` ‡ |
| `testQueryOrderDoesNotMatter` | case 3's `a.lua`, `b.lua`, and `o1.lua` = `g = 1`, `o2.lua` = `g = "s"`, `r.lua` = `return g`; three sessions query all five in URL order, reverse URL order, and `o2`, `r`, `o1`, `a`, `b` | the same renderings in all three: `a`, `b` as in case 3, `o1`, `o2` `{nil}`, `r` `{number\|string}` † `P16 inject=false` | R2 reading only the earliest-linked owner gives `r` `{number}` in URL and reverse URL order and `{string}` in the third † `P16 inject=true` |
| `testGlobalJoinsOwners` | `o1.lua`, `o2.lua` and `r.lua` as above | `render(global("g"))` is `{number\|string}`, as `r`'s export † `P16 inject=false`; `global("zz")` is `{?global-external}` ‡ | the first owner only gives `{number}` † `P16 inject=true` |
| `testProjectOwnersBeforeLibrary` | `v.lua` = `_VERSION = 1`; `r.lua` = `return _VERSION`; the stdlib's `builtin.lua` (a library owner, `_VERSION = "Lua 5.4"`) is the other owner of `g:_VERSION` † `P12` | `r` is `{number}` † `P12 design` (BUG-427) | dropping the `isInContent` filter gives `{number\|string}` † `P12 noContentFilter` |
| `testLibraryOnlyGlobal` | `r.lua` = `return _VERSION` alone | `{string}` † `P13 design` | no library fallback gives `{?global-external}` † `P13 noLibraryFallback` |
| `testRequireCandidatesAndExternal` | `m.lua` = `return 1`; `a/m.lua` = `return "s"`; `q.lua` = `return { m = require("m"), x = require("nosuch") }`; no source-path pattern hits a `temp://` file, so both candidates are ordered by URL | member `m` of `q`'s export is `{string}` (`temp:///src/a/m.lua` sorts first) and `x` is `{?require-external}` † `P14 design` | taking the last candidate gives `m` `{number}` † `P14 lastCandidate` |
| `testNoSummaryOrPathIsNoAnswer` | `n.txt` = `x`; `m.lua` = `local a = 1` | through `LuaLinkService`: `export(n.txt)` and `declaration(m.lua, "local:zz#0")` are null; `declaration(m.lua, "local:a#0")` is `LuaLinkValue.of(LuaLinkAtom.Prim("number"))` ‡ | answering a missing summary or path with `EMPTY` |
| `testOwnerlessClassIsNoAnswer` | `m.lua` = `---@class Here` / `local Here = {}` | through `LuaLinkService`: `linkedClass("Nope")` is null; `linkedClass("Here")` is a `LuaLinkedClass` with no members ‡ | answering an ownerless name with an empty `LuaLinkedClass` |
| `testDumbModeIsNoAnswer` | `m.lua` = `return 1` | inside `DumbModeTestUtils.runInDumbModeSynchronously(project)`, `export(m.lua)` is null ‡ | without the dumb check the query reads the index in dumb mode |
| `testMeterAndCancellation` | case 5's `c.lua` and `d.lua` | with a recording sink, `export(c.lua)` records `[id(d)]` and later `[id(c)]` (the stdlib's SCCs come first). With a sink that cancels an `EmptyProgressIndicator` on `[id(d)]`, `export(c.lua)` under `ProgressManager.runProcess` throws `ProcessCanceledException`, and `[id(c)]` is never recorded ‡. `tearDown` resets `LuaLinkMeter.sink` | removing `checkCanceled` before each SCC and each pass links `c.lua` and returns |

**Exit.** `tooling/gce-builder/gce-builder.sh run test` green; `ktlintCheck` green; `run "test -PwithCorpus
--rerun --no-build-cache"` with every baseline unchanged (no consumer reads the linker); and one
`-PwithLinkSweep` run passing its gates. The switch and every consumer are untouched.

### TYPE-25-03: Generics
- **Scope:** rule R5, `LuaGenericBinder`, environments bounded at depth 3 (design §3.3); `LuaSymFunction.implicitSelf` and R4's receiver alignment, with requirements case 8b (Gap 2.5); an empty value captured by a binding (Gap 2.7).
- **Size:** M. **Depends on:** TYPE-25-02.
- **DRs before its detailed plan:** none. Its runtime premises were prototyped for this plan (below).
- **Status:** done. Phases 1 to 3 landed; nothing calls the linker yet (TYPE-25-05 does).

#### Detailed plan
New code is in `net.internetisalie.lunar.lang.psi.types.link`; tests go in
`src/test/kotlin/net/internetisalie/lunar/type/link/`. The story extends shipped parts and replaces
none: the summary model gains `LuaSymFunction.implicitSelf`, the `Capture` term and a declaring scope on
`Generic` and `Capture` (design §3.1, §3.2 I9), so
`LuaSummaryIndex.getVersion()` goes from 1 to 2; R4 in `LuaLinkCalls` passes a call's arguments; and the new
`LuaGenericBinder` is R5. Environments are already bounded: `GENERIC_DEPTH = 3` and `bounded(atom)`
(`LuaLinkValue.kt`) replace a deeper `Node` or `Class` atom by `Unknown("generic-depth")`, and this story adds
a test of it under binding. Binding makes environments non-empty, so the story also bounds the work
re-evaluation does: `LuaLinkEval` records each re-evaluated hole and variable per `(file, term, env)`
within one cell's evaluation, and checks cancellation before each re-evaluation (design §3.3 Cells). Nothing calls the linker before TYPE-25-05, so no user-visible answer changes.

The executed reference is a prototype of this plan, applied to `5ca840bd` on the libvirt builder. Its
evidence folder is `~/.cache/claude-scratch/type-25-03/evidence/r3-link-tests/`: `prototype.diff` and
`LuaGenericBinder.kt` (the prototype), `Type25R5ProbeTest.kt` (the probe), `probe.txt` (what it printed),
and `gradle.log`, the JUnit XML and `summary.txt` from its run, `builder-run libvirt "test --rerun
--no-build-cache --tests net.internetisalie.lunar.type.link.*"`, in which every test of the package passed,
the existing ones included (`summary.txt`: 10 suites, 92 tests, 0 failures, 0 errors). A value marked † was printed
by that probe and is cited by its line prefix in `probe.txt` (`Q01` to `Q19b`, and `probe-q20.txt` for `Q20`); every probe ran with the
type reader exactly as production keeps it. Each mutation marked † is one of the prototype's switches
(`Type25R5Probe`), named after the label it printed. A value marked ‡ had no prototype run and is
confirmed by executing the production test, which each mutation its row names must turn red.

**Where production differs from the prototype.**

| Prototype | Production | Reason |
|---|---|---|
| `Type25R5Probe`'s switches (read in `LuaLinkEval`, `LuaLinkCalls`, `LuaGenericBinder`, `LuaCanonicalForm` and `genericKey`), its `holeEvals` counter (it counts re-evaluations) and its `trace` list (`LuaLinkCalls.call`) | none | probe-only |
| `matchDictionary` casts with `as LuaLinkAtom.Node` | `filterIsInstance<LuaLinkAtom.Node>()` | engineering contract §1 |
| `bind`'s result holds `values.filterValues { ... }`, a view over the binder's map | `LuaBindResult(bound.toSortedMap(), pending.toSet())`, read-only copies | engineering contract §3 |
| `LuaSummaryTypeReader.generic` left unused | deleted | no caller |

A bare builtin type argument (`Box<string>`) stays `ClassRef(name, [])`, as `TypeParser.typeArgument` reads
it (`nameType`) and the reader mirrors `TypeParser` (design §3.2); `Box<string>`'s `T` therefore binds
`{C:string}` † `Q06 design .unbox`, which converts back to the engine's reference.

**Phase 1: the summary.**
- `LuaFileSummary.kt`: `LuaSymFunction` gains `val implicitSelf: Boolean` as its last constructor parameter.
  `LuaRawSummary.kt`: `LuaRawFunction` gains `var implicitSelf = false`.
- `LuaSummarizerStatements.function(site, scope)`: right after `val function = raw.functions[id]`, set
  `function.implicitSelf = site.self != null`. `site.self` is non-null exactly for `function a:m()`:
  `memberFuncDecl` passes `base.takeIf { isMethod }`, and every other site passes null.
- `LuaCanonicalForm.functionOf` passes `source.implicitSelf`. `LuaSummaryNodesCodec.writeFunction` writes
  `out.writeBoolean(function.implicitSelf)` after `declaredSignature`; `readFunction` reads
  `declaredSignature` into a local, then `implicitSelf`.
- `LuaSymType.kt` (design §3.1):
  - `Generic` becomes `class Generic(val name: String, val scope: String)`, and a leaf variant
    `class Capture(val name: String, val scope: String)` follows it; each has
    `val key: String get() = genericKey(name, scope)`.
  - Top-level `internal fun functionScope(id: Int): String = "f$id"`, `internal fun classScope(name:
    String): String = "c:$name"`, `internal fun functionOfScope(scope: String): Int?` (`scope.substring(1)
    .toIntOrNull()` when `scope` starts with `f`, else null) and `internal fun genericKey(name: String, scope:
    String): String = "$name@$scope"`.
- `LuaSymTermCodec`: `const val TAG_CAPTURE = 15`. `writeLeaf` writes `Generic` and `Capture` as their tag,
  then `IOUtil.writeUTF(name)`, then `IOUtil.writeUTF(scope)`, through a private `writeScoped(out, name,
  scope)`; `readLeaf` reads both strings back in that order.
- The walk's generics carry their scope: `LuaWalkScope`'s `generics` and `functionBody`'s parameter become
  `Map<String, String>` (name to scope), `block()` and the top scope (`LuaSummarizer.walk`) pass
  `emptyMap()`, and `allGenerics(): Map<String, String> = (parent?.allGenerics() ?: emptyMap()) + generics`,
  so an inner declaration shadows an outer one. `LuaSummarizerStatements.function` passes
  `function.generics.associateWith { functionScope(id) }`, `id` being the raw function id.
- `LuaSummaryTypeScope.generics` and `LuaSummaryAnnotations.scopeOf`'s and `classTable`'s `generics`
  become `Map<String, String>`; `classTable` reads its tags under
  `generics + typeParams.associateWith { classScope(name) }`; `LuaSummarizer.applyBareTags` passes
  `emptyMap()` to `classTable` and `scopeOf`.
- `LuaSummaryTypeReader`: `named` gives `Generic(name, scope.generics.getValue(name))` when
  `name in scope.generics`; `readDistinct`'s `distinct.parameterName` goes to a new
  `private fun capture(name: String, scope: LuaSummaryTypeScope): LuaSymType` =
  `scope.generics[name]?.let { Capture(name, it) } ?: opaque()`. Delete `generic`, whose only caller this was.
- `LuaCanonicalForm.buildComposite`: `Generic` and `Capture` are rebuilt with
  `private fun canonicalScope(scope: String): String = functionOfScope(scope)?.let { functionScope(functionId(it)) } ?: scope`,
  so a summary's function scope names the function's canonical id.
- `LuaSummaryIndex.getVersion()` returns 2.
- Test support: `LuaSymRender.render` writes `Capture("T")` for a `Capture` (its `when` is exhaustive, so
  the test sources do not compile without it); it renders neither variant's scope, so no existing
  rendering changes. `LuaSummaryTypeReaderTest.testReaderForms` builds its scope as
  `LuaSummaryTypeScope(mapOf("T" to "f0"), null, raw)`.
- Tests:

  | Test | Given | Then | Mutation that turns it red |
  |---|---|---|---|
  | `LuaSummarizerTest.testImplicitSelf` | case 8b's `c.lua` | the export's table has fields `id` and `id2`; `id`'s function has params `[x]` and `implicitSelf` true, `id2`'s params `[self, x]` and `implicitSelf` false † `Q02 c.lua functions` | never setting the flag makes `id` false; setting it for every member function (`keys.isNotEmpty()`) makes `id2` true |
  | `LuaSummarizerTest.testCaptureParameter` | `Q05`'s `f.lua` | global `new`'s function has param `name` rendering `Capture("T")`; global `plain`'s, `Generic("T")` † `Q05 f.lua params` | reading `parameterName` as `Generic` gives `Generic("T")` for `new` |
  | `LuaSummarizerTest.testGenericScopes` | `Q20`'s `s.lua` | functions `0` and `1` have their param's scope `f0` and `f1` (each its own `local`), and the table holding `v` has `v`'s scope `c:Box` † `Q20 design` | not rewriting the scope in the canonical form gives function 0 `f1` and function 1 `f0`, the raw ids † `Q20 noScopeRemap`; reading class tags with the enclosing scope only gives `v` no `Generic` ‡ |
  | `LuaFileSummaryExternalizerTest.testFunctionFlagsRoundTrip` | a raw summary whose export is `FunctionRef(0)`; raw function 0 with `generics = [T]`, one param `name` typed `Capture("T", "f0")`, `implicitSelf = true`; a second raw summary the same with `implicitSelf = false` | `read(save(s))` of the first has `implicitSelf` true, its param renders `Capture("T")` with scope `f0`, and its digest equals the first's; the two summaries' digests differ ‡ | not writing the flag reads back false and gives the two equal digests; writing `Capture` under `TAG_GENERIC` reads back `Generic("T")`; not writing the scope fails the read |

  `Q05`'s `f.lua`: `---@class Dog` / `---@field bark number` / `local Dog = {}` / `---@generic T` /
  ``---@param name `T` `` / `---@return T` / `function new(name) end` / `---@generic T` / `---@param name T` /
  `---@return T` / `function plain(name) end` / `return Dog`.

  `Q20`'s `s.lua`: `---@class Box<T>` / `---@field v T` / `local Box = {}`, then under `---@generic T` /
  `---@param x T` / `---@return T` each of `local function f(x) return x end` and
  `local function g(x) return x end`, then `return { a = g, b = f, box = Box }`. Raw ids follow source order
  (`f` 0, `g` 1); the canonical walk reaches `g` first through the sorted export fields, so `g` is 0 and `f` 1.

**Phase 2: R4's arguments and R5.**
- `LuaLinkCalls.kt`: a call's arguments, self-inclusive (design §3.3 Receiver alignment), as
  `internal class LuaCallArgs(val file: LuaLinkFile?, val env: LuaGenericEnv, val leading: List<LuaLinkValue>,
  val terms: List<LuaSymType>)`: `leading` are values already evaluated (a method call's receiver, a
  `__call` table), then `terms`, evaluated in `file` under `env`. `fun withLeading(value: LuaLinkValue)`
  returns a copy with `value` first in `leading`. `companion object { val NONE = LuaCallArgs(null,
  LuaGenericEnv.EMPTY, emptyList(), emptyList()) }`.
  - `call(atom, slot, args: LuaCallArgs)`; `callFunction` and `callTable` gain the same third argument.
  - `callHole` passes `LuaCallArgs(file, env, emptyList(), term.args)`; `methodHole` passes
    `LuaCallArgs(file, env, listOf(receiver), term.args)`, `receiver` being the value it already evaluates once.
  - `callTable` calls each `__call` atom with `args.withLeading(LuaLinkValue.of(atom))`.
  - `callFunction`, after finding `returned` (design §3.3 R4, Empty values, Pending and projection):
    ```kotlin
    val callee = LuaBindCallee(file, function)
    val result = eval.binder.bind(callee, args)
    if (result === LuaBindResult.NONE) return eval.eval(file, returned, atom.env)
    val mentioned = eval.binder.mentioned(file, returned)
    if (result.pending.any { it in mentioned }) return LuaLinkValue.EMPTY
    return eval.eval(file, returned, atom.env.shadowedBy(result.bound.filterKeys { it in mentioned }))
    ```
- `LuaLinkValue.kt`: `LuaGenericEnv` gains `fun shadowedBy(more: Map<String, LuaLinkValue>): LuaGenericEnv`,
  `plus` with `merged.putAll(more)` in place of the union, so a name in both takes `more`'s value (design
  §3.3 R4). `plus` stays for its existing callers.
- `LuaLinkMembers.classEnv` binds `names.map { genericKey(it, classScope(atom.name)) }.zip(atom.args)`, the
  class's type parameters under their scoped names (design §3.3 R3).
- `LuaGenericBinder.kt`, R5 as design §3.3 states it, ported from the prototype's file of that name:
  - `internal data class LuaBindArg(val value: LuaLinkValue, val literal: String?)`;
    `internal class LuaBindCallee(val file: LuaLinkFile, val function: LuaSymFunction)`;
    `internal class LuaBindResult(val bound: Map<String, LuaLinkValue>, val pending: Set<String>)` with
    `companion object { val NONE = LuaBindResult(emptyMap(), emptySet()) }`.
  - A private `LuaBindings(callee)` holding `generics: Set<String>` =
    `callee.function.generics.map { genericKey(it, functionScope(callee.function.local)) }.toSet()`, the
    callee's own type parameters only; `values: SortedMap<String,
    LuaLinkValue>` with `fun add(name, value)` joining by union; `emptyArguments: MutableSet<String>`; an
    identity set `entered` of the `TableRef` and `FunctionRef` terms already matched, so no signature term
    is entered twice; and `fun result(): LuaBindResult`:
    ```kotlin
    val bound = values.filterValues { !it.isEmpty() }.toSortedMap()
    return LuaBindResult(bound, (emptyArguments - bound.keys).toSet())
    ```
  - `internal class LuaGenericBinder(private val eval: LuaLinkEval)` with
    `fun bind(callee: LuaBindCallee, args: LuaCallArgs): LuaBindResult`: `LuaBindResult.NONE` when
    `callee.function.generics` is empty (no argument is evaluated); else
    ```kotlin
    val bindings = LuaBindings(callee)
    val aligned = aligned(callee.function, values(args))
    callee.function.params.forEachIndexed { i, param ->
        val arg = aligned.getOrNull(i) ?: return@forEachIndexed
        val type = param.type ?: return@forEachIndexed
        if (arg.value.isEmpty()) bindings.emptyArguments += mentioned(callee.file, type)
        match(type, arg, bindings)
    }
    return bindings.result()
    ```
  - `private fun values(args: LuaCallArgs): List<LuaBindArg>`: `leading` as `LuaBindArg(it, null)`, then each
    term as `LuaBindArg(eval.eval(file, it, env), (it as? LuaSymType.Str)?.value)`; only `leading` when
    `file` is null.
  - `private fun aligned(function: LuaSymFunction, args: List<LuaBindArg>)`: `args.drop(1)` when
    `function.implicitSelf`, else `args`.
  - `private fun match(term: LuaSymType, arg: LuaBindArg, bindings: LuaBindings)`, one branch per R5 case,
    delegating to `captureOf`, `matchTable`, `matchFunction`, `matchClass` and `matchDictionary` (each
    `(term, arg, bindings)`). `Generic` and `Capture` bind `term.key`, and only when `term.key in
    bindings.generics`. `matchTable` reads a table atom's index value through `eval.index(atom)`,
    whose `private` modifier is dropped, and each field through `eval.members.member(atom, name)`;
    `matchFunction` calls `eval.calls.call(atom, slot, LuaCallArgs.NONE)`.
  - `fun mentioned(file: LuaLinkFile, term: LuaSymType): Set<String>` =
    `mentionCache.getOrPut(term) { LuaMentions(file.summary, true).of(term) }` and
    `fun mentionedByValue(file, term)` = the same over `valueCache` with `LuaMentions(file.summary, false)`;
    both caches are `IdentityHashMap<LuaSymType, Set<String>>` fields of the binder, which belongs to one
    `LuaLinkEval`: one per SCC link (`LuaSccLinker`) plus the reader's (`LuaLinkSession`). A summary's terms
    do not change within a session.
  - A private class `LuaMentions(private val summary: LuaFileSummary, private val throughFunctions:
    Boolean)` with an identity set `seen` and
    ```kotlin
    fun of(term: LuaSymType): Set<String> {
        if (!seen.add(term)) return emptySet()
        return when (term) {
            is LuaSymType.Generic -> setOf(term.key)
            is LuaSymType.Capture -> setOf(term.key)
            else -> children(term).flatMap { of(it) }.toSet()
        }
    }
    ```
    `private fun children(term: LuaSymType): List<LuaSymType>` lists exactly the subterms design §3.3
    Mentions names (a `VarRef`'s `summary.vars[local]`; a `TableRef`'s fields, bases and `indexValue`; a
    `FunctionRef`'s parameter types and `declaredReturns ?: inferredReturns` only when
    `throughFunctions`), and `emptyList()` for every other term.
  - Every function is under 30 logic lines and 3 arguments, and none uses `!!`. The binder's loops are
    bounded by one signature's parameters and one argument's atoms, and the mention walk by one summary's
    terms; the recursion R5 enables is bounded in `LuaLinkEval` (below).
- `LuaLinkEval.kt` (design §3.3 Cells and Evaluation):
  - `val binder = LuaGenericBinder(this)` after `patches`; `eval` maps `Generic` and `Capture` to
    `env[term.key] ?: Unknown("generic")`, and `VarRef` to `variable(file, term, env)`.
    `LuaLinkReader.call` passes `LuaCallArgs.NONE`, so a reader's call binds nothing.
  - `internal data class LuaHoleKey(val fileId: Int, val term: LuaSymType, val envKey: String)`, a
    top-level class in `LuaLinkEval.kt`. `LuaSymType` compares by identity, so the key is one term of one
    file under one env.
  - Field `private val holeMemo = HashMap<LuaHoleKey, LuaLinkValue>()`;
    `compute(cell)` starts with `holeMemo.clear()`. `holeDepth` stays.
  - `hole(file, term, env)` loses its depth check and its `holeDepth` bookkeeping: it is the `when` over the
    hole kinds alone. Every re-evaluation, of a hole or of a variable, goes through one function:
    ```kotlin
    private fun reEvaluated(key: LuaHoleKey, evaluate: () -> LuaLinkValue): LuaLinkValue {
        holeMemo[key]?.let { return it }
        if (holeDepth > HOLE_DEPTH) return LuaLinkValue.EMPTY
        ProgressManager.checkCanceled()
        holeMemo[key] = LuaLinkValue.EMPTY
        holeDepth++
        try {
            val value = evaluate()
            holeMemo[key] = value
            return value
        } finally {
            holeDepth--
        }
    }
    ```
  - `holeValue`: the cell for an empty env, as now; else
    `reEvaluated(LuaHoleKey(file.fileId, term, env.key)) { hole(file, term, env) }`.
  - `private fun variable(file: LuaLinkFile, term: LuaSymType.VarRef, env: LuaGenericEnv): LuaLinkValue`:
    the cell (`cells.variable(file, term.local)`) when `env` is empty, when `summary.vars[term.local]` is
    absent, or when no name of `binder.mentionedByValue(file, term)` is bound in `env`; else
    `reEvaluated(LuaHoleKey(file.fileId, term, env.key)) { union(vars.map { eval(file, it, env) }) }`. The
    in-progress empty value of `reEvaluated` cuts a variable that reaches itself under the same env.
- Fixtures, beyond the requirements cases:
  - `Q03` (case 10b's): `wrap.lua` = `---@generic T` / `---@param x T` / `---@return T[]` /
    `function wrap(x) return { x } end`; `ga.lua` = `A = { name = "a", w = wrap(B.name) }`; `gb.lua` =
    `B = { name = "b", w = wrap(A.name) }`. Swapped: the same with the two file names exchanged, so the
    other global's cells come first in the SCC.
  - `Q06`: `s.lua` = `---@class Box<T>` / `local Box = {}`, then, each under `---@generic T` (`K, V` for
    `pick`), `---@param list T[]` / `---@return T` / `function first(list) end`; `---@param t table<K, V>` /
    `---@return K` / `---@return V` / `function pick(t) end`; `---@param f fun(): T` / `---@return T` /
    `function run(f) end`; `---@param b Box<T>` / `---@return T` / `function unbox(b) end`;
    `---@param o { item: T }` / `---@return T` / `function item(o) end`; `---@param x T|nil` /
    `---@return T` / `function opt(x) end`; and `return Box`. `h.lua` = `local k, v = pick({ a = 1 })` /
    `---@type Box<string>` / `local b = nil` / `return { first = first({ 1, 2 }), k = k, v = v, run =
    run(function() return "s" end), unbox = unbox(b), item = item({ item = true }), opt = opt("s") }`.
  - `Q08`: `g.lua` = `---@generic T` / `---@param x T` / `function id(x) return x end` / `---@generic T` /
    `---@param x T` / `function box(x) return { x } end` (no `@return`); `h.lua` = `return { a = id("a"),
    b = box("a") }`.
  - `Q09`: `c.lua` = `local mt = {}` / `mt.__index = mt`, then under `---@generic T` / `---@param x T` /
    `---@return T` both `function mt:__call(x) return x end` and `function mt.call2(self, x) return x end`,
    then `local c = {}` / `setmetatable(c, mt)` / `return { a = c("s"), b = c:call2("s"), c = c }`.
  - `Q10`: `h.lua` = `---@generic T` / `---@param x T` / `function loop(x) return loop({ x }) end` /
    `return loop(1)`. Its summary: var 0 (`loop`) is `FunctionRef(0)`, var 1 (`x`) `Generic("T")`, the
    function's inferred return `Call(VarRef(0), [TableRef(0)], 0)` † `Q17`.
  - `Q12`: `f.lua` = `---@generic T, U` / `---@param a T` / `---@param b U` / `---@return T[]` /
    `function f(a, b) end`; `h.lua` = `local t = {}` / `return { r = f(1, t.nope), e = t.nope }`.
  - `Q14`: `Q12`'s `f.lua`; `ga.lua` = `A = { name = "a", w = f(1, B.name) }`; `gb.lua` =
    `B = { name = "b", w = f(1, A.name) }`: the unmentioned argument `b` is empty in the first pass and
    filled in the second. Swapped as `Q03`.
  - `Q15`: `h.lua` = `---@generic T` / `---@param n T` / `function walk(n) return walk(n.left) or
    walk(n.right) end` / `local t = {}` / `t.left = t` / `t.right = t` / `return walk(t)`.
  - `Q16`: `s.lua` = under `---@generic T` (`K, V` for `keys`) each of `---@param t T[]` / `---@return T[]`
    / `function copy(t) end`; `---@param o { item: T }` / `---@return T` / `function item(o) end`;
    `---@param t table<K, V>` / `---@return K[]` / `function keys(t) end`; `---@param list T[]` /
    `---@return T` / `function first(list) end`; `h.lua` = `return { c = copy({}), i = item({}), k =
    keys({}), f = first({}) }`.
  - `Q18`: `s.lua` = `---@class Box<T>` / `---@field v T` / `local Box = {}` / `Box.__index = Box`, then
    under `---@generic T` / `---@param x T` each of `function f(x) local b = Box return b end` and
    `function g(x) local o = {} setmetatable(o, Box) return o end`, then `return Box`; `h.lua` =
    `local Box = require("s")` / `local fb = f("s")` / `local go = g("s")` / `return { fb = fb, fv = fb.v,
    go = go, gv = go.v, box = Box, bv = Box.v }`. `b`'s and `o`'s values reach `Box`'s table, whose field
    `v` is the class's `T`, while `f` and `g` bind their own `T`; `setmetatable`'s base is `Box.__index`
    (I6), hence that line.
  - `Q19b`: `h.lua` = `---@generic T` / `---@param x T` / `function d(x)` / `local a0 = x`, then for each
    `i` from 1 to 22 `local b<i> = a<i-1>` / `local c<i> = a<i-1>` / `local a<i> = b<i> or c<i>`, then
    `return a22` / `end` / `return d("s")`: each level writes one variable from two that read the previous
    one, under the env `d("s")` binds. `Q19` is the same with 18 levels.
- Tests, `LuaLinkGenericsTest`, each through a fresh `LuaLinkSession` and `LuaLinkRendering`, as
  `LuaLinkerTest`; a member is `reader.member(export, name)`, and a node's key is `LuaLinkAtom.key`:

  | Test | Given | Then | Mutation that turns it red |
  |---|---|---|---|
  | `testCase8GenericCall` | case 8 | `export(h.lua)` is `{string}` † `Q01 design` | no binding gives `{?generic}` † `Q01 noBind` |
  | `testCase8bReceiverAlignment` | case 8b | `a`, `b`, `c` and `d` are each `{string}` † `Q02 design` | never prepending the receiver: `b` is the table `C` and `c` is `{?generic}` (`id2`'s `x` has no argument, so `T` is unbound) † `Q02 noPrepend`; always prepending: `a` and `b` are the table `C` † `Q02 alwaysPrepend` |
  | `testCallMetamethodAlignment` | `Q09` | `a` and `b` are `{string}` † `Q09 design` | ignoring `implicitSelf` binds `mt:__call`'s `x` to `c`, so `a` renders `c`'s table † `Q09 alwaysPrepend`; not prepending the `__call` table gives `a` `{?generic}` † `Q09 noCallLeading` |
  | `testCapture` | `Q05`'s `f.lua`; `h.lua` = `local n = "Dog"` / `return { a = new("Dog"), b = new(n), c = plain("Dog"), d = new("Dog").bark }` | `a` `{C:Dog}`, `b` `{?generic}` (a variable is not a literal), `c` `{string}`, `d` `{number}` † `Q05 design` | binding a `Capture` from the argument's value, or Phase 1's reading of `parameterName` as `Generic`, gives `a` `{string}` ‡ |
  | `testStructuralBindings` | `Q06` | `first` `{number}`, `k` `{string}`, `v` `{number}`, `run` `{string}`, `unbox` `{C:string}`, `item` `{boolean}`, `opt` `{string}` † `Q06 design` | each case of R5 dropped turns its own member `{?generic}`: `TableRef`'s `indexValue`: `first`; its fields: `item`; `table<K, V>`'s keys: `k`, its values: `v`; `FunctionRef`: `run`; class arguments: `unbox`; `Union`: `opt` ‡ (with no binding every one is `{?generic}` † `Q06 noBind`) |
  | `testGenericDepthBound` | `wrap.lua` as `Q03`; `h.lua` = `return { d1 = wrap(1), d2 = wrap(wrap(1)), d3 = wrap(wrap(wrap(1))), d4 = wrap(wrap(wrap(wrap(1)))) }` | `d1` `{T0{}B[]I{number}}`, `d3` `{T0{}B[]I{T1{}B[]I{T2{}B[]I{number}}}}`, `d4` `{?generic-depth}` † `Q07 design` | `LuaLinkEval.node` without `bounded` gives `d4` a fourth nested table ‡ |
  | `testReturnThroughParameter` | `Q08` | `a` `{string}`, `b` `{T0{}B[]I{string}}` † `Q08 design` (the engine gives `a` `string` † `Q08 engine`) | reading every `VarRef` from its cell gives `a` `{?generic}` and `b` `{T0{}B[]I{?generic}}` † `Q08 noVarEnv` |
  | `testRecursiveFunctionValue` | `Q10` | `export(h.lua)` is `{}` † `Q10 design` | walking into `FunctionRef`s for the `VarRef` rule evaluates `loop`'s own variable under the growing env, so the callee reaches `generic-depth` and the export is `{?call-of-unknown}` † `Q10 varThroughFunctions` |
  | `testEmptyBindingIsPending` | `Q03` | `member(global("A"), "w")` and `member(global("B"), "w")` are each `{T0{}B[]I{string}}` † `Q03 files=ga,gb design` | evaluating a pending call: `A.w` is `{T0{}B[]I{?generic}\|T1{}B[]I{string}}` † `Q03 files=ga,gb noPending` |
  | `testEmptyBindingIsPendingSwapped` | `Q03` swapped | as above † `Q03 files=gb,ga design` | as above, on `B.w` † `Q03 files=gb,ga noPending` |
  | `testPendingOnlyForReturnedNames` | `Q12` | `r` `{T0{}B[]I{number}}`; `e` `{}` † `Q12 design` | pending on any empty argument gives `r` `{}` † `Q12 pendingAnyName` |
  | `testUnmentionedArgumentIsProjected` | `Q14` | `A.w` and `B.w` each hold one atom, keyed `…[T={0:number}]`, rendering `{T0{}B[]I{number}}` † `Q14 files=ga,gb design` | the full `bound` in the env: `A.w` holds two atoms, `[T={0:number}]` and `[T={0:number},U={0:string}]` † `Q14 files=ga,gb noProject` |
  | `testUnmentionedArgumentIsProjectedSwapped` | `Q14` swapped | as above † `Q14 files=gb,ga design` | as above, on `B.w` † `Q14 files=gb,ga noProject` |
  | `testNonEmptyArgumentWithEmptyBinding` | `Q16` | `c` `{T0{}B[]I{?generic}}`, `i` `{?generic}`, `k` `{T0{}B[]I{?generic}}`, `f` `{?generic}` † `Q16 design` | pending on a name whose derived binding is empty: all four `{}` † `Q16 pendingOnDerived` |
  | `testDoubleRecursionIsMemoised` | `Q15`, linked inside `ProgressManager.getInstance().runProcess(…, indicator)` with an `EmptyProgressIndicator` that a `java.util.Timer` cancels after 10 s | the export is `{}` and no `ProcessCanceledException` is thrown † `Q15 design` (13 ms, 30 re-evaluations) | no record: the link is still running at 20 s, after more than 24 million re-evaluations, and the indicator's cancellation ends it with `ProcessCanceledException` † `Q15 noMemo` |
  | `testVariableDiamondIsRecorded` | `Q19b`, linked as above with the indicator cancelled after 2 s | the export is `{string}` and no `ProcessCanceledException` is thrown † `Q19b cancel@1s design` (34 ms, 1700 re-evaluations) | no record: cancelled at 1 s after about 3 million re-evaluations † `Q19b cancel@1s noMemo`; uncancelled, that link takes 4.4 s and about 21 million † `Q19b cancel@1s noMemoNoCancel`, so a 2 s cancellation ends it |
  | `testClassGenericNotCaptured` | `Q18` | `fb` and `box` are each one atom, `Box`'s table with no env, rendering `{T0:Box{__index={#0};v={?generic};}B[]}`; `fv`, `gv` and `bv` are `{?generic}` † `Q18 design` | keying generics by name alone: `fb`'s atom carries `[T={0:string}]`, and `fv` and `gv` are `{string}` † `Q18 unscoped` |
  | `testScopeNumbering` | `Q20`'s `s.lua`; `h.lua` = `local s = require("s")` / `return { a = s.a(1), b = s.b("x") }` | `export(h.lua)` is `{T0{a={number};b={string};}B[]}` † `Q20 design export` | not rewriting the scope: `a` and `b` are `{?generic}` † `Q20 noScopeRemap export` |

  Measured cost of the record on the other fixtures (re-evaluations, record on / off): `Q19` 1176 / 27.5
  million (8 s) † `Q19`; `Q15c` (`Q10`'s `loop`) 32 / 196; `Q15b` (`walk({ n }) or walk({ n, n })`, a
  growing env) 360 / more than 8.8 million, cancelled at 20 s † `Q15b`, `Q15c`.

  Three rules have no test that turns red, each for a stated reason:
  - **`checkCanceled` in `reEvaluated`.** With the record, a cell's evaluation does one re-evaluation per
    distinct key and ends in milliseconds († `Q15 design`, `Q19b cancel@1s design`), so a cancellation is
    seen by `LuaSccLinker.pass`'s check before the next cell, with or without this one. It is visible only
    with the record off: `Q19b cancel@1s noMemo` ends at 1 s, `noMemoNoCancel` runs on to 4.4 s † `Q19b`;
    `Q15 noMemo` is ended at 20 s by it † `Q15 noMemo`. The probes are its evidence.
  - **A depth-cut result is recorded** (design §3.3 Cells), so the record bounds the total work even past
    `HOLE_DEPTH`. Recording it changed no value of any probe (every `recordCut` line of `probe.txt` equals
    its `design` line); telling the two apart needs a key first read just above the cut, with a value cut short
    beneath it, and read again from shallower in the same cell, which none of these fixtures does.
  - **The callee's bindings shadow the atom's env.** Joining them instead changed no value of any probe
    (every `unionEnv` line equals its `design` line). With scoped names a clash needs a node of function `F`
    carrying `F`'s own binding, which only `F`'s own body could build, and that body reaches `F` only
    through a variable, whose value is read from its cell (`mentionedByValue` does not enter functions).


**Where R5 stops.** Each is measured, follows from design §3.3 as written, and is reported rather than tested:
- **A binding that is non-empty but not yet complete is still captured** (Gap 2.7). With `A = { name = "a",
  s = "x", w = wrap(B.v) }` and `B = { v = 1 }` / `B.v = A.s`, `A.w` is `{T0{}B[]I{number|string}}` when
  `A`'s file sorts first and `{T0{}B[]I{number|string}|T1{}B[]I{number}}` when `B`'s does † `Q04 design`. It
  is deterministic, as design §3.3 requires.
- **A function held in a variable keeps its cell.** `mentionedByValue` does not enter a `FunctionRef`, so a
  local function that closes over `T` is called through its cell's node, under the empty env; `Q10`'s
  mutation row shows the alternative.
- **Recursion through a binding stops at the hole guard and the hole record.** `Q10` links to `{}` †
  `Q10 design`, and `testHoleGuard` is unchanged † `Q11 design`.

**Phase 3: the sweep.** No new sweep: `LuaLinkExportSweepTest` runs with R5 on. Its gates are TYPE-25-02's:
the same rendering in URL and reverse URL order, no capped SCC, nothing logged as an error. † Executed
2026-12-05 on `5ca840bd` plus the prototype (`-PwithLinkSweep --rerun --no-build-cache`; `sweep.jsonl` and
`sweep.log` in the evidence folder): 35 members, 0 differ, 0 capped, 0 off-edge, max passes 9, link
time 12736 ms in all. Engine-equal coverage is 20547 / 23040 (0.8918) against TYPE-25-02's gate run's
20549 / 23042; the whole difference is opensmce's `engineKnownPaths`, 3719 against 3721, a count the
sweep takes from the engine alone (`engineKindsOf`), and it varies between runs of the same engine: an earlier prototype run on the same commit counted 3721
(`sweep-earlier-prototype.jsonl`). The
linker changes no comparison on the corpus, so the sweep guards determinism and termination, and the
`LuaLinkGenericsTest` fixtures carry R5's behaviour.

**Exit.** `tooling/gce-builder/gce-builder.sh run test` green, with every test above and every existing
test in `type/link/` passing unchanged; `ktlintCheck` green; `run "test -PwithCorpus --rerun
--no-build-cache"` with every baseline unchanged (no consumer reads the linker); and one `-PwithLinkSweep`
run passing its gates. The switch and every consumer are untouched.

### TYPE-25-04: Incremental relink
- **Scope:** the monotone link (the union join with read-out absorption, monotone R5 with the bare class, the empty generic fallback) and the settled
  link (design §3.3); recorded reads with fine-grained entries, hole keys, `LuaLinkState` and the DRed relink,
  change detection and cutoff 1, watches, `refresh()`, `LuaLinkReadTracker` and `compareAndSet` publication
  (design §3.5); the relink fuzzer; requirements cases 5, 9, 10 and 10b.
- **Size:** M. **Depends on:** TYPE-25-02, TYPE-25-03.
- **DRs before its detailed plan:** DR-07, DR-08, DR-12, DR-13, DR-14 (all done).

#### Detailed plan
New code is in `net.internetisalie.lunar.lang.psi.types.link`; unit tests go in
`src/test/kotlin/net/internetisalie/lunar/type/link/`, sweeps in `src/test/kotlin/net/internetisalie/lunar/corpus/`.
The story extends `LuaSccLinker`, `LuaLinkSession`, `LuaLinkEval`, `LuaLinkJoin`, `LuaGenericBinder`,
`LuaLinkCells`, `LuaLinkCellStore`, `LuaLinkFiles`, `LuaLinkPatches`, `LuaLinkMeter`, `LuaLinkService` and
`LuaSourceChangeTracker`, and replaces nothing: `LuaLinkSession` stays the from-scratch linker, used by the
service for a closure outside the state and by every test as the oracle. Nothing calls the service before
TYPE-25-05, so no user-visible answer changes.

The executed reference is DR-14's prototype, `~/.cache/claude-scratch/type-25-dr13/fine2/src/`: in
`Dr08Engine.kt`, `Dr08B`'s DRed path with the cutoff off is the relink; `probe.diff` holds every production hook,
the fine entries (`dr13.fineStruct`, `dr13.finePatches`), monotone R5 (`Dr12.mono`) and the generic fallback
(`dr13.monoGeneric`); `Dr13FuzzTest.kt` is the fuzzer. DR-12's `dr12-linker-change.diff`
(`~/.cache/claude-scratch/type-25-dr12/prototype/`) holds the settle as `tighten`. A value marked † was printed
by a run named in its row; a value marked ‡ has no run and is confirmed by the production test, which the row's
mutation must turn red.

**Where production differs from the prototype.**

| Prototype | Production | Reason |
|---|---|---|
| static recorder and switches (`Dr08`, `Dr12`, `Dr13`), DR-13's rule kept beside DRed | `LuaLinkReadRecorder` through `LuaLinkFiles`; DRed only, no switches | probe-only |
| state as `HashMap`s mutated in place, a baseline per edit | immutable `LuaLinkState`, copy-on-write per file, published by `compareAndSet`, persisting across edits | design §3.5; engineering contract §3 |
| ties by cell key unless switched | `LuaLinkKeyOrder`, history-free; cell-key order only as the fuzzer's second order | design §3.5 Key order |
| fix C: a hole renders with its entry number | a HOLE cell keyed by its hole text's name id | DR-13 class C without fix C's cost (DR-14, Not measured) |
| join and generic fallback in cells behind flags; value-level absorption only in the Gate 0 sweep's kinds | union join and empty fallback in the link; value-level absorption at every read-out site and `Unknown("generic")` in the reader | design §3.3, Read-out absorption |
| `Dr12.classAtoms` gives no atom on an empty argument | the bare `Class(n, [])` always, beside the instantiated atoms | without it a zero-argument call to a function returning a generic class loses its class (DR-14, Gate 0 premises) |
| the linker's settle (`tighten`) after every uncapped link | skipped when the last pass was exact | the skipped round would change nothing (design §3.3, Settling an SCC) |

**Phase 0: the monotone link and the read-out (Gate 0).** This phase changes the linker's semantics only and
lands first.
- `LuaLinkJoin.join(contributions: List<LuaLinkValue>): LuaLinkValue` becomes the plain union; its absorbing
  rule moves to `LuaLinkReadOut.kt`: `internal object LuaLinkReadOut { fun of(value: LuaLinkValue): LuaLinkValue }`,
  design §3.3 Read-out absorption (drop `Unknown` atoms when a known atom is present; drop a bare
  `Class(n, [])` when a `Class(n, as)` with arguments is present).
- `LuaLinkEval(inputs: LuaLinkInputs, val readOut: Boolean)`. `LuaSccLinker.link` builds it with `readOut =
  false`; `LuaLinkSession.reader` is `LuaLinkReader(LuaLinkEval(inputs, readOut = true))`. The read-out sites of
  design §3.3 wrap their returned value in `LuaLinkReadOut.of`: `LuaLinkSession.export`, `declaration`, `global`;
  `LuaLinkReader.classMembers`, `member`, `call` and `evalAt`. `LinkedKinds` reads through the reader, so it
  sees the same values. `LuaLinkSession` gains `cellValues(): Map<LuaLinkCell, LuaLinkValue>`, every linked
  cell's raw value (the oracle of Phase 2's keyed form).
- Generic fallback: `LuaLinkEval.eval`'s `Generic` and `Capture` arms (`LuaLinkEval.kt:61-62`) give
  `LuaLinkValue.EMPTY` when unbound and `readOut` is false, else `Unknown("generic")` as today.
- Monotone R5 (design §3.3, Monotone instantiation), ported from `Dr12.combinations` and `Dr12.classAtoms`
  (`probe.diff`): `LuaLinkCalls` evaluates a function's returned term once per combination of single atoms of
  the bound names it mentions and unions the results; `LuaLinkEval.classRef` emits `Class(n, [])` and one
  `Class` atom per combination of single argument atoms (only the bare atom when an argument is empty, where
  `Dr12.classAtoms` returned none, `Dr08Hooks.kt:246-250`); `MAX_COMBINATIONS = 256`, past which the returned
  term is evaluated once under the union env and `classRef` emits `Class(n, [])` and one joint `Class(n, args)`
  over the whole argument values, a relink that crosses it dropping (`Dr08Hooks.kt:252-254` in `gate0/src/` emits the joint atom alone; the bare atom
  is added so that crossing the cap keeps it).
- `LuaLinkSemantics.kt`: `@TestOnly internal enum class LuaLinkSemantics { MONOTONE, LEGACY }`, a parameter of
  `LuaLinkSession(project, semantics: LuaLinkSemantics = MONOTONE)` passed to `LuaSccLinker` and both
  `LuaLinkEval`s. `LEGACY` is today's linker: the link and the reader absorb per contribution in
  `LuaLinkJoin`, the link gives `Unknown("generic")`, binds the union env and builds one `Class` atom over the
  joint arguments, and no read-out applies. It exists only for Gate 0's export diff and is deleted, with the
  diff, in the first commit after Gate 0 passes.
- `src/test/kotlin/net/internetisalie/lunar/corpus/LinkExportDiff.kt`: for one member, walks the paths
  `LinkedKinds` walks (`R`, `R.f`, `R.f()`, `G:name`, depth 2) in a `LuaLinkSession(project, LEGACY)` and in a
  `LuaLinkSession(project)`, each through its own reader, so the new side is read out. It compares each path's
  atoms by identity: `Prim` by kind, `Unknown` by reason, `Class` by name, `Node` by ref. It ignores a `Node`'s
  env, a `Class`'s arguments, atom order and how many atoms share one identity, so monotone R5's split of one
  atom into several is `same`; a path on one side only has no atoms on the other. Each path gets one class:
  `same`; `gained` (new holds every old identity and more); `generic-lost` (every old identity missing from new
  is `Unknown("generic")`); `unknown-lost` (every missing identity is some other `Unknown`); else `known-lost`.
  `LuaLinkExportSweepTest` runs it per member when `lunar.linkSweep.semanticsDiff` is set (`build.gradle.kts`:
  `-PlinkSemanticsDiff` sets it, beside `withLinkSweep`'s block), appending to
  `build/link-sweep/semantics-diff.jsonl` one `{"member","path","old","new","change"}` row per path not `same`
  (renderings by `LuaLinkRendering` through that side's reader) and one `{"member","counts"}` row per member.
- Expectations this phase changes. Each is the only edit allowed to an existing `type.link` test; every other
  assertion in `src/test/kotlin/net/internetisalie/lunar/type/link/` stays as it is. The other `?generic` and
  `generic` expectations there do not change: `{?generic-depth}` (`LuaLinkGenericsTest.kt:193`) is the depth
  bound; `LuaLinkValueTest.kt:33` builds the atom directly; and the renderings at `LuaLinkGenericsTest.kt:301`
  (`c`, `k`) and `:385` evaluate the unbound name in the reader, as the only atom of its value. The bare class
  atom changes none: the one rendered class with arguments, `{C:Box<{?alias-cycle}>}`
  (`LuaLinkerTest.kt:222`), is an export, read out, so its bare `C:Box` is dropped; `unbox(b)`
  (`LuaLinkGenericsTest.kt:168-172`) binds through `matchClass`, which a bare atom (no arguments) does not reach.
  Of the package's `|?` renderings, the `testJoinKeepsOwnUnknown` and `testPassCap` rows below are the ones holding a known atom.

  | Test | Line | Old | New | Reason |
  |---|---|---|---|---|
  | `LuaLinkGenericsTest.testCapture`, `b` | 127 | `{?generic}` | `{}` | `new(n)` is a call hole, a cell; `n` is not a literal, so `T` is unbound and the link gives the empty value |
  | `LuaLinkGenericsTest.testNonEmptyArgumentWithEmptyBinding`, `i` | 301 | `{?generic}` | `{}` | `item({})` is a call hole; `{}` has no `item`, so `T` is unbound in the link |
  | the same test, `f` | 301 | `{?generic}` | `{}` | `first({})` is a call hole; `{}` has no index value |
  | `LuaLinkGenericsTest.testClassGenericNotCaptured`, `fv`, `gv`, `bv` | 394 | `{?generic}` each | `{}` each | each is a `Field` hole, a cell; `Box`'s `T` is unbound, so `v` is empty in the link |
  | `LuaLinkerTest.testJoinKeepsOwnUnknown` | 146 | `{T0{}B[]\|?field-of-unknown}` | `{T0{}B[]}` | `classMembers` is a read-out: a value with a known atom loses its `Unknown`s, its own contribution's included |
  | `LuaLinkerTest.testPassCap`, field `f06` | 255 | `{number\|?link-cap}` | `{number}` | the rendering reads the field through `evalAt`, a read-out; the cap stays asserted by `capped` (`:264`) |

- Tests (`LuaLinkerTest`, `LuaLinkGenericsTest`):

  | Test | Given | Then | Mutation that turns it red |
  |---|---|---|---|
  | `testJoinAtReadOut` | `a.lua` = `local r = g` / `return r`; `b.lua` = `g = 1`; `c.lua` = `g = require("nosuch")` (`b` and `c` link before `a`) | `export(a.lua)` is `{number}`; in `cellValues()`, `a.lua`'s export cell is `{number\|?require-external}` ‡ | the linker absorbing: the cell is `{number}`; no read-out at `export`: `{number\|?require-external}` ‡ |
  | `testUnboundGenericEmptyInLink` | `m.lua` = `---@generic T` / `---@return T[]` / `local function mk() end` / `local e = mk()[1]` / `return { e = e, l = mk() }` | `member(export(m.lua), "e")` is `{}`; the rendering of `member(export(m.lua), "l")` holds `I{?generic}` ‡ | the link giving `Unknown("generic")`: `e` is `{?generic}` ‡ |
  | `testMonotoneInstantiation` | `Q03`'s `wrap.lua`; `h.lua` = `local v = 1` / `v = "s"` / `return { w = wrap(v) }` | `member(export(h.lua), "w")` holds two table atoms, one with index `{number}` and one with `{string}` ‡ | the union env: one atom, index `{number\|string}` ‡ |
  | `testZeroArgGenericClassKept` | `r.lua` = `---@class Result<T>` / `local R = {}` / `---@generic T` / `---@return Result<T>` / `function R.ok() end` / `return R.ok()` (fallo's shape) | `export(r.lua)` holds a `Class` atom named `Result` ‡ | dropping the bare-class emission: `{}` ‡ |

- **Gate 0.** All of:
  - `type.link` green, with only the expectations listed above changed;
  - one `builder-run libvirt "test -PwithLinkSweep -PlinkSemanticsDiff --rerun --no-build-cache --tests
    *LinkExportSweep*"` with its other gates passing and engine-equal coverage, read out, at least 0.8917:
    today's 0.8918 less the 2 paths by which two runs of one engine differed (TYPE-25-03 Phase 3, opensmce 3719
    against 3721), DR-14's Gate 0 premises measuring the read-out before the bare-class change;
  - in that run's export diff, no `known-lost` path. `generic-lost` and `unknown-lost` paths are counted per
    member and listed, with no bar (DR-14's Gate 0 premises classify the prototype's): whether they
    leave a consumer worse off is TYPE-25-06's parity gate's question (DR-11). `gained` paths are listed, with no
    bar. The diff covers exports and globals; `linkedClass` and `declaration` read-outs are checked by the
    `type.link` tests alone;
  - `run "test -PwithCorpus --rerun --no-build-cache"` with every baseline unchanged, or each change explained.

  **Fail:** the story stops. Report each failing test with its old and new rendering, the sweep's per-member
  engine-equal counts against TYPE-25-03's `sweep.jsonl` with up to 20 lost paths per member and both renderings,
  every `known-lost` row, and any baseline diff. DR-14's Gate 0 premises trace the `known-lost` paths before the
  bare-class emission to zero-argument calls to a function returning a generic class; one remaining after it
  stops the story with those paths reported.

  **Gate 0 result: passed** on `cce9b174`. `type.link` green with only the table's expectations changed; each new
  test turned red under its listed mutation, with the predicted rendering. Full suite (`test --rerun
  --no-build-cache`): 4086 passed, 0 failed. Link sweep (`-PwithLinkSweep -PlinkSemanticsDiff`): 35 members, 0
  differ, 0 capped, 0 off-edge, max passes 9; engine-equal coverage, read out, 21147 / 23040 (0.9178). Export
  diff: 49970 same, 0 gained, 4 generic-lost (telescope 3, prism 1), 2345 unknown-lost, 0 known-lost. The
  legacy side is not read out, so `unknown-lost` counts the read-out itself: on every such path the new
  value still holds a known atom. A path whose lost identities are all `Unknown` but not all
  `Unknown("generic")` is `unknown-lost`. Corpus (`-PwithCorpus --rerun --no-build-cache`): green, and its findings
  match those of `main`'s nearest code-identical record (`45cabada`). With the findings and the baselines
  both unchanged, its five `IMPROVED` lines predate this change; nothing outside the linker reads it.

**Phase 1: the settled link and recorded reads.**
- **Commit A**, after Gate 0, changes only `LuaLinkExportSweepTest`: a new `sessionQueries(files)` that, for each
  kind in order `export`, `global`, `class`, `declaration`, makes a new `LuaLinkSession(project)` and times each
  of that kind's queries (`System.nanoTime()` around it), appending
  `{"side":"session","kind","member","path","ms","largestScc"}` to `build/link-sweep/queries.jsonl`,
  `largestScc` being the size of the largest SCC `linkedSccs` gained during that query (0 if none). The queries:
  `export` of every file in URL order; `global(n)` for every name in the member files' `summary.globals`, sorted
  (`path` is `g:<n>`); `linkedClass(n)` for every `classParts` key, sorted (`c:<n>`); and `declaration(f, p)` for
  the first 20 `summary.declarations` paths of each file in URL order (`<file>#<p>`). It is the baseline side of
  Gate 1 (Phase 2).
- `LuaLinkKeys.kt`: `internal enum class LuaLinkEntryKind { STRUCT_VAR, STRUCT_TABLE, STRUCT_FUNCTION, CLASS,
  ALIAS, GLOBAL_DECL, PATCH_KEY, OWNERS, MODULE, DECL, SUMMARY }` (kind code `5 + ordinal`); `internal object LuaLinkKeys` with
  `cell(kind: LuaLinkCellKind, fileId: Int, index: Int): Long` = `kind.ordinal.toLong() shl 59 or
  (fileId.toLong() shl 28) or index.toLong()`, `entry(kind: LuaLinkEntryKind, fileId: Int, index: Int): Long`
  the same with `5 + kind.ordinal`, `kindOf`, `fileOf`, `indexOf` and `isCell` (kind below 5); both builders
  `require` an index below `1 shl 28`; in Phase 1 the `IllegalArgumentException` propagates, and from Phase 2 the
  link or relink that raised it catches it and drops (INDEX_OVERFLOW). `internal class LuaLinkNames` over a `ConcurrentHashMap<String,
  Int>`, a `ConcurrentHashMap<Int, String>` and an `AtomicInteger`, with `fun id(name: String): Int` by
  `computeIfAbsent` and `fun name(id: Int): String`. `internal class LuaLinkKeyOrder(names: LuaLinkNames,
  fileOf: (Int) -> LuaLinkFile?) : Comparator<Long>`, design §3.5 Key order (an unknown file id sorts after every
  URL), and `@TestOnly val BY_KEY: Comparator<Long>` (plain `Long` order).
- `LuaLinkTermText.kt`: `internal object LuaLinkTermText` with `fun of(term: LuaSymType, holeIds: IntArray,
  entryOf: (LuaSymType) -> Int?): String` and `fun holeIds(summary: LuaFileSummary, names: LuaLinkNames):
  IntArray` (per entry, `-1` unless `LuaLinkCells.isHole(term)`, else `names.id("#" + of(term, …))`). Grammar,
  with `$x` for a raw text written `<length>:<x>` (length in UTF-16 units) and `[...]` for a list written
  `<count>` then its elements: `P$kind`, `S$value`, `U$reason`, `T<id>`, `F<id>`, `V<id>`, `C$name[args]`,
  `G$name$scope`, `K$name$scope`, `|[members]`, and a hole inside another term `h<id>`; a hole's own text is
  `R$module`, `g$name`, `f(<base>)$name`, `i(<base>)`, `c(<callee>;[args];<slot>)` or
  `m(<recv>;$name;[args];<slot>)`. `LuaLinkFile` gains `fun holeIds(names: LuaLinkNames): IntArray` (memoised)
  and `fun entryOfHole(id: Int, names: LuaLinkNames): Int?`. `LuaLinkCells.keyOf(cell: LuaLinkCell, names:
  LuaLinkNames): Long`: a GLOBAL cell's index is `names.id(globalNames[index])`, a HOLE cell's
  `file.holeIds(names)[index]`.
- `LuaLinkReadRecorder.kt`: `internal class LuaLinkReadRecorder(val names: LuaLinkNames)` with `fun begin()`
  (`check` that none is open), `fun end(): LongArray` (sorted, then closed), `fun cell(kind: LuaLinkCellKind,
  fileId: Int, index: Int)`, `fun global(fileId: Int, name: String)`, `fun entry(kind: LuaLinkEntryKind, fileId:
  Int, index: Int)`, `fun named(kind: LuaLinkEntryKind, fileId: Int, name: String)`, and the answers `val owners:
  MutableMap<String, IntArray>` and `val modules: MutableMap<String, Int>`. Keys append to a growable `LongArray`
  (doubled when full) with its size; `end()` sorts and de-duplicates a copy. `fun mark(): Int` is the current
  size, `fun since(mark: Int): LongArray` a sorted, de-duplicated copy of the keys appended after it, and `fun
  replay(keys: LongArray)` appends each. With none open every call is a no-op and `since` returns an empty
  array. One level only: a query links its missing closure before its own `begin()`.
- Hooks, one line each at `probe.diff`'s site, through `LuaLinkFiles(project, val recorder:
  LuaLinkReadRecorder?)` (design §3.5 Recorded reads): `LuaLinkCellStore.readCell` (a HOLE by its hole id) and
  `global`; `LuaLinkEval.variable` (STRUCT_VAR), `fileOf` (STRUCT_TABLE or STRUCT_FUNCTION of the ref),
  `global` (GLOBAL_DECL per owner), `classRef` (ALIAS per owner of `c:<name>`); `LuaLinkMembers.classParts`
  (CLASS per owner, STRUCT_TABLE per part); `LuaLinkPatches`' chain resolution (STRUCT_VAR per variable read) and
  `matching` (PATCH_KEY of the owner and `<chain key>|<path>`); `LuaGenericBinder.mentioned` and
  `mentionedByValue`, whose caches become `IdentityHashMap<LuaSymType, Pair<Set<String>, LongArray>>` holding the
  STRUCT items the mention walk visited, replayed into the recorder on every call, hit or miss;
  `LuaGenericBinder.matchTable` (`LuaGenericBinder.kt:116-118`, STRUCT_TABLE of `bindings.callee.file.fileId` and
  `term.local`) and `matchFunction` (`:132-134`, STRUCT_FUNCTION, likewise), first line of each as in
  `probe.diff:17-31`; `LuaLinkFiles.owners` (OWNERS, answer the owners' file ids), on every call, hit or miss;
  `module` (MODULE, the file id or -1, plus SUMMARY of each candidate `orderedCandidates` yields that `module`
  examines), whose memo `modules` becomes `HashMap<String, LuaModuleMemo>` with `internal class
  LuaModuleMemo(val file: VirtualFile?, val reads: LongArray)`: a miss builds `reads` directly from those keys
  (not through `mark`/`since`, because `LuaLinkGraph.kt:69` fills the memo with no recorder level open) and
  every call, hit or miss, replays `reads` and records the answer (`LuaLinkFiles.kt:58-62`; a `null` answer is
  memoized too, which `getOrPut` does not do); and
  `LuaLinkSession.export` and `declaration`: SUMMARY of the file before `files.summary(file) ?: return null`
  (`LuaLinkSession.kt:36`, `:60`), and in `declaration` DECL of the file id and `names.id(path)` before
  `declarations[path]` is read (`:61`).
- Re-evaluation records: `LuaLinkEval.holeMemo` becomes `HashMap<LuaHoleKey, LuaHoleMemo>`, with `internal class
  LuaHoleMemo(val value: LuaLinkValue, val reads: LongArray)`. `reEvaluated` takes `recorder.mark()` before
  `evaluate()` and stores `LuaHoleMemo(value, recorder.since(mark))`; a hit calls `recorder.replay(memo.reads)`
  and returns `memo.value`. The in-progress entry of design §3.3 Cells step 4 is `LuaHoleMemo(EMPTY, empty
  array)`. `LuaLinkEval` reaches the recorder through `inputs.files.recorder`; with none, every entry's `reads` is empty.
- `LuaSccLinker.kt`: `internal class LuaLinkPass(val changed: List<LuaLinkCell>, val exact: Boolean)`, what
  `pass()` returns, `exact` meaning `compute(cell) == old` for every cell; `internal class LuaSettle(val rounds:
  Int, val settled: Boolean)`, what `private fun settle(order: List<LuaLinkCell>, eval: LuaLinkEval): LuaSettle`
  returns. Each compute is wrapped in `begin()`/`end()` and its reads kept by key. After an uncapped fixpoint
  whose last pass is not exact, `settle` runs design §3.3's rounds; unsettled restores the values and recorded reads saved before it
  and logs `LOG.warn("TYPE-25 link: SCC of <first member URL> did not settle")`. `LuaLinkedScc` gains `settled`,
  `settleRounds`, `settleNs` and `reads: Map<Long, LongArray>`. `LuaLinkSession(project, names: LuaLinkNames =
  LuaLinkNames())` passes a recorder.
- Tests (`LuaLinkerTest`, `LuaLinkGenericsTest`):

  | Test | Given | Then | Mutation that turns it red |
  |---|---|---|---|
  | `testSettleSkippedWhenExact` | case 3's files, which form one SCC | its link reports `settleRounds` 0 ‡ | settling without the exactness check reports 1 |
  | `testPendingArgumentNeverFilled` | `Q03`'s `wrap.lua`; `h.lua` = `local t = {}` / `return { w = wrap(t.nope) }` | `w` is `{}` ‡ | deleting the pending check in `LuaLinkCalls`: `{T0{}B[]I{?generic}}` ‡ |
  | `testHoleTextsSurviveInsert` | `holeIds` of `local x = g2.h` / `return { x = x }` and of `local x = g2.h` / `return { a = w, x = x }` under one `LuaLinkNames` (field `a` is walked first, so `g:w` takes an earlier entry) | the ids at the entries of `g:g2` and `f(h<n>).h` are equal across the two ‡ | ids from entry numbers in `LuaLinkCells.keyOf` and `holeIds`: both differ |
  | `testHoleTextsInjective` | `x.lua` = `local a = f("a,S:b")` / `local b = f("a", "b")` / `return { a = a, b = b }` | the two call holes get different ids ‡ | the unprefixed grammar (`S:<value>`, elements joined by `,`): equal ids |
  | `testFineEntriesRecorded` | `x.lua` = `local t = { a = 1 }` / `vim.api.k = 1` / `return { t = t }`; `y.lua` = `local x = require("x")` / `local p = vim.api.k` / `return { a = x.t.a, p = p }`, `export(y.lua)` in a session | `t`'s table's canonical id and `id("pg:vim\|api.k")` are each not 0 (asserted first); the reads hold `entry(STRUCT_TABLE, x, <that id>)`, `entry(PATCH_KEY, x, id("pg:vim\|api.k"))` and `entry(MODULE, 0, id("x"))` ‡ | a per-file STRUCT or PATCHES entry (index 0) in place of either; no hook in `module` drops the last |

  Every other `type.link` test must pass unchanged; if one does not, stop and report it, without editing its
  expectation.

  **Phase 1 result: passed.** Commit A is `cd9c9c46`. `type.link` green (97 tests), no existing expectation
  changed; each new test turned red under its listed mutation, `testSettleSkippedWhenExact` reporting 1 round and
  `testPendingArgumentNeverFilled` rendering `{T0{}B[]I{?generic}}`. `LuaSettle` also carries the settle's
  nanoseconds, which `LuaLinkedScc.settleNs` reads. Phase 1 has no drop, so a `LuaLinkKeys` index past 28 bits
  still raises `IllegalArgumentException` out of the link; catching it as INDEX_OVERFLOW lands in Phase 2.

**Phase 2: the state, the cold path, watches and Gate 1.**
- `LuaSourceChangeTracker`: `private val total = AtomicLong()`, incremented by `fileChanged`; new `fun
  totalCount(): Long` and `fun counts(): Map<String, Long>` (a copy of `fileCounters`' values).
- `LuaLinkCells`: `fun copy(): LuaLinkCells`; `fun cellOf(key: Long, names: LuaLinkNames): LuaLinkCell?`, null for
  a key the summary no longer has; `fun carry(from: LuaLinkCells, kept: Set<Long>, names: LuaLinkNames)` copies
  the value of each key in `kept`. `LuaLinkCellStore.adopt(cells: Collection<LuaLinkCells>)` makes them readable
  as linked. `LuaLinkSession(project, base: LuaLinkState)` becomes the primary constructor (names from
  `base.names`, base cells adopted); the Phase 1 form builds an empty state around its names.
- The from-scratch link (the cold path) catches the `LuaLinkKeys` builders' `IllegalArgumentException` and drops
  with INDEX_OVERFLOW.
- `LuaLinkShows.kt`: `internal class LuaLinkShows(fileId: Int, summary: LuaFileSummary, names: LuaLinkNames)` with
  `structs: Map<Long, String>` (per STRUCT entry key), `patchKeys: Map<Long, String>` (per PATCH_KEY entry key),
  `declarations: Map<Long, String>` (per DECL entry key, the path's term by `LuaLinkTermText`), `classes: Map<String, String>`, `aliases: Map<String, String>`, `globals: Set<String>` and `definitions:
  Map<Long, String>`. Terms render by `LuaLinkTermText`, memoised per term by identity. A table is
  `<className>|<[!]field=term sorted by name ,>|<bases ,>|<indexValue>|<nameFromBase>|<methodPart>`, `!` before a
  declared field; a function `<generics>|<name[?]:type ,>|<declaredReturns ,>|<inferredReturns ,>|
  <declaredSignature>|<implicitSelf>|<paramTagged>`, `?` after an optional parameter (BUG-147); a
  variable its term list; a patch key the file's `<root>|<path>|<value>` lines with that key and path, in order;
  a class `<classParts[n]>|<classGenerics[n]>`. Definitions are design §3.5's, keyed by `LuaLinkKeys.cell`.
- `LuaLinkState.kt`: `LuaLinkFileState(file: LuaLinkFile, digest: ByteArray, count: Long, owned: Set<String>,
  wants: LuaLinkWants, shows: LuaLinkShows, cells: LuaLinkCells, content: Boolean, exact: Boolean)`, `content`
  being `ProjectFileIndex.isInContent` at the file's last link or structure move; `LuaLinkReadGraph` (reads and
  readers as `Map<Int, Map<Long, LongArray>>` by `fileOf(key)`), `LuaLinkRanks(rank: Map<Long, Int>)`,
  `LuaLinkSeen(total: Long, structure: Long, counts: Map<String, Long>, inputs: List<Any>)` (the source-path
  patterns' strings, the root count, the target count), `LuaLinkWatch(digest: ByteArray, reads: LongArray?,
  bumpedAt: Long)`, `LuaLinkWatches` (64 `Map<LuaExportKey, LuaLinkWatch>` by `key.hashCode() and 63`, `wanted:
  Map<String, Int>` and `named: Map<String, Set<LuaExportKey>>`), and `LuaLinkState(generation, names, files,
  graph, answers, ranks, watches, seen)` with `fun empty(): LuaLinkState` (a new `LuaLinkNames`).
  `LuaLinkStateBuilder(base: LuaLinkState)` copies a file's cells, a read-graph shard or a watch shard on first
  write, adjusts `wanted` on every file added, replaced or removed and `named` on every watch recorded, cleared or
  bumped, and `fun build(generation: Long): LuaLinkState`.
- `LuaLinkRanking.kt`: `internal object LuaLinkRanking { fun of(graph: LuaLinkReadGraph, order:
  Comparator<Long>): LuaLinkRanks }`, a new iterative Tarjan over `Long` keys, cell reads only.
- `LuaExportKey.kt`: the sealed class of design §2. `LuaLinkWatching.kt`: `internal class
  LuaLinkWatching(session: LuaLinkSession, recorder: LuaLinkReadRecorder)` with `fun watch(key: LuaExportKey):
  LuaLinkWatch` (the key's closure already linked; `begin`, answer, render per design §3.5 Watches, `end`;
  SHA-256 with `sha256`).
- `LuaLinkReadTracker.kt`: `internal class LuaLinkReadTracker(service: WeakReference<LuaLinkService>, keys:
  Set<LuaExportKey>, generation: Long) : ModificationTracker`, design §3.5 (-1 when stale or cleared).
- `LuaLinkService(project: Project)`, plus `@TestOnly internal constructor(project: Project, byKey: Boolean)`,
  which orders by `LuaLinkKeyOrder.BY_KEY`; `private val published = AtomicReference(LuaLinkState.empty())`. Each
  query is one attempt: read `published`; if the link inputs moved, drop; link the key's missing closure in a
  `LuaLinkSession(project, state)` and add its SCCs' files, cells, reads and `exact` flags to a builder (ranks
  recomputed); record the key's watch when design §3.5 Watches says; answer; publish by `compareAndSet`, the
  loser retrying after `checkCanceled()`. The generation moves only on a drop or a bump. `fun refresh(): Long`
  returns the published generation (Phase 3 adds the change steps). `fun readTracker(keys: Set<LuaExportKey>,
  generation: Long): ModificationTracker`; `internal fun watchOf(key: LuaExportKey): LuaLinkWatch?`.
  `ThreadingAssertions.assertReadAccess()` and the dumb check stay first; `IndexNotReadyException` publishes
  nothing. `@TestOnly`: `linkedFileIds(): IntArray` (sorted), `cellValues(): Map<Long, LuaLinkValue>`,
  `inexactFiles(): Int`, `freshSession(): LuaLinkSession`, a from-scratch session over an empty state sharing
  the published state's `LuaLinkNames`, so the two cell maps key alike, `watches(): Map<LuaExportKey,
  LuaLinkWatch>`, and `freshDigest(key: LuaExportKey): ByteArray`, the digest `LuaLinkWatching.watch(key)` gives
  in a new `freshSession()` per call after `ensureLinked` of every state file. `LuaLinkSession` gains `cellValues()`.
- Tests (`LuaLinkServiceTest`):

  | Test | Given | Then | Mutation that turns it red |
  |---|---|---|---|
  | `testMeterAndCancellation` (case 5) | its first half unchanged; the cancellation half on a new `LuaLinkService(project)` | `ProcessCanceledException`; `linkedFileIds()` empty; then `declaration(c.lua, "local:n#0")` uncancelled is `{string}` and `linkedFileIds()` holds `c.lua` and `d.lua` | publishing each SCC as it finishes leaves `d.lua` in `linkedFileIds()` after the cancellation |
  | `testFirstBuildStaysValid` | case 5's files; `g = refresh()`; `export(d.lua)` (its first query); `t = readTracker({Module(d.lua)}, g)` | two reads of `t` are equal and not negative | raising the generation on every publish: `t` reads -1 |
  | `testUnwatchedKeyIsChanged` | `readTracker({Global("never")}, refresh())` | reads -1 | treating a missing watch as unchanged reads a non-negative count |

- **Gate 1, before any relink work (Phase 3).** `LuaLinkExportSweepTest` gains `serviceQueries(files)`: commit A's
  queries, with a new `LuaLinkService(project)` per kind and each query timed as `runReadAction {
  service.refresh(); service.<kind>(…) }`, appended with `"side":"service"`; its row adds `inexactFiles`. One
  `builder-run libvirt "test -PwithLinkSweep --rerun --no-build-cache --tests *LinkExportSweep*"` at Phase 2's head
  writes both sides; copy each side's lines of `queries.jsonl` to `<evidence>/session/run<n>.jsonl` and
  `<evidence>/service/run<n>.jsonl`, and record the builder's `/proc/loadavg` and compute5's `uptime` before and
  after. `LuaColdGateTest` (corpus package; `build.gradle.kts` excludes `*ColdGate*` unless `-PcoldGateDir=<dir>`,
  passed as system property `lunar.coldGate.dir`) judges each run on its own, never a median, pairing rows by
  `(kind, member, path)`. With `b` the session's `ms`, `s` the service's, and `P99` the nearest-rank p99 over one
  kind's queries, a run **passes** when no query has `b` ≤ 250 ms and `s` > 250 ms; for each kind, `P99(s)` ≤ 250
  ms; and every service row's `inexactFiles` is 0. The gate guards the patch goal's absolute bound, a wait under
  250 ms per snapshot, and relink speed after an edit is judged by Phase 5's sweep and MAINT-60. It also reports,
  ungated, both sides' per-kind P99, every query over 250 ms on either side with `s − b` and its `largestScc`
  (Risk 1.6 owns that cost), and both sides' `ms` and `settleNs` totals. **Fail:** a failing run gets one rerun
  with its loads recorded; if that fails too, stop before Phase 3 and report, with each side's `settleNs` total
  so the added cost is attributed. If the settle carries it, design §3.3's settle is revised to a read-driven
  settle (recompute only cells with a read whose value changed since the cell's last evaluation), prototyped in
  DR-12's harness with its control rerun; otherwise design §3.5's state is revised. Gate 1 then reruns.

  **Phase 2 result: Gate 1 failed on both runs; stopped before Phase 3.** The type.link package passes
  (103 tests), and each new test turned red under its listed mutation. Each run is one `-PwithLinkSweep` run at
  Phase 2's head. A run writes both sides, 26,235 queries per side, and is judged on its own. No service row had
  an inexact file, and every kind's service P99 is under 250 ms. What fails is the crossing bar, on different
  queries each time:

  | Kind | Queries | Run 1 P99 b / s (ms) | Run 2 (rerun) P99 b / s (ms) |
  |---|---|---|---|
  | export | 2026 | 32.1 / 82.0 | 44.4 / 105.5 |
  | class | 935 | 63.7 / 90.1 | 109.2 / 117.1 |
  | declaration | 22713 | 1.59 / 16.1 | 1.43 / 18.6 |
  | global | 561 | 57.2 / 79.4 | 71.7 / 73.4 |

  - **Run 1 crossings:** opensmce `src/BootScreen/BootScreen.lua` export went from 232 to 301 ms, and
    opensmce `c:BootMain` from 146 to 253 ms. The builder's 1-minute loadavg went 1.68 → 2.93 and compute5's
    3.36 → 3.59.
  - **Run 2 crossing:** kong `kong/clustering/compat/checkers.lua` export went from 117 to 265 ms. The builder's
    loadavg went 2.31 → 3.43 and compute5's 3.77 → 3.99.
  - **Queries over 250 ms on both sides, ungated:** 13 queries, in telescope, gitsigns, blinkcmp and differ, with
    `largestScc` from 190 to 233. Each side takes 2.0 to 3.4 s on them. The service's delta is between −591 and
    +490 ms, and its sign varies between runs.
  - **Totals, run 1 / run 2:**
    - session: 36.7 / 43.5 s of queries, with 6.5 / 8.1 s of settle;
    - service: 68.3 / 70.8 s of queries, with 6.7 / 7.2 s of settle.

  So the settle does not carry the added cost. A temporary attribution probe on an earlier run, since reverted,
  put about 10.5 s in the state's bookkeeping:

  - recording the watch, 5.9 s;
  - building the file states, 3.8 s (shows 1.5, digest 0.7, owned keys 0.5);
  - stamping, adopting cells and the final build, under 0.7 s together.

  It put about 20 s more in session A's link than the session baseline spends on the same queries. The likely
  cause is the per-query session: a session caches more than its cells, and only the cells survive into the next
  query's session. That is unproven. Per this paragraph, design §3.5's state is revised and Gate 1 reruns.

**Phase 2b: answer once, and lookups in the state.** On top of Phase 2's code, design §3.5 Lookups and Watches:
- `LuaLinkState.kt`: `LuaLinkAnswers` is replaced by `internal class LuaLinkLookups(val owners: List<Map<String,
  LuaOwnersMemo>>, val modules: List<Map<String, LuaModuleMemo>>, val noSummary: Set<Int>)`, 64 shards each by
  `key.hashCode() and 63`, with `fun owners(key: String): LuaOwnersMemo?`, `fun module(name: String):
  LuaModuleMemo?` and `EMPTY`; `internal class LuaOwnersMemo(val ids: IntArray, val reads: LongArray)`, ids in URL
  order; `LuaModuleMemo` moves here as `internal class LuaModuleMemo(val fileId: Int, val reads: LongArray)` (-1 for
  none). `LuaLinkState.answers` becomes `lookups`; `dropped()` and `empty()` use `LuaLinkLookups.EMPTY`.
- `LuaLinkStateBuilder`: `putAnswers` is replaced by `fun putLookups(found: LuaLinkFound)`, which copies a shard
  on first write (`LuaCopyOnWrite` per shard, as `watchShard`) and adds `found.noSummary`; Phase 3 adds `fun
  suspectLookups(suspectReads: Set<Long>, structureMoved: Boolean): List<LuaLookupKey>` (every owners and
  modules entry with a read in `suspectReads`, or every entry when `structureMoved`; one pass over the shards),
  `fun replaceOwners(key: String, memo: LuaOwnersMemo?)` and `fun replaceModule(name: String, memo:
  LuaModuleMemo?)` (null removes the entry), and `fun clearNoSummary(changedIds: Set<Int>, structureMoved:
  Boolean)`, with `internal sealed class LuaLookupKey { data class Owners(val key: String); data class
  Module(val name: String) }`: design §3.5 Lookups. `build` publishes `LuaLinkLookups` beside the watches.
- `LuaLinkFiles.kt`: `LuaLinkFiles(project: Project, recorder: LuaLinkReadRecorder?, base: LuaLinkState)`, and
  `internal class LuaLinkFound(val owners: Map<String, LuaOwnersMemo>, val modules: Map<String, LuaModuleMemo>, val
  noSummary: Set<Int>)`, the session's new entries, exposed as `val found: LuaLinkFound`.
  - `summary(file)`: `base.files[id]?.file`, else the session's `byFile`, else null when `id in
    base.lookups.noSummary`, else `LuaSummaries.of`; a null from the index adds `id` to the session's `noSummary`.
    `byId` tries `base.files[fileId]?.file` first.
  - `owners(key)`: `recorder.named(OWNERS, 0, key)` on every call, as now; the entry is the base's, else the
    session's, else `LuaOwnersMemo(ids of LuaSummaries.owners(key, project) in its URL order, [OWNERS key])`, added
    to the session's; returns `ids.map { findFileById(it) }`, and an id with no file makes the entry a miss.
  - `module(name)`: the entry is the base's, else the session's, else `moduleMemo(name)`, whose `reads` are built as
    now; every call replays `reads`; the answer is `findFileById(fileId)` (-1 is null; an id with no file is a miss).
  - `LuaLinkReadRecorder` loses `owners` and `modules`: the lookups are the recorded answers.
- `LuaLinkSession(project, base)` passes `base` to `LuaLinkFiles` and gains `val found: LuaLinkFound get() =
  files.found`.
- `LuaLinkWatching.kt`: `internal class LuaAnswered<T>(val value: T?, val watch: LuaLinkWatch)`; `fun <T>
  answer(key: LuaExportKey, answer: (LuaLinkSession) -> T?): LuaAnswered<T>` calls `session.linkFor(key)`, then
  inside one `recorded { }` level computes `answer(session)` and renders that value (a `LuaLinkValue` by
  `rendering`, a `LuaLinkedClass` by `classRendering`, null as the empty string). `watch(key)` becomes
  `answer(key, answerOf(key)).watch`, `answerOf` being today's `render` dispatch without the rendering; rewatch
  and `freshDigest` keep calling it.
- `LuaLinkService.kt`: `LuaWatchRecord` is deleted. `LuaLinkAttempts.linkAndAnswer` makes one
  `LuaLinkSession(project, start)`; when `query.key` is non-null and `start.watches[key]?.reads` is null it calls
  `LuaLinkWatching(session, session.recorder, start.generation).answer(key, query.answer)`, taking the value and
  the `LuaWatched(key, answered.watch, old)`, else `query.answer(session)`; then `fileStates.addLinked(builder,
  session)` and `builder.putLookups(session.found)`. `changed` also holds when `session.found` is non-empty, so
  a query that only resolved lookups publishes them. `@TestOnly` additions: `cellReads(fileId: Int): Map<Long,
  LongArray>` (the read graph's reads of that file's cells) and `lookups(): LuaLinkLookups`.
- Tests (`LuaLinkServiceTest`):

  | Test | Given | Then | Mutation that turns it red |
  |---|---|---|---|
  | `testAnswerRecordedOnce` | case 5's files; a new `LuaLinkService(project)`; `declaration(c.lua, "local:n#0")` | it is `{string}`; the watch's reads equal the reads of `LuaLinkWatching(f, f.recorder, 0).watch(key)` in a new `freshSession()` `f`, and hold `entry(DECL, c, id("local:n#0"))` and `entry(SUMMARY, c, 0)` | answering outside the level and rendering inside it: the reads lack DECL and SUMMARY |
  | `testLookupHitReplays` | `src/d.lua` = `return 1`; `src/x.lua` = `return require("d")`; `src/y.lua` = `return require("d")`; `export(x.lua)`, then `export(y.lua)` (its session finds `"d"` in the published lookups) | some cell of `y.lua` in `cellReads(y)` holds `entry(MODULE, 0, id("d"))` and `entry(SUMMARY, d, 0)`; `lookups().module("d")` is the instance the first query published | a lookup hit that replays nothing: no cell of `y.lua` reads MODULE; a session that ignores the base's lookups: a new instance |

- **Gate 1 reruns** at Phase 2b's head, as written above, and Phase 3 starts only when it passes.

  **Phase 2b result: Gate 1 passed on the rerun.** The type.link package passes (105 tests). Each new test turned
  red under each of its listed mutations.

  | Kind | Queries | Run 1 P99 b / s (ms) | Run 2 (rerun) P99 b / s (ms) |
  |---|---|---|---|
  | export | 2026 | 42.1 / 51.0 | 52.9 / 55.0 |
  | class | 935 | 112.4 / 111.9 | 97.7 / 135.6 |
  | declaration | 22713 | 2.29 / 3.22 | 2.32 / 3.29 |
  | global | 561 | 63.8 / 82.2 | 62.3 / 83.9 |

  - **Run 1 failed.** Three queries crossed 250 ms: opensmce `src/BootScreen/BootScreen.lua` export
    (219 → 253 ms), opensmce `BootScreen.lua#field:self.games#0` (208 → 286 ms), and kong
    `c:kong.clustering.certinfo` (176 → 265 ms). The builder's 1-minute loadavg went 3.85 → 2.81 and compute5's
    5.06 → 3.66.
  - **Run 2 passed.** No query crossed 250 ms, and no service row had an inexact file. The builder's loadavg
    went 2.48 → 3.59 and compute5's 3.12 → 5.64.
  - **Totals.** Answering once and sharing lookups cut the service's added query time from about 27 s to 5.8 s
    (run 1) and 1.4 s (run 2) over 26,235 queries:
    - session 45.1 / 46.7 s, service 50.9 / 48.1 s;
    - settle 8.5 / 8.6 s on the session side, 8.4 / 7.4 s on the service side.
  - **Slow queries, ungated:** the same 13 queries as before (telescope, gitsigns, blinkcmp and differ) take 2.2
    to 3.7 s on both sides. The service's delta on them is between −988 and +763 ms.

  Phase 3 may start.

**Phase 3: change detection, the relink and the requirements cases.**
- `LuaLinkChanges.kt`: `internal class LuaLinkChanges(project: Project, builder: LuaLinkStateBuilder)` with
  `fun seeds(): LuaRelinkSeeds?`, design §3.5 steps 2 and 3 (null is drop), `wanted` and `named` included, and
  the URL-order check of a structure move (the state files' URLs sorted before and after; any change drops as
  URL_ORDER), the content check of a structure move (any state file whose `isInContent` differs from its
  `content` drops as CONTENT_ROOTS), and the SUMMARY rules of design §3.5 steps 2 and 3 (a state file whose
  `LuaSummaries.of` is now null is deleted); `internal class LuaRelinkSeeds(val seeds: LongArray, val removed: LongArray, val dirtyEntries:
  LongArray, val changedFiles: Int)`. Step 2 collects `suspectReads`: the dirty entries, and for each changed
  file its SUMMARY entry and OWNERS of every key in its old `owned` (a state file) and its new `keysOf`; it calls
  `builder.clearNoSummary`. Step 3, before the relink, takes each of `builder.suspectLookups(...)` again from the
  index through one `LuaLinkFiles(project, LuaLinkReadRecorder(names), LuaLinkState.empty(names, byKey))` per step,
  whose empty base has no lookups and no `noSummary`, reading the memo from its `found`, and calls
  `replaceOwners` or `replaceModule` with it; a result that differs dirties the
  entry's OWNERS or MODULE key; one naming a file outside the state drops as OWNER_OUTSIDE when
  `graph.readersOf(key)` is non-empty or a watch's reads hold the key, else replaces it with null. This is
  no new seed path (design §3.5 Lookups).
- `LuaSummaries.kt` (`LuaSummaries.kt:12-15`, `of`): `@TestOnly @Volatile internal var hiddenForTest: ((String)
  -> Boolean)? = null`; `of` returns null, before reading the index, when `hiddenForTest?.invoke(file.url)` is
  true. Default null, so production reads are unchanged; `LuaRelinkTest.tearDown` resets it.
- `LuaRelinker.kt`: `internal class LuaRelinker(builder: LuaLinkStateBuilder, inputs: LuaLinkInputs, policy:
  LuaRelinkPolicy)`, with `internal class LuaRelinkPolicy(val order: Comparator<Long>, val settle: Boolean)`; it has `fun relink(seeds: LuaRelinkSeeds): LuaRelinkOutcome`: design §3.5's
  closure, re-derivation and settle (`MAX_EVALS = 64`, `SETTLE_OUTER = 4`, `SETTLE_ROUNDS = 8`),
  `ProgressManager.checkCanceled()` per evaluation. `settle` is false only through the service's test
  constructor, `@TestOnly internal constructor(project: Project, byKey: Boolean, settle: Boolean = true)`, which
  also passes it, through `LuaLinkSession(project, base, settle: Boolean = true)` and `LuaSccLinker(settle:
  Boolean = true)`, to every link it and its `freshSession()` make. Prototype site: `Dr08B`'s DRed branch in `fine2/src/Dr08Engine.kt` (`bfs`, `wipeAll`, then
  `drain` and `settle`), with `cutoff` false. `internal class LuaRelinkOutcome(val evaluated: Int, val closure:
  LongArray, val changed: LongArray, val drop: LuaDropCause?)`; `internal enum class LuaDropCause { INPUTS,
  OWNER_OUTSIDE, URL_ORDER, CONTENT_ROOTS, INDEX_OVERFLOW, EVAL_CAP, COMBINATION_CAP, SETTLE, OFF_EDGE, INEXACT }`.
  `LuaLinkEval` gains `var combinationCapHits: Int`, incremented wherever a combination count passes the cap
  (`classRef` and R5's call evaluation); `LuaRelinker` evaluates with an evaluator of its own, starting at 0, and
  any hit after re-derivation and settle drops with COMBINATION_CAP (design §3.5 step 4). The cap is read from
  `LuaLinkCalls.combinationCap`, declared in a new `companion object` of `LuaLinkCalls` (`LuaLinkCalls.kt`) as
  `@TestOnly @Volatile internal var combinationCap: Int = MAX_COMBINATIONS`,
  reset in `LuaRelinkTest.tearDown`.
- `LuaLinkWatching.rewatch(outcome: LuaRelinkOutcome, seeds: LuaRelinkSeeds)`: answers again every watch whose
  reads meet `outcome.changed`, `seeds.removed` or `seeds.dirtyEntries`, each in a new `LuaLinkSession(project,
  state)` of its own, in design §3.5's watch order, bumping where the digest moved.
- `LuaLinkService.refresh()` and every query now run design §3.5 steps 1 to 6.
- `LuaLinkMeter.kt`: `@Volatile var relinkSink: ((LuaRelinkReport) -> Unit)?`; `internal class
  LuaRelinkReport(val outcome: LuaRelinkKind, val evaluated: Int, val closure: LongArray, val drop:
  LuaDropCause?)`; `internal enum class LuaRelinkKind { NONE, RELINKED, REBUILT }`: NONE when no changed file
  passed cutoff 1 and nothing was seeded, REBUILT on a drop, else RELINKED. Called after a publish that went
  past step 1 only.
- Tests, `LuaRelinkTest`. Each edit goes through `refreshMany(edits: Map<VirtualFile, String>)`, a test helper
  shared with Phase 4: every file's new text in one `WriteCommandAction`, `commitAllDocuments()`,
  `ensureUpToDate` of `LuaSummaryIndex.NAME`, then one `runReadAction { service.refresh() }` on a
  `LuaLinkService(project)` built by the test. Every test also asserts that `cellValues()` and the live answer's
  rendering equal `freshSession()`'s. `@DIR@` in a fixture is the test's directory.

  | Test | Given → edit | Then | Mutation that turns it red |
  |---|---|---|---|
  | `testCycleClosingRead` | `x.lua` = `local p = 1` / `local q = p` / `return { p = p, q = q }` → `local p = "s"` / `local q = p` / `p = q` | `p` and `q` are `{string}` ‡ | closure cells keep their old values instead of starting empty: `{number\|string}` ‡ |
  | `testSeed123` | DR-14's seed 123 (`fine2/src/dred-cases.txt`, case `S123`: `m1`, `m2`, `m3`; `m2` and `m3` edited in one step) | equality with `freshSession()` † DR-14 | closure cells keep their old values: a value leaks into the new cycle and supports itself ‡ |
  | `testSeed282` | DR-14's seed 282: `m1` = `local m2 = require('@DIR@.m2')` / `c, a = e, m2.k()` / `return { k = 1 }`; `m2` = `return { k = e }` → `return { k = a.f }` | equality with `freshSession()` † DR-14 | the closure stopped past a baseline SCC whose value is unchanged (DR-14's cutoff) † DR-14 |
  | `testCrossFileCycleClosed` | `a.lua` = `A = B` / `C = 1`; `b.lua` = `B = C` → `a.lua`'s `C = 1` becomes `C = B` | `global("C")`, `global("B")`, `global("A")` are each `{}` ‡ | a closure over the seed's own file only: each `{number}` ‡ |
  | `testHoleKeySurvivesEdit` | `x.lua` = `local function q() return d end` / `a.f = q()` / `b = 1` / `g2.h = b` / `return { k = 1 }` → `q` returns `b` | `cellValues()`'s `LuaLinkKeys.cell(PATCH, <x.lua's file id>, 0)` is `{number}` ‡ | HOLE keyed by entry number in `LuaLinkCells.keyOf` only: `{?global-external}` † DR-13 seed 458 |
  | `testJoinCycleMatchesScratch` | DR-13's seed 1882: `m1.lua` = `c = 1` / `return { k = 1 }`; `m2.lua` = `g1 = d` / `g1 = 1` / `return { j = 1 }`; `m3.lua` = `g1 = b` / `return { k = 1 }` → `m1`'s `c = 1` becomes `c = g1` and `m2`'s `g1 = d` becomes `g1 = c`, in one step | `global("c")` is `{number}`; `m1.lua`'s GLOBAL cell `c` in `cellValues()` is `{number\|?global-external}`, as `freshSession()`'s ‡ | the linker absorbing in cells: the cell is `{number}` and differs from scratch † DR-13 |
  | `testGainedSummaryRemovesModulesEntry` | `d.lua` = `return 1`, hidden by `LuaSummaries.hiddenForTest`; `x.lua` = `return require("d")`; `y.lua` = `return require("d")`; `export(x.lua)` queried (`{?require-external}`; `lookups().module("d")` is -1, asserted) → `x.lua` becomes `return 1` → the seam reset and a space appended to `d.lua` | `export(y.lua)` is `{number}`, equal to `freshSession()`'s ‡ | taking again only the entries whose file is still in `noSummary`, or only through a SUMMARY entry with readers: the entry stays -1 and `export(y.lua)` is `{?require-external}` ‡ |
  | `testStructureMoveThenGain` | as `testGainedSummaryRemovesModulesEntry` up to `x.lua` becoming `return 1` → `z.lua` = `local _ = 0` created (a structure move: `noSummary` is emptied and `"d"` is taken again as -1; the test asserts `lookups().noSummary` lacks `d.lua`'s id here) → the seam reset and a space appended to `d.lua` | `export(y.lua)` is `{number}`, equal to `freshSession()`'s ‡ | taking again only the entries whose file is still in `noSummary`: `d.lua` left it at the move, so the entry stays -1 and `export(y.lua)` is `{?require-external}` ‡ |
  | `testNewWantMeetsGainedModule` | `x.lua` (in the state) = `return 1`, `d.lua` hidden by the seam, `export(x.lua)`, `module("d")` queried so `"d"` is -1 → in one refresh: `x.lua` becomes `return require("d")` and the seam is reset with a space appended to `d.lua` | the state drops with OWNER_OUTSIDE (not OFF_EDGE), no `LOG.error`, and `export(x.lua)` equals `freshSession()`'s ‡ | checking the new wants before the retake, through the lookups: the stale -1 passes, the entry is removed with no reader, and re-deriving `x.lua` reads `d.lua` off-edge ‡ |
  | `testChangedFileLeavesNoSummary` | `d.lua` = `return 1`, hidden by the seam; `export(d.lua)` queried (null; `d.lua`'s id in `lookups().noSummary`, asserted) → the seam reset and a space appended to `d.lua` | `export(d.lua)` is `{number}` ‡ | keeping a changed id in `noSummary`: null ‡ |
  | `testStructureMoveEmptiesNoSummary` | `d.txt` = `return 1`; `export(d.txt)` queried (null; its id in `noSummary`, asserted) → `d.txt` renamed `d.lua` (asserted: `LuaSourceChangeTracker.counts()` holds no count for `d.lua`'s URL, so only the structure-move rule can clear the id) | `export(<the renamed file>)` is `{number}` ‡ | not emptying `noSummary` on a structure move: null ‡ |
  | `testRenameGainsSummary` | `gains/d.txt` = `return 1`; `export(d.txt)` queried (null); `t0 = readTracker({Module(d)}, refresh())`, asserted not -1 → `d.txt` renamed `d.lua` (asserted: `counts()` holds no count for the new URL, so no count moves) | `t0` reads -1; `export(<the renamed file>)` is `{number}`, equal to `freshSession()`'s ‡ | no structure-move bump of outside SUMMARY readers: `t0` keeps its count ‡ |
  | `testLookupsCarryForward` | `a.lua` = `g = 1`; `b.lua` = `h = 1`; `u.lua` = `return { g = g, h = h }`; `export(u.lua)` queried; `o = lookups().owners("g:h")` → `a.lua` becomes `local _ = 1` | `lookups().owners("g:g")` holds no id; `lookups().owners("g:h")` is `o` (the same instance); `export(u.lua)` equals `freshSession()`'s ‡ | not taking a suspect entry again: `g:g` still holds `a.lua`'s id; taking every entry again on a relink: `g:h` is a new instance ‡ |
  | `testPatchKeySeedsOnlyItsReaders` | `v.lua` = `vim.api.a = 1` / `vim.fn.b = 2` / `return 1`; `r1.lua` = `return vim.api.a`; `r2.lua` = `return vim.fn.b`; both exports queried → `vim.fn.b = "s"` | the report's `closure` holds `r2.lua`'s export cell and not `r1.lua`'s ‡ | one PATCHES entry per owner file: `r1.lua`'s export is in the closure ‡ |
  | `testStructItemSeedsOnlyItsReaders` | `x.lua` = `local t = { a = 1 }` / `local u = { b = 2 }` / `return { t = t, u = u }`; `y.lua` = `local x = require("x")` / `return { a = x.t.a, b = x.u.b }`, `export(y.lua)` queried → `b = 2` becomes `b = "s"` | the closure holds the hole of `x.u.b` and not that of `x.t.a` ‡ | one STRUCT entry per file: both in the closure ‡ |
  | `testDeclarationValueEdit` | `d.lua` = `local t = {}` / `t.a = 1` / `return 1`; `declaration(d.lua, "field:t.a#0")` (bound by `state.bind`, `LuaSummarizerStatements.kt:279`, to `Prim(number)`, which reads no cell) queried; `t0 = readTracker({Declaration(d.lua, "field:t.a#0")}, refresh())` → `t.a = "s"` | `t0` reads -1; the declaration is `{string}` ‡ | no DECL hook in `declaration`: `t0` keeps its count ‡ |
  | `testDeclarationRebound` | `d.lua` = `local a = 1` / `local b = 2` / `local t = {}` / `t.c = a` / `return { x = a, y = b }`; `declaration(d.lua, "field:t.c#0")` (bound to `VarRef(a)`) queried → `return { x = b, y = a }` (`a`'s canonical id moves from 0 to 1, asserted; both variables' terms stay `Prim(number)`, so no cell is dirty; the dirty entries are DECL and STRUCT_TABLE of `t`'s table, whose field `c` now renders `V1`, which the watch does not read) → `local a = 1` becomes `local a = "s"` | after the second edit the declaration is `{string}`, its watch is bumped and its stored digest equals `freshDigest` ‡ | a DECL rendering without local ids: the first edit dirties nothing, the watch keeps its read of variable 0, and the second edit leaves it stale ‡ |
  | `testDeclarationAdded` | `d.lua` = `local a = 1` / `return 1`; `declaration(d.lua, "local:c#0")` queried (null); `t0` its tracker → `local c = true` inserted after the first line | `t0` reads -1; the declaration is `{boolean}` ‡ | no `filed` bump of a changed file outside the state (`d.lua` is not linked, since the path is absent): `t0` keeps its count ‡ |
  | `testDeclarationAddedInState` | as `testDeclarationAdded`, with `export(d.lua)` queried first so `d.lua` is a state file (asserted) | `t0` reads -1; the declaration is `{boolean}` ‡ | recording DECL only after the path is found: the watch reads only `d.lua`'s SUMMARY, which is not dirty, so `t0` keeps its count ‡ |
  | `testBinderParameterEntry` | `s.lua` = `---@generic T` / `---@param o { item: T }` / `---@return T` / `function item(o) end`; `h.lua` = `return item({ item = true, other = 1 })`, `export(h.lua)` queried → `{ item: T }` becomes `{ other: T }` (only the parameter table's STRUCT_TABLE is dirty) | `export(h.lua)` is `{number}` ‡ | no hook in `matchTable`: `{boolean}` ‡ |
  | `testBinderFunctionEntry` | `s.lua` = `---@generic T` / `---@param f fun(): T` / `---@return T` / `function run(f) end`; `h.lua` = `return run(function() return 1 end)`, `export(h.lua)` queried → `fun(): T` becomes `fun(): string, T` (only the function type's STRUCT_FUNCTION is dirty; slot 1 of the argument's call is empty, so `T` is unbound) | `export(h.lua)` is `{}` ‡ | no hook in `matchFunction`: `{number}` ‡ |
  | `testModuleMemoReplayed` | `src/d.lua` = `return 1`; `src/a/e.lua` = `return "s"`; `src/w.lua` = `return require("a.e")`; `src/x.lua` = `return require("d")`; `export(w.lua)` and `export(x.lua)` queried (`x`'s is `{number}`) → `src/a/e.lua` renamed `d.lua` (the URL order is kept; it is now `require("d")`'s first candidate, `src/a/d.lua` sorting before `src/d.lua`) | RELINKED; `export(x.lua)` is `{string}` and `export(w.lua)` `{?require-external}` ‡ | a `module` memo hit that replays nothing: `x.lua`'s hole cell recorded no MODULE read, so no answer for `"d"` is taken again and `export(x.lua)` stays `{number}` ‡ |
  | `testContentMoveDrops` | a directory `temp:///zlib`, outside the fixture's content root `temp:///src` (`LightPlatformTestCase.getSourceRoot()`): created in `setUp` as `LightTempDirTestFixtureImpl.java:40-43` creates its root, `VirtualFileManager.getInstance().findFileByUrl("temp:///")` then `createChildDirectory(this, "zlib")` in a `WriteAction`, deleted in `tearDown`; a project library `zlib` over it (`PsiTestUtil.addProjectLibrary(module, "zlib", listOf(dir), listOf(dir))`, `PsiTestUtil.java:392`, removed in `tearDown` by `PsiTestUtil.removeLibrary`, `:341`), added before any query; `src/a.lua` = `return g`, `src/b.lua` = `g = "s"`, `src/c.lua` = `g = 1`; `export(a.lua)` queried (`{number\|string}`) → `c.lua` moved to `zlib/` with `VirtualFile.move` in a `WriteAction` (one file system, so its id is kept; `temp:///zlib/c.lua` still sorts last, so the URL order is kept) | REBUILT with CONTENT_ROOTS; `export(a.lua)` is `{string}` ‡ | no content check: `{number\|string}` ‡ |
  | `testSummaryLost` | `d.lua` = `return 1`; `c.lua` = `return require("d")`; `export(c.lua)` queried → with `LuaSummaries.hiddenForTest = { it == <d.lua's URL> }`, a space appended to `d.lua` (so its count moves and step 2 reads it; the seam makes its summary null) → the seam reset to null and another space appended | the first edit RELINKED (`d.lua` deleted, its SUMMARY dirty, `"d"` taken again as none) and `export(c.lua)` `{?require-external}`; the second REBUILT with OWNER_OUTSIDE (`d.lua`, outside the state, regains its summary; its SUMMARY entry, which `"d"`'s answer read, is suspect; `"d"` taken again names `d.lua`) and `export(c.lua)` `{number}`; each equal to `freshSession()`'s (which reads through the same seam) ‡ | keeping a state file whose summary went null: the first edit's cells differ from scratch; a changed outside file's SUMMARY entry not suspect: the second edit is NONE ‡ |
  | `testSummaryMovesModule` | `src/a/d.lua` = `return "s"`; `src/d.lua` = `return 1` (a later candidate, never linked); `src/x.lua` = `return require("d")`; `export(x.lua)` queried (`{string}`; `linkedFileIds()` lacks `src/d.lua`, asserted) → with `LuaSummaries.hiddenForTest = { it == <src/a/d.lua's URL> }`, a space appended to `src/a/d.lua` | REBUILT with OWNER_OUTSIDE; `export(x.lua)` is `{number}`, equal to `freshSession()`'s ‡ | a changed state file's SUMMARY entry neither suspect nor, once deleted, dirty: `"d"` is not taken again and the edit is RELINKED ‡ |
  | `testLinkInputsDrop` | case 5's files, both exports queried → `(LuaProjectSettings.getInstance(project).state.targetModificationTracker as SimpleModificationTracker).incModificationCount()` | REBUILT; `linkedFileIds()` empty after the refresh | link inputs left out of the fast path: no report at all |
  | `testCombinationCapDrops` | `LuaLinkCalls.combinationCap = 2`; `Q03`'s `wrap.lua`; `h.lua` = `local v = 1` / `return { w = wrap(v) }`; `export(h.lua)` queried (one combination) → `v = "s"` and `v = true` appended after the first line (three atoms of `T`, past the cap) | REBUILT with COMBINATION_CAP; `export(h.lua)` equals `freshSession()`'s ‡ | not counting the hit: RELINKED ‡ |
  | `testUnqueriedFileGainsOwner` | `y.lua` = `n = 1`; `h.lua` = `local _ = 0`, never queried; `global("n")` queried; `t = readTracker({Global("n")}, refresh())` → `h.lua` becomes `n = "s"` | NONE; `t` reads -1; `global("n")` is `{number\|string}` ‡ | checking a changed file outside the state against state wants only: the retaken `g:n` names `h.lua` while the watch still reads it, so REBUILT with OWNER_OUTSIDE; not taking again the owners entry of a key an outside file now owns: `global("n")` stays `{number}` |
  | `testBumpDuringBuild` | case 5's files; `declaration(d.lua, "local:helper#0")` queried; `g = refresh()`; `return 1` → `return "x"`; `refresh()`; `t = readTracker({Declaration(d.lua, "local:helper#0")}, g)` | `t` reads -1; a tracker made with the second `refresh()`'s generation reads equal twice | a tracker that sums versions, or ignores `bumpedAt > generation`, reads equal twice |

- Why `testModuleMemoReplayed`'s mutant is reachable. `ensureLinked(x.lua)` builds `LuaLinkGraph.of`, which
  calls `files.module("d")` for `x.lua`'s wants (`LuaLinkGraph.kt:69`) before any cell is computed, with no
  recorder level open; `x.lua`'s `Require("d")` hole cell then calls `module("d")` again
  (`LuaLinkEval.kt:141`), a memo hit, so only the replay gives that cell its MODULE read. The rename moves the
  structure count, so step 3 takes every lookup entry again: `"d"` now answers `src/a/d.lua`, a state
  file. The hole memo has no such test: each watched answer has a session of its own, so a hole-memo hit only
  repeats reads already in the same set (design §3.5 Recorded reads).
- **The settle's falsifier.** `testSettleFalsifier` is the first of these candidates whose named answer renders
  differently in its two file orders under `LuaLinkService(project, byKey = false, settle = false)`'s
  `freshSession()`, and identically with the settle; for a candidate, the test asserts that the two orders'
  renderings are equal, and the settle off is its mutation:
  1. `Q04` (TYPE-25-03, Where R5 stops), and `Q04` with the two file names exchanged: `member(global("A"), "w")`;
  2. a depth cut: `chain.lua` generated with functions `c1` to `c50`, each `---@generic T` / `---@param x T`, `c1`
     to `c49` with body `return c<i+1>(x)` and `c50` with `return { x }`; `ga.lua` = `A = { v = c1(B.v), n = 1 }`
     and `gb.lua` = `B = { v = c25(A.n) }`, and the same with the two names exchanged: `member(global("A"), "v")`;
  3. R3's member stack: `testInheritanceCycleTerminates`' `classes.lua` split into `ca.lua` (`---@class A : B`,
     `local A = {}`, `A.a = 1`, `return A`) and `cb.lua` (`---@class B : A`, `local B = {}`, `B.b = "s"`, `---@type
     A`, `local x = require("ca")`, `return { a = x.b, b = x.a, miss = x.miss }`), and with the names exchanged:
     `export(cb.lua)`;
  4. R6's alias stack: `aa.lua` = `---@alias A B|number` / `---@type A` / `local a = nil` / `return { a = a, o =
     require("ab") }` and `ab.lua` = `---@alias B A|string` / `---@type B` / `local b = nil` / `return { b = b, o =
     require("aa") }`, and with the names exchanged: `export(aa.lua)`.

  If none qualifies, the settle is removed on evidence, not kept by default: every fuzzer gate run (Phase 4) and
  every relink sweep run (Phase 5) is made twice, once as specified and once with `-PnoSettle` (`build.gradle.kts`
  sets `lunar.link.noSettle`, which both tests read to build their services with `settle = false`). If every
  `-PnoSettle` run passes its gates, the settle is deleted before TYPE-25-04 lands: `LuaSccLinker`'s settle,
  `LuaLinkPass.exact`, `LuaSettle`, `LuaLinkedScc`'s `settled`, `settleRounds` and `settleNs`, the relink's step 3,
  `LuaRelinkPolicy.settle`, `LuaLinkFileState.exact`, `inexactFiles()`, the causes SETTLE and INEXACT,
  `testSettleSkippedWhenExact`, `-PnoSettle`, and design §3.3's Settling an SCC and §3.5's relink step 3 and
  `exact` flag; then the full suite reruns. If a `-PnoSettle` run fails a gate that its settled twin passes, the
  failing fuzzer seed's shrunk case becomes `testSettleFalsifier`, asserting that after the case's edit the
  relink's `cellValues()` equal `freshSession()`'s (relink against scratch), or the failing sweep edit becomes a named sweep
  case (as gitsigns' below), and the settle stays.
- Requirements cases 9, 10 and 10b, in `LuaLinkServiceTest`. Why case 10's `Module` watch is recomputed and keeps
  its count. Before the edit, `name`'s term is `Prim(string)`: a table field's string literal summarizes through
  `terminal` (`LuaSummarizerExpressions.kt:51`, via the field rule at `:69`); only a call argument gives a `Str`
  (`:174`, `:184`). After it, `helper()` summarizes through `funcCall` (`:104`) to `Call(VarRef(helper), [], 0)`
  (`:210`; `helper` is a local, `LuaWalkState.kt:80`), so the table's STRUCT_TABLE rendering differs and the
  entry is dirty. The watch read that entry: `LuaLinkRendering`'s table rendering evaluates each field
  (`LuaLinkRendering.kt:91`) through `LuaLinkReader.evalAt`, which resolves the node through `fileOf`. The field
  now evaluates the call hole, whose value is `helper`'s inferred return, `Prim(string)` after `return "x"`, so
  the digest rendering is `{T0{name={string};}B[]}` on both sides; `Declaration(helper)`'s rendering moves from
  `number` to `string` in `I[...]`.

  **Phase 3 result: Gates 1 to 3 pass.** The type.link package passes (137 tests: every row above, cases 9, 10
  and 10b). Test files are held for the whole test, so an edit never meets unloaded PSI (Gap 2.10). Every
  row's mutant goes red for the reason it names, except two:
  - `testSeed123`'s mutant (closure cells keep their old values) leaves the test green in both key orders. No value
    leaks in this engine's run of S123, so `testCycleClosingRead` alone catches that mutant.
  - `testNewWantMeetsGainedModule`'s mutant (new wants checked before the retake, through the lookups) is masked
    by step 3's rule that a changed file's new wants make a lookup entry "have a reader". The stale -1 passes, but
    the retaken entry still has a reader and drops. The mutant goes red only with that rule removed too.

  **The settle's falsifier:** none of the four candidates qualifies. Under `freshSession()` with
  `byKey = false`, each renders the same in both file orders, with and without the settle. Q04 `A.w` is
  `{T0{}B[]I{number}|T1{}B[]I{string}}`; the chain's `A.v` is `{}`; `export(cb.lua)` is
  `{T0{a={string};b={number};miss={};}B[]}`; and `export(aa.lua)` is
  `{T0{a={number|string};o={T1{b={number|string};o={#0};}B[]};}B[]}`. So the `-PnoSettle` runs of Phases 4 and 5
  decide whether the settle stays.

**Phase 4: the relink fuzzer.**
- `LuaRelinkFuzzTest` (`BasePlatformTestCase`, in `type/link/`) ports `fine2/src/Dr13FuzzTest.kt`'s generator,
  edit shapes and shrinker (DR-13, Fuzzer; DR-14's widened pool: globals `g1` to `g6`, chains of 3 to 5 writes).
  Each seed's files live in a directory `fs<seed>`, so a shrunk case reproduces (DR-14). Per case and per order
  (`LuaLinkService(project)` and `LuaLinkService(project, byKey = true)`): the "before" files are added, every
  export, every `global` and every declaration path of every file queried, the edit applied through
  `refreshMany`, and `cellValues()` and every watched key's rendering compared with `freshSession()`'s after
  `ensureLinked` of every state file: raw, export and sound mismatches as DR-08 defines them. **Watch freshness:**
  after the edit, every entry of `watches()` whose `bumpedAt` is not above the generation before the edit and
  whose reads are not cleared must have `digest` equal to `freshDigest(key)`; one that differs is a stale-watch
  mismatch. A case ending REBUILT is no mismatch; its `LuaDropCause` is counted, and the
  closure size is recorded.
- `testFixedSeeds` runs seeds 1 to 480 plus the pinned seeds 123, 282, 458, 642 and 1882 in the unit suite
  (DR-14 times a case); a builder run above 45 s cuts only the range 1 to N, never a
  pinned seed, and the cut is reported. `testGenericSeeds` runs seeds 1 to 100 with the generator's generic mode,
  which adds four statement kinds beside DR-14's, the fourth a generic class so the bare-class read-out is fuzzed: `---@generic T` / `---@param o { item: T }` / `---@return T` /
  `local function item(o) end`; `---@generic T` / `---@param f fun(): T` / `---@return T` / `local function
  run(f) end`; and `---@generic T` / `---@param x T` / `local function wrap(x) local y = { v = x } return { y.v }
  end` (no `---@return`, so its body is evaluated); and `---@class Box<T>` / `local Box = {}` / `---@generic T` /
  `---@param x T` / `---@return Box<T>` / `local function box(x) end`. Each is added to the callable names as DR-14's `id` is;
  `item`'s argument is always a one-field table `{ item = <expr> }` and `run`'s a `function() return <expr> end`; the default mode stays DR-14's generator, so the pinned seeds keep their programs. `testLongRun` returns at once unless `lunar.relinkFuzz.runs` is set; then
  it runs that many seeds from `lunar.relinkFuzz.seed` (default 1) and prints `[relinkFuzz:done] cases, failing
  seeds, mismatches per order, REBUILT per cause, closure p50/p99/max`. `build.gradle.kts`, beside the sweep
  opt-ins: `if (project.hasProperty("relinkFuzzRuns")) { systemProperty("lunar.relinkFuzz.runs",
  project.property("relinkFuzzRuns").toString()); systemProperty("lunar.relinkFuzz.seed",
  (project.findProperty("relinkFuzzSeed") ?: "1").toString()) }`.
- **Mutants.** The fixed seeds must go red under each of: closure cells keeping their old values, DR-14's
  cutoff, HOLE keyed by entry number (in `LuaLinkCells.keyOf` only), the linker absorbing in cells, the union
  env in place of monotone R5, `Unknown("generic")` in the link, and, through the watch-freshness check, no DECL
  hook, no hooks in `matchTable` and `matchFunction`, and a `module` memo hit that replays nothing. A mutant they leave green gets the first
  seed of a `-PrelinkFuzzRuns=9853` run that fails it pinned; a mutant no seed in 1 to 9853 fails is reported, and
  Risk 1.7 records it. The coarse-entry mutants are cost mutants, caught by the closure tests of Phase 3.
- **Fuzzer gate:** `builder-run libvirt "test -PrelinkFuzzRuns=9853 --rerun --no-build-cache --tests
  *RelinkFuzz*"`: 0 raw, 0 export, 0 sound and 0 stale-watch mismatches and 0 crashes in both orders; REBUILT on at most 1% of
  cases per order, with the `EVAL_CAP` share reported. **Fail:** stop before Phase 5; report each failing seed's
  shrunk case, its order and its mismatching cells.

  **Phase 4 result: the fuzzer gate passes, with the settle and without it.** `LuaRelinkFuzzTest` (generator in
  `LuaRelinkFuzzGen.kt` and `LuaRelinkFuzzEdits.kt`, shrinker in `LuaRelinkFuzzShrink.kt`) draws exactly DR-14's
  widened random sequence in default mode: a copy of DR-14's generator, run against the port, gave the same
  programs, edits and shapes for seeds 1 to 3000. A third mode, the structure mode (`LuaFuzzMoveEdits`,
  `testStructureSeeds` over seeds 1 to 150, `-PrelinkFuzzStructure` for `testLongRun`), draws its own edit forms
  on a generic-mode program, so the default and generic modes keep their programs and every pin.
  - **Gate**, seeds 1 to 9853 (`testLongRun`) plus `testFixedSeeds` and `testGenericSeeds`, each order: 0 raw,
    export, sound, answer and stale-watch mismatches, 0 crashes, 0 REBUILT (so no `EVAL_CAP` share), 60 NONE and
    9793 RELINKED; closure p50/p99/max 10/47/66 cells. The `-PnoSettle` twin reads the same. Neither run is a
    falsifier, so whether the settle stays is decided by Phase 5's two `-PnoSettle` runs. The fuzzer gives no sign
    that the settle changes a value in these programs.
  - **Generic mode beyond the gate**, seeds 1 to 9853 with `-PrelinkFuzzGeneric`, with and without the settle: 0
    mismatches of every kind, 0 crashes, 0 REBUILT in both orders; closure p50/p99/max 11/49/73. `box`, and so
    the generic class `Box<T>`, is called in 3131 cases, `item` in 3177, `run` in 3169 and `wrap` in 3142.
  - **Structure mode**, seeds 1 to 9853, with and without the settle: 0 mismatches of every kind and 0 crashes
    in both orders; 1411 NONE, 5212 RELINKED and 3230 REBUILT (2990 `OWNER_OUTSIDE`, 240 `URL_ORDER`); closure
    p50/p99/max 2/45/70. A REBUILT case is compared by its answers (its cells are dropped). Its forms, with
    cases and outcomes:

    | Form | Cases | Outcomes |
    |---|---|---|
    | export made `nil`, a literal or no return, and back (the summary stays) | 519 lost, 519 gained | all RELINKED |
    | a file renamed off Lua (`.txt`, no summary), and back | 517 lost, 486 gained | lost RELINKED; gained 485 REBUILT, 1 NONE |
    | a file added whose `require` is already written | 873 | all REBUILT |
    | a file deleted, still `require`d | 428 | all RELINKED |
    | a file renamed; renamed to a name already `require`d | 328; 361 | 141 NONE, 77 RELINKED, 110 REBUILT; 231 RELINKED, 130 REBUILT |
    | a target and its `require` created in one refresh, moves first or texts first | 510, 487 | all REBUILT |
    | the same two removed in one refresh | 501, 460 | all RELINKED |
    | a global, a global's field, the class `Box` or a local added to a file never queried | 467, 457, 527, 453 | 1904 of 1904 unlinked before the edit; NONE or REBUILT |
    | a generic parameter type edited (`id`, `item`, `run`, `wrap`, `box`) | 566, 561, 370, 269, 194 | all RELINKED |

    Removing a `return` does not lose the summary (`LuaSummaries.of` is null only off Lua, for a failed walk or
    under `hiddenForTest`), so both are generated. Every case that brings a file with a wanted summary into a
    module answer or an owner set drops `OWNER_OUTSIDE`, as design §3.5 step 3 says: a created target, a
    gained `.lua` name, a declaration a queried key reads. The relink itself is therefore exercised by deletions,
    losses, renames inside the state and parameter edits, and the drops by the answer check.
  - **The cut.** Builder runs of `testFixedSeeds` over seeds 1 to 480 and the pins took 48.8 s and 46.2 s, past
    45 s, so the range is cut to 1 to 400; every pinned seed stays. The 1 to 400 runs took 28 s to 46 s, the
    spread following the builder's load (69 to 113 ms a case), so a further cut would chase that load. Seeds 1 to
    9853 still run in the gate.
  - **Mutants**, the unit seeds (`testFixedSeeds` and `testGenericSeeds`) before any new pin:

    | Mutant | Unit seeds | 9853-seed run | Pinned |
    |---|---|---|---|
    | closure cells keep their old values | red (35 seeds) | | |
    | DR-14's cutoff | red | | |
    | HOLE keyed by entry number in `keyOf` | red | | |
    | the linker absorbing in cells | green | red, first seed 2280 (8 seeds; generic mode 10) | 2280 in `testFixedSeeds`, red with it |
    | the union env in place of monotone R5 | green | generic mode: red, first seed 547 (22 seeds) | 547 in `testGenericSeeds`, red with it |
    | `Unknown("generic")` in the link | red (`testGenericSeeds`, seed 63) | | |
    | no DECL hook | red, stale-watch only | | |
    | no hook in `matchTable` | green | generic mode: green | structure seeds: red (4 seeds, `item` parameter edits) |
    | no hook in `matchFunction` | green | generic mode: green | structure seeds: red (4 seeds, `run` parameter edits) |
    | a `module` memo hit that replays nothing | green | green | structure seeds: red (10 seeds: renames, deletions, additions) |

    The structure column is `testStructureSeeds`. Rerun with it, every mutant red before stays red in the same
    tests, the closure, HOLE-key and `Unknown("generic")` mutants also on structure seeds; the absorbing and
    union-env mutants are red through their pins. The shrunk `matchTable` case is one file: `item({ item = 1 })`
    with the parameter `{ item: string }` edited to `{ item: T }`; the memo case is `m1` requiring `m2` and `m2`
    renamed. "No DECL hook" goes red only because the fuzzer also queries the declaration paths the edit adds
    (below).
  - **Edge cases reached** over the 9853 default seeds: 908 cases add a declaration path to a linked file and 586
    remove one, and every edit shape occurs (2015 chain closes, 167 cross-file cycles, 274 required-file returns).
    Lost and gained summaries, structure moves, a `require` target appearing in the same refresh as its want,
    declarations added to unlinked files and parameter edits are the structure mode's (above).
  - **Deviations.** The fuzzer queries, besides every export, global and declaration path of the "before" files,
    every class their summaries name and every declaration path and global the "after" texts will hold, read
    from a summary of each new text, so a path the edit adds has a watch that read it as absent. "Sound" counts
    a raw mismatch whose atoms differ by key, an upper bound of DR-08's definition, which needs DR-08's overlay
    compute; the gate reads 0 raw, so the two agree. The live answer of every watched key is compared with the
    fresh session's ("answer"). Watch freshness evaluates every digest in one fresh session through
    `LuaLinkWatching.watch`, as `freshDigest` does in a session per key; a digest is the hash of the rendering
    alone, so the shared session gives the same digests in about 2% of the time. The edit is written as
    `refreshMany` writes it, then each order's service refreshes. The fuzzer holds every file it adds (Gap 2.10),
    so it never takes the unloaded-PSI path.

**Phase 5: the relink sweep (correctness and timing gates).**
- `build.gradle.kts`: a sibling opt-in after `withLinkSweep`'s block: without `-PwithRelinkSweep`,
  `excludeTestsMatching("*RelinkSweep*")`; with it, `build/relink-sweep` is deleted first.
- `LuaRelinkSweepTest` (`BasePlatformTestCase`, one test per member as `LuaLinkExportSweepTest`, with its member
  fixture and file selection). Per member: a new `LuaLinkService(project)`; `export` of every file in URL order,
  and `global(n)` for every `n` in every member file's `summary.globals`. The edits follow DR-08's generator plus
  DR-13's swap, in this order: every export edit, every swap edit, every sweep edit.
  - **Sweep edit:** insert `local _ = 0; ` at the start offset of the last `LuaBlock` whose parent is a
    `LuaFuncDecl`, `LuaLocalFuncDecl`, `LuaGlobalFuncDecl` or `LuaFuncDef`.
  - **Export edit:** the last match of `(?m)^return[ \t]+([A-Za-z_][A-Za-z0-9_]*)[ \t]*;?[ \t]*$`, if only
    whitespace follows it; insert `<name>.__t23 = 0;\n` at the match start.
  - **Swap edit:** the last two adjacent lines that both match
    `^[ \t]*(?!local\b)([A-Za-z_][A-Za-z0-9_.]*)[ \t]*=[ \t]*([A-Za-z0-9_."' ]+?)[ \t]*;?[ \t]*$`; their two
    right-hand sides (group 2) are exchanged in one write command. A file with no such pair has no swap edit.
  - **Named case:** gitsigns' export edit of `lua/gitsigns.lua` at offset 7262 (DR-14, the man.lua residue), run
    first in that member: 0 raw mismatches.
  - Each edit: `replaceString` (both ranges for a swap) in a write command, `commitDocument`,
    `FileBasedIndex.getInstance().ensureUpToDate(LuaSummaryIndex.NAME, project, GlobalSearchScope.allScope(project))`;
    time `refresh()`. After a REBUILT, also time the first query (`export` of the edited file) and add it to
    that edit's relink time, then query every watched key again, untimed. Time a second `refresh()` (the cached
    read). If the file's digest changed, compare `cellValues()` with `freshSession()`'s after `ensureLinked` of
    every state file, every watched key's rendering with the fresh session's, and every stored watch by Phase 4's
    watch-freshness rule. Revert, refresh, and compare
    `cellValues()` with the values before the edit.
- Row (`build/relink-sweep/sweep.jsonl`): member, edits per shape, digest-changed edits, raw mismatches (cells
  whose values differ or that exist on one side only), export mismatches, stale-watch mismatches, revert mismatches, NONE / RELINKED /
  REBUILT counts by `LuaDropCause`, closure cells per edit (p50, p99, max), state cells, recorded reads and
  `LuaLinkNames` size (memory proxy), and the relink and cached-read times of digest-changed edits after the
  first 20 export and 5 sweep edits (warm-up, as DR-08).
- **Correctness gate:** in each of two runs, 0 raw, 0 export, 0 stale-watch and 0 revert mismatches in every member, and
  REBUILT on at most 1% of the run's edits. **Timing gate:** in both runs, relink p99 at most 25 ms pooled over
  members (rebuilt edits included, with their first query) and in differ and in gitsigns each on its own, and
  cached-read p99 under 2 ms; the maximum is reported. **Fail:** stop before TYPE-25-05; the failing edits' rows
  go to the supervisor with design §3.5.

  **Phase 5 result: both gates pass, and the settle stays with `testSettleFalsifier`.**
  `LuaRelinkSweepTest` (edits in `RelinkSweepEdits.kt`, rows in `RelinkSweepRows.kt`) shares the fuzzer's
  comparisons (`LuaRelinkChecks`) and the link sweep's member fixture. It reads source patterns the way a live
  IDE's read-lock caller does: prewarmed, through `RockspecSourcePathProvider`'s read-lock path. In unit-test
  mode those patterns are otherwise rediscovered synchronously after every PSI change, which costs 18 to 21 ms
  in each timed stamp. Each run covers 35 members and 3560 edits (1270 export, 598 swap, 1692 sweep), 1656 of
  them digest-changed and 1205 timed.

  | Run | Mismatches | REBUILT | Relink p99 (all members) | differ | gitsigns | Cached p99 |
  |---|---|---|---|---|---|---|
  | settled 1 | 0 | 0 of 3560 | 9.1 ms | 19.0 ms | 8.8 ms | 0.06 ms |
  | settled 2 | 0 | 0 of 3560 | 10.2 ms | 13.8 ms | 12.8 ms | 0.05 ms |

  - **Correctness:** passed in both runs. Every member had 0 raw, export, answer, stale-watch and revert
    mismatches, and the gitsigns named case had 0 raw. The fuzzer's 9853-seed default and structure runs stay
    at 0 mismatches in both orders.
  - **Timing:** passed in both runs. The maximum was 19.0 ms and 25.3 ms; 0 and 1 of 1205 timed edits took over
    25 ms.
  - **Two defects were fixed on the way.** Each has a test that was red first or goes red under its mutant:
    - **`__call` recursion.** A self-callable table (`t.__call = t`, prism `engine/core/object.lua` under the
      swap edit) recursed without bound in R4, from scratch as well. R4 now keeps a recursion stack, as R3
      does (`testSelfCallTerminates`).
    - **Whole-graph ranks.** Every published state ranked the whole read graph, 26 ms of each differ relink.
      Carrying a state's ranks forward still left an 18 to 39 ms re-rank whenever design §3.5 Ranks' recompute
      condition held, on 225 of 3560 edits, so pooled p99 stayed at 28.2 and 35.8 ms. A relink now ranks its
      own closure (design §3.5 Ranks), and the state holds no ranks. `LuaRelinkRanksTest` checks that the
      relink's ranks equal the closure-local Tarjan and that a cycle through the closure is one SCC.
  - **Settle decision: kept.** Two `-PnoSettle` runs on the carried-ranks code had 150 mismatches, all in differ,
    on `lua/differ/merge/files.lua`'s `VAR:6` and `HOLE:10199`: the bare `T[]` of `vim.tbl_filter`'s result was
    lost. `testSettleFalsifier` is that case reduced, by a greedy pass over the member and its `neovim` definition
    library and then over parseable lines, to six small files. It goes red with the service unsettled and with
    the SCC link's settle alone off (design §3.3 Settling an SCC). With only the relink's step 3 off it stays
    green, so step 3 has no falsifier of its own.

**Exit.** `tooling/gce-builder/gce-builder.sh run test` green with every test above and every existing
`type.link` test passing, Phase 0's listed expectations changed; `ktlintCheck` green; Gate 0 and Gate 1 passed;
two `-PwithLinkSweep` runs passing their gates; the fuzzer gate passed; two `-PwithRelinkSweep` runs passing both
gates; and the settle either has `testSettleFalsifier` or is deleted (Phase 3, The settle's falsifier).

### TYPE-25-05: Linked lookups behind the switch
- **Scope:** the switch `lunar.types.linkedEngine` and, behind it, `LuaLinkedTypes`, `LuaLinkedTypeConverter`, `refresh()` before the snapshot `CachedValue`, the snapshot dependency under the switch, and the consumers' cross-file reads (design §3.7, §4.1); settles Gap 2.2 and Gap 2.4. `LuaDeclPaths.pathOf`/`find` run a whole walk per call and `declarationsOf` does not catch `StackOverflowError` as the indexer does: cache per file stamp, check the summary's stamp before trusting a path (DR-03), and guard deep files. A function node's digest rendering gains its implicit `self` and generic names (design §3.5).
- **Size:** L. **Depends on:** TYPE-25-02, TYPE-25-04.
- **DRs before its detailed plan:** none of its own; TYPE-25-04's relink sweep must have passed (it did, TYPE-25-04 Phase 5).
- **DRs it runs:** DR-15 to DR-19, each in the phase its row names (risks-and-gaps).
- **Status:** done. Phases 1 to 5 landed; the switch defaults off. The switch-on sweep holds the release (Phase 5 result). BUG-142, BUG-143 and BUG-144, which its traces found, are fixed.

#### Detailed plan
New production code is in `net.internetisalie.lunar.lang.psi.types.link` unless a bullet names another package;
unit tests go in `src/test/kotlin/net/internetisalie/lunar/type/link/`. The story extends `LuaDeclPaths`,
`LuaLinkService`, `LuaLinkState`, `LuaLinkSession`, `LuaLinkReader`, `LuaLinkEval`, `LuaLinkRendering`,
`LuaLinkWatching`, `LuaSummarizerStatements`, `LuaSummaryIndex`, `LuaTypeSourceRecorder`,
`LuaTypesSnapshot.forFile`, `LuaTypeManagerImpl`'s doors, `LuaProjectSettings.State`, the consumers of design §3.7
and the MAINT-60 sweep, and replaces nothing. With the switch off every changed path takes its existing branch,
except the digest rendering and the summary's `declaredSignature`, which only the linker reads; a source frame's
`linkKeys` stays empty, because no door reports a key.

**Executed before this plan**, on the libvirt builder, each probe reverted afterwards. This block is the one home
for their values, which are transcribed from the probes' printed output; that output was not preserved.
- A probe at `0de720c7`, switch off, instrumenting each consumer site of Phase 4.
- A prototype at `8571142d`, switch on, of:
  - the converter and the `globalType`, `moduleType` and `classType` doors;
  - a linked `resolveType` branch that used a `resolvingTypes` guard with forced bases, since replaced by design
    §3.7's Cycle cut, which no probe ran;
  - the conversion cache;
  - a summarizer `declaredSignature` rule.

The results:
- **Cyclic hierarchy**: `@class A : B` / `---@field a integer` in `a.lua` and `@class B : A` / `---@field b
  integer` in `b.lua`, then `resolveType("A")`'s `getMembers()`, `resolveMember("zz")` and `isAssignableTo(STRING)`.
  - Switch off (`0de720c7`): `A`'s base `B` resolves back to the same `A` instance, and all three throw
    `StackOverflowError`.
  - Switch on with the cache, no cut and no forced bases, the guard never firing: all three throw
    `StackOverflowError`. That is the no-cut case the Phase 3 mutation reproduces.
  - Switch on with the guard and forced bases: `members=[a, b] missing=null assignable=false`, and `B`'s base was
    `unknown`, with the cut edge depending on resolution order. That is the order-dependence and the in-lazy
    resolution the Cycle cut removes.
- **The conversion cache**: `lib.lua` = `local _ = 0` / `---@class Builder` / `Builder = {}` /
  `function Builder:m() return self end`, and `use.lua` = `local b = Builder` / `local r = b:m():m()`.
  - With the cache: `materialize=Table sameGlobal=true sameClass=true r=Builder`.
  - Without it: `sameGlobal=false sameClass=false`, and `materialize` and `r` threw `StackOverflowError`.
  - An edit and a `refresh()` published a new state: `same=true afterRelinkSame=false generation=1 b=number`.
- **Link keys in a second build**: `r1.lua` and `r2.lua`, each `local k = require("k")` / `local z = k.z`, with
  `K`'s parts in `k.lua` and `x.lua`. Both builds recorded `Global(name=require),Module(…),Class(name=K)`. After
  `x.lua` gained `X.z = 1`, `r2.lua` rebuilt with `z` as `number` (`afterEditSame=false z2after=number`). The same
  held with keys kept outside the source frames, so this fixture does not show the replay (risks-and-gaps Gap 2.4).
- **Declared signature**: two summarizer rules were run on the fixtures below, the plan's
  `params.any { it.type != null }` and one counting every tag but an implicit `self`. Their output was identical,
  because every tag named a parameter. These fixtures do not separate the rules; `testDeclaredSignatureFromParamTags`
  and `testDeclaredSignatureParity` test the plan's rule.
  - `lib.lua` = `---@class L` / `local L = {}` / `---@param a number` / `---@param b number` /
    `function L.f(a, b) end` / `return L`, called from `use.lua` through `require("lib")` as `L.f(1)`,
    `L.f("x", 2)` and `L.f(1, 2, 3)`:
    - Off: `f=declared=true … params=[a:number, b:number] returns=unknown`. Errors are only hypotheses:
      `Too many arguments … got 3`, and `fun(a, b) | fun(a, b) is not assignable to fun(p)`.
    - On: `f=declared=true … params=[a:number, b:number] returns=void`. Errors: `ERROR:string is not assignable
      to number`, `WARNING:Too few arguments…`, `WARNING:Too many arguments…`.
    - On, without the rule: `declared=false`, and all three are `HYPOTHESIS`.
  - `---@param self S` on `function S:m(a)`:
    - Off: `declared=false … params=[] returns=unknown`.
    - On: `declared=false … params=[a:unknown] returns=void`.
- **Method templates.** `t.lua` = `---@class T` / `local T = {}` / `---@generic V` / `---@param v V` /
  `---@return V` / `function T:keep(v) return v end` / `return T`, with `use.lua` = `local T = require("t")` /
  `local r = T:keep("s")`:
  - With either summarizer rule: `templates=[keep] genericMethod=true keep=declared=true self=true generics=[V]
    params=[v:V] returns=V`, and `r=string`, as with the switch off.
  - Without the rule: `templates=[] genericMethod=false keep=declared=false`, and `r=V`.
- **Rendering**, switch off.
  - Today's rendering is unchanged by both of these edits, so the module's watch is not bumped; Phase 2's `S` and
    `G[…]` markers are what change it:
    - `local M = {}` / `function M:run(a) end` and the same file with `M.run` both render
      `{T0{run={F1(a:,)->I[]};}B[]}`;
    - `---@generic T` renamed to `U` in a generic member renders the same.
  - With Phase 2's rendering change applied and `LuaLinkerTest.kt:128` updated as that bullet says, every test
    class in `net.internetisalie.lunar.type.link` ran green, the TYPE-25-04 relink and fuzzer tests among them.
- **Consumer reach, cross-file, with the switch off and on:**
  - `LuaExpectedCallbackResolver.functionTypeOf` is reached by `lib.lua` = `lib = {}` /
    `---@param cb fun(n: number)` / `function lib.each(cb) end` with `test.lua` = `local lib = require(modname)` /
    `lib.each(function(x) end)`; `x` infers `number` both ways.
  - It is not reached by a colon call through a literal `require` (`m:each(fn)`, with and without `---@class`),
    nor by a global table's colon call (`M:each(fn)`). The `---@class` and global-table forms infer `x` as
    `number` without it.
  - `LuaMethodChainInlayHintProvider.inferredReturnNames` is reached by Phase 4's chain fixture both ways. There,
    `---@field setName any` shadows `function Builder:setName`, and the linker answers that member as
    `{any|F0(n:,)->I[…]}`.
  - `LuaParameterInlayHintsProvider.resolveStandardCall`'s declaration fallback, switch off, is reached only by a
    global function declared inside another function's body (`paramStandard lib.lua from test.lua`). Switch on, it
    is reached by nothing tried: the linker answers that callee as `{F0(a:,b:,)->I[]}`, so the callee's type
    answers first.
  - Its `resolveMethodCall` fallback is reached by no fixture tried, either way: colon calls through a literal
    `require`, an unknown local, an undeclared global, and a dynamic `require` with a nested or a bare receiver.

Every other runtime premise is one of DR-15 to DR-19, and every value in a test table is confirmed only by the
production test, which the row's mutation must turn red.

**Switch-on tests** extend the new `abstract class LuaLinkedTestCase : LuaRelinkTestCase()` (`type/link/`). Its
`setUp` calls `LuaLinkService.getInstance(project).resetForTest()` and
`Registry.get(LuaTypeEngineSwitch.KEY).setValue(true, testRootDisposable)`, and exposes
`linked = LuaLinkService.getInstance(project)`, the service snapshots read (`LuaRelinkTestCase.service` is a
separate instance). It inherits `add`, which holds every file's PSI so an edit is never a structure move
(Gap 2.10), and `refreshEdit`, after which a test calls `runReadAction { linked.refresh() }`. "Case 5's files"
are `c.lua` = `local d = require("d")` / `local n = d.name` and `d.lua` = `local function helper() return 1 end` /
`return { name = "s" }`; "read `c.lua`" is `runReadAction { LuaTypesSnapshot.forFile(c) }`, and "`n`" is
`graphTypeToLuaType(getValueType(<n's name in local n>))` of that read. A door's `ctx` is the PSI file of the
test's first file. Test specs use `requireNotNull`, never `!!`.

**Phase 1: declaration paths.** [Must] Independent of the switch; lands first.
- `LuaDeclPaths` (`LuaDeclPaths.kt:15`) gets `internal fun tableOf(file: LuaFile): LuaDeclTable` =
  `CachedValuesManager.getCachedValue(file) { CachedValueProvider.Result.create(LuaDeclTable(declarationsOf(file)), file) }`:
  one walk per PSI modification of the file. New `internal class LuaDeclTable(entries: List<Pair<String, PsiElement>>)`
  with `val paths: Set<String>`, `fun pathOf(element: PsiElement): String?` (an `IdentityHashMap`) and
  `fun find(path: String): PsiElement?` (a `HashMap`), both built in its constructor. `pathOf` (`:19`) becomes
  `tableOf(file).pathOf(enumeratedForm(decl))` and `find` (`:25`) `tableOf(file).find(path)`; their contracts
  are unchanged.
- `declarationsOf` (`:16`) catches `StackOverflowError`, logs
  `LOG.warn("No declaration paths for ${file.name}: the walk overflowed the stack", overflow)` and returns an
  empty list, as the indexer does (`LuaSummaryIndex.kt:50-55`); `LOG` is `logger<LuaDeclPaths>()`.
- New `fun isCurrent(file: LuaFile, summary: LuaFileSummary?): Boolean`: `summary != null &&
  summary.declarations.keys == tableOf(file).paths`. A summary carries no stamp; its declaration keys are the
  check. DR-03 found the index and PSI both answer for the committed document, so this is false only while the
  index lags the PSI, and `LuaLinkedTypes.declarationType` then answers null.

  | Test (`LuaDeclPathsTest`) | Given | Then | Mutation that turns it red |
  |---|---|---|---|
  | `testTableCachedUntilEdit` | `paths.lua` (the class's `source`) | `assertSame(tableOf(f), tableOf(f))`; after appending `local z = 1` in a write command and committing, `assertNotSame` the earlier table, and `find(f, "local:z#0")` is the new declaration | no cache: the first `assertSame` fails; a provider depending on `ModificationTracker.NEVER_CHANGED`: `find` is null |
  | `testDeepFileHasNoPaths` (DR-18) | `deep.lua`: 400 nested `do` blocks around `local x = 1`, configured on the test thread | on `Thread(null, r, "deep-paths", 128 * 1024)`, `r` = `runReadAction { declarationsOf(f) }`, the result is empty and the thread's uncaught-exception handler saw nothing; control: on the test thread the result's paths are `["local:x#0"]` | removing the catch: the handler records `StackOverflowError` |
  | `testIsCurrent` | `paths.lua`, `other.lua` = `local q = 1` | `isCurrent(paths, LuaSummaries.of(paths.vf, project))` true; with `other.lua`'s summary false; with null false | `isCurrent` returning true for a non-null summary |

  **Phase 1 result: passed.** `LuaDeclPathsTest` green (6 tests); each new test turned red under its listed
  mutation: no cache failed the first `assertSame`, `NEVER_CHANGED` left `find` null, removing the catch let the
  handler record `StackOverflowError` on the 128 KiB thread, and the loosened `isCurrent` accepted `other.lua`'s
  summary. The enumerated element of `local z = 1` is the name `z`, so the test checks `find`'s answer by its text
  and offset. A path or element listed twice keeps its first entry, as the list scan it replaces did.

**Phase 2: the switch, the rendering and the converter.** [Must] Nothing calls a linked door yet.
- `plugin.xml`: design §4.1's `<registryKey …/>`, beside `LuaLinkService`'s `<projectService>` (`plugin.xml:593`).
- `LuaTypeEngineSwitch.kt` (package `…lang.psi.types`): `object LuaTypeEngineSwitch { const val KEY =
  "lunar.types.linkedEngine"; fun isLinked(): Boolean }` and `@Volatile private var lastSeen = Registry.is(KEY,
  false)`. `isLinked()`: `now = Registry.is(KEY, false)`; when `now != lastSeen`, for each `p` of
  `ProjectManager.getInstance().openProjects` with `!p.isDefault && !p.isDisposed`, call
  `LuaProjectSettings.getInstance(p).state.engineChanged()`, then
  `ApplicationManager.getApplication().invokeLater({ restartDaemon(p, REASON) }, p.disposed)` (design §3.8: never
  a restart inside the caller's read action), and only then `lastSeen = now`; return `now`. Design §4.1, Flip
  detection, states what this ordering guarantees. `const val REASON = "Lunar type engine switched"`, and
  `@Volatile internal var restartDaemon: (Project, String) -> Unit = { p, reason ->
  DaemonCodeAnalyzer.getInstance(p).restart(reason) }`, with a `@TestOnly` setter: the one seam a test replaces.
  `restart(Object)` is public and non-deprecated (`DaemonCodeAnalyzer.java:64`). The daemon's own signals do not
  serve a test: `DaemonCodeAnalyzerImpl.restart` (`:637`) marks every file dirty and calls `stopProcess`, which
  publishes `DAEMON_EVENT_TOPIC`'s `daemonCanceled` only when a highlighting pass is in progress
  (`DaemonCodeAnalyzerImpl.java:740`, `:1545`), and `FileStatusMap` is `@ApiStatus.Internal`.
- `LuaProjectSettings.State.engineChanged()`, beside `setTarget` (`LuaProjectSettings.kt:146`):
  `(targetModificationTracker as SimpleModificationTracker).incModificationCount()`.
- `LuaSummarizerStatements.bindParams` (`LuaSummarizerStatements.kt:358`), after its parameter loop:
  `frame.function.declaredSignature = frame.function.params.any { it.type != null }` (design §3.2). A
  `:`-method's `params` exclude `self`, so a `---@param self` tag alone leaves it false, as the recursive engine's
  `withoutImplicitSelf` does. `LuaSummaryIndex.getVersion()` (`LuaSummaryIndex.kt:37`) goes from `2` to `3`, so
  stored summaries are rebuilt: every Lua file is reindexed once, at the first start after the upgrade. The digest rendering needs no change: the flag is true exactly when some parameter
  renders a type.

  | Test (`LuaSummarizerTest`) | Given | Then | Mutation that turns it red |
  |---|---|---|---|
  | `testDeclaredSignatureFromParamTags` | `c.lua` = `local C = {}` / `---@param a number` / `function C.f(a, b) end` / `function C.g(a) end` / `---@param self C` / `function C:m(x) end` / `---@param x number` / `function C:n(x) end` / `---@param zz number` / `function C.h(a) end` / `return C`; the export table as `testImplicitSelf` reads it | `functionOfField` gives `declaredSignature` true for `f` and `n`, false for `g`, `m` and `h` | no assignment: `f` false; a rule counting every tag but an implicit `self` (the one the prototype also ran): `h` true; `tags.isNotEmpty()`: `m` and `h` true |

- `LuaLinkRendering` (`function`, `LuaLinkRendering.kt:65`; the `F` is appended at `:70`): after `F<number>`, append `S` when
  `function.implicitSelf` and `G[<function.generics joined by ,>]` when `function.generics` is non-empty, then
  `(`; the KDoc's function form becomes `F<n>[S][G[…]](p:type,…)->[D[…]]I[…]` (design §3.5). The one literal
  function rendering in the tests, `LuaLinkerTest.kt:128`, becomes `{F0S()->D[{string}]I[{string}]}`, because
  `Shape:name` has an implicit self.
- `LuaLinkedClass` (`LuaLinkSession.kt:11`) gains a third property, `val shape: LuaLinkedClassShape`. New holders
  `class LuaLinkedClassShape(val bases: List<String>, val generics: LuaLinkedGenerics, val alias: LuaLinkValue?)`
  and `class LuaLinkedGenerics(val names: List<String>, val fields: SortedMap<String, String>)`. New member
  `internal fun classShape(name: String): LuaLinkedClassShape` of `LuaLinkReader` implements design §3.7, Class
  shape, with its bases cut by design §3.7's Cycle cut. A private helper `uncutBases(name: String): List<String>`
  computes the bases bullet before the cut. `cut(name, bases)` keeps `b` unless `b < name` and
  `reaches(b, name)`; `reaches(from, to)` is a breadth-first walk over `uncutBases`, with a `HashMap` memo of
  `uncutBases` for the call and a visited set. `LuaLinkEval.recordNamed` (`LuaLinkEval.kt:175`) becomes `internal` for it. `LuaLinkSession.linkedClass`
  (`:66`) returns `LuaLinkedClass(name, reader.classMembers(name), reader.classShape(name))`.
- `LuaLinkWatching`: `classRendering` (`:78`) writes the shape before the members (design §3.5, the
  digest rendering); `answerOf` (`:59`) moves unchanged to the companion as `internal fun answerOf(key: LuaExportKey):
  (LuaLinkSession) -> Any?`, and `fileOf` (`:83`), which it calls and which reads no instance state, moves with it
  as a `private` companion function, so the instance's `rewatch` code and `answerOf` both reach it; `renderingOf` (`:71`) gains `is LuaLinkMapped<*> -> renderingOf(value.answer)`.
  New `internal class LuaLinkMapped<R>(val answer: Any, val mapped: R?)` in the same file.
- `LuaLinkState` (`LuaLinkState.kt:170`) gains, in its body, `internal val conversions =
  ConcurrentHashMap<LuaExportKey, LuaLinkConverted>()`, with `internal class LuaLinkConverted(val value: Any?)` in the
  same file (a `ConcurrentHashMap` holds no null). It is not copied by `dropped()` or any builder: every new state
  starts empty (design §3.7, Conversion cache).
- `LuaLinkService`:
  - `attempts` (`:145`) returns `LuaQueryResult<T>`, a new `private class LuaQueryResult<T>(val value: T?, val state:
    LuaLinkState)`: `LuaQueryResult(attempt.value, base)` where it returned `attempt.value` with no state, and
    `LuaQueryResult(attempt.value, state)` after a winning, non-retry publish. `query` (`:134`) returns
    `attempts(query, overflowed = false).value`.
  - `internal fun converted(key: LuaExportKey, convert: (Any, LuaLinkReader) -> Any?): Any?`: assert read access;
    null in dumb mode; `refresh()`; `published.get().conversions[key]?.let { return it.value }`; then, catching
    `IndexNotReadyException` as `query` does (null), `result = attempts(LuaLinkQuery(key) { session ->
    LuaLinkWatching.answerOf(key)(session)?.let { LuaLinkMapped(it, convert(it, session.reader)) } }, false)`,
    `fresh = LuaLinkConverted(result.value?.mapped)`, and `(result.state.conversions.putIfAbsent(key, fresh) ?:
    fresh).value`. The conversion runs in the session that answered (design §3.7).
  - `@TestOnly internal fun publishedState(): LuaLinkState = published.get()`.
  - `internal fun moduleFile(name: String): VirtualFile?` = `module(name)` (`:226`, `@TestOnly` removed)
    `?.takeIf { it >= 0 }?.let { VirtualFileManager.getInstance().findFileById(it) }`.
  - `@TestOnly internal fun resetForTest()` = `published.set(LuaLinkState.empty())`.
- `LuaTypeSourceRecorder` (`LuaTypeSourceRecorder.kt`): `SourceFrame` (`:58`) gains `val linkKeys:
  MutableSet<LuaExportKey> = ConcurrentHashMap.newKeySet()`; `absorb` (`:72`) and `absorbCovered` (`:85`) each
  begin `linkKeys.addAll(other.linkKeys)`; `isEmpty` (`:102`) adds `&& linkKeys.isEmpty()`. New `fun
  reportLinkKey(key: LuaExportKey)` = `routed(raw = { it.linkKeys.add(key) }, covered = { it.linkKeys.add(key) })`
  (`routed`, `:210`), beside `reportDoorRead`. Design §3.7, Snapshot dependencies.
- `LuaLinkedTypeConverter.kt`: `internal class LuaLinkedTypeConverter(private val reader: LuaLinkReader, private val
  context: PsiElement)`, one per door call: `fun toLuaType(value: LuaLinkValue): LuaType`, `fun toClassType(linked:
  LuaLinkedClass): LuaType`, a `HashMap<String, LuaType>` keyed by `LuaLinkAtom.key`, and `@TestOnly @Volatile
  internal var locateSources = true` in its companion (DR-19). The rules are design §3.7 Conversion; it calls no
  door and no `LuaLinkService` query.
- `LuaLinkedTypes.kt` (package `…lang.psi.types`): `object LuaLinkedTypes` with the doors of design §2. Each first
  returns its no-answer value when `DumbService.isDumb(project)`, before reporting anything; otherwise it calls
  `LuaTypeSourceRecorder.reportLinkKey(key)`, and its answer is `service.converted(key) { answer, reader ->
  LuaLinkedTypeConverter(reader, context).<toLuaType|toClassType>(answer as <LuaLinkValue|LuaLinkedClass>) } as
  LuaType?`:
  - `moduleType(name, context): LuaType`: `service.moduleFile(name)`, key `Module(linkFileId(file))`;
    `LuaPrimitiveType.ANY` when there is no file, no id, or no known atom (as `doResolveModule`,
    `LuaTypeManagerImpl.kt:345`).
  - `globalType(name, context): LuaType?`: key `Global(name)`; null when the value has no known atom.
  - `classType(name, context): LuaType?`: key `Class(name)`; null when `linkedClass` is null.
  - `declarationType(decl): LuaType?`: `file = decl.containingFile as? LuaFile`, `path = LuaDeclPaths.pathOf(decl)`,
    `LuaDeclPaths.isCurrent(file, LuaSummaries.of(vf, project))`, key `Declaration(linkFileId(vf), path)`, context
    `decl`; null when any step fails.

  A known atom is any atom but `LuaLinkAtom.Unknown`.
- `LuaCrossFileTypes.kt` (package `…lang.psi.types`): `object LuaCrossFileTypes { fun valueTypeOf(decl: PsiElement,
  from: PsiFile): LuaType? }`: `declFile = decl.containingFile as? LuaFile ?: return null`; when
  `LuaTypeEngineSwitch.isLinked() && declFile != from`, `LuaLinkedTypes.declarationType(decl)`; else
  `LuaTypesSnapshot.forFile(declFile)` and `graphTypeToLuaType(getValueType(decl))`, today's read.

  The switch (`LuaTypeEngineSwitchTest`, `src/test/kotlin/net/internetisalie/lunar/type/`, a `BasePlatformTestCase`;
  each test first calls `isLinked()` once, so `lastSeen` matches the registry whatever ran before):

  | Test | Given | Then | Mutation that turns it red |
  |---|---|---|---|
  | `testFlipBumpsTargetOnce` | `isLinked()`; then `c0 = targetModificationTracker.modificationCount`; `setValue(!isLinked(), testRootDisposable)` | `isLinked()` twice; the count is `c0 + 1` | no `engineChanged` call: `c0`; bumping on every call: `c0 + 2` |
  | `testFlipRestartsDaemon` | `calls = mutableListOf<Pair<Project, String>>()`; `LuaTypeEngineSwitch.restartDaemon` set to `{ p, r -> calls += p to r }`, restored in `finally`; control: `isLinked()` with no change, then `PlatformTestUtil.dispatchAllEventsInIdeEventQueue()`, and `calls` is empty | after `setValue(!isLinked(), testRootDisposable)` and `isLinked()`, `calls` is still empty; after `dispatchAllEventsInIdeEventQueue()`, `calls == listOf(project to REASON)` | no scheduled restart: `calls` empty after the dispatch; calling `restartDaemon` inside `isLinked()` rather than through `invokeLater`: non-empty before the dispatch; restarting on every call: the control is non-empty |
  | `testRunEngineMatchesProperty` (DR-15) | — | `isLinked() == (System.getProperty(KEY) == "true")` | (DR-15) a run under `-PlinkedEngine` whose registry ignores the property |

  The rendering (`LuaLinkRenderingTest`, a `LuaRelinkTestCase`; `m.lua` is added, `key = Module(idOf(m))`,
  `runReadAction { service.export(m) }` stores its watch, and `w = requireNotNull(service.watches()[key]).bumpedAt`):

  | Test | Given | Then | Mutation that turns it red |
  |---|---|---|---|
  | `testSelfEditBumpsWatch` | `m.lua` = `local M = {}` / `function M:run(a) end` / `return M`; `refreshEdit(m, …)` with `M:run` changed to `M.run` | the export renders `{T0{run={F1(a:,)->I[]};}B[]}` (it rendered `{T0{run={F1S(a:,)->I[]};}B[]}`), and the watch's `bumpedAt` is the edit's generation, above `w` | no `S`: both renderings equal and `bumpedAt == w` (the executed baseline) |
  | `testGenericRenameBumpsWatch` | `m.lua` = `local M = {}` / `---@generic T` / `---@param x T` / `---@return T` / `function M.id(x) return x end` / `return M`; `refreshEdit` renaming `T` to `U` in all three tags | the watch's `bumpedAt` is the edit's generation, above `w`; the export's rendering holds `G[U]` | no `G[…]`: `bumpedAt == w` (the executed baseline) |

  The TYPE-25-04 relink tests compare a relinked rendering with a fresh link's, both under the new rendering; the
  executed run above found them green, and Phase 2's gate runs them again.

  The converter (`LuaLinkedTypeConverterTest`, a `LuaLinkedTestCase`; each door is called in a read action):

  | Test | Given | Then | Mutation that turns it red |
  |---|---|---|---|
  | `testStringExport` | `p.lua` = `return "s"`; `moduleType("p", ctx)` | `LuaPrimitiveType.STRING` | `Prim` mapped to `UNKNOWN` |
  | `testTableExportMembers` | `t.lua` = `return { a = "s", f = function(x) return x end }` | a `LuaTableLiteralType`; member `a` is `STRING`; member `f` is a `LuaFunctionType` with one parameter `x` | converting a table without its fields: no member `a` |
  | `testArrayExport` | `r.lua` = `return { "a", "b" }` | a `LuaArrayType` whose `elementType` is `STRING` | dropping the array branch: a `LuaTableLiteralType` |
  | `testBaseMembersMerged` | `o.lua` = `local M = { hit = 1 }` / `local o = setmetatable({ own = "s" }, { __index = M })` / `return o` | a `LuaTableLiteralType`; `own` is `STRING` and `hit` is `NUMBER` | no base merge: `resolveMember("hit")` is null |
  | `testNamedTableIsClass` | `k.lua` = `---@class K` / `local K = {}` / `K.v = 1` / `return K` | a `LuaClassType` named `K` whose `superTypes` is one `LuaTypeReference` named `K`; `resolveMember("v")` is non-null | dropping the named branch: a `LuaTableLiteralType` |
  | `testSeveralNamesUnion` | `x.lua` = `---@class A` / `local A = {}` / `---@class B` / `local B = {}` / `local base = A` / `if math.random() > 0.5 then base = B end` / `return base:extend()` | a `LuaUnionType` of two `LuaClassType`s named `A` and `B`, in that order | converting only the first name: a single `LuaClassType` `A` |
  | `testClassArgsParameterized` | `b.lua` = `---@class Box<T>` / `---@field value T` / `local Box = {}` / `return Box`; `u.lua` = `---@type Box<string>` / `local x` / `return x` | `moduleType("u")` is a `LuaParameterizedType` over `LuaTypeReference("Box")` with arguments `[STRING]`, and `requireNotNull(resolveMember("value")).type` is `STRING` | `Class(n, args)` as the bare reference: not parameterized; `toClassType` ignoring `generics.fields`: `value` is `UNKNOWN` |
  | `testAliasTarget` | `a.lua` = `---@alias Id string`; `classType("Id")` | a `LuaAliasType` named `Id` whose `targetType` is `STRING` | ignoring `shape.alias`: a memberless `LuaClassType` |
  | `testAliasAddedToOwner` | `x.lua` = `---@class K` / `local K = {}` / `return K`; `classType("K")`; `w = linked.watchOf(Class("K"))`; `refreshEdit(x, …)` prepending `---@alias K string` and a blank line; `linked.refresh()` | `watchOf(Class("K")).bumpedAt > w.bumpedAt`, and `classType("K")` is a `LuaAliasType` | recording ALIAS only for the owners that hold the alias: the watch is not bumped, and the old `LuaClassType` is the answer |
  | `testShapeInClassWatch` | `s.lua` = `---@class S : P` / `local S = {}`, `p.lua` = `---@class P` / `local P = {}`, `q.lua` = `---@class Q` / `local Q = {}`; `classType("S")`; `w = linked.watchOf(Class("S"))` | `superTypes` names `[P]`; after `refreshEdit` of `: P` to `: Q` and `linked.refresh()`, `watchOf(Class("S")).bumpedAt > w.bumpedAt` | `classRendering` without the shape: the watch is not bumped |
  | `testGenericFunction` | `g.lua` = `---@generic T` / `---@param x T` / `---@return T` / `local function id(x) return x end` / `return { id = id }` | member `id` is a `LuaFunctionType`; its parameter `x` and its `returnType` are `LuaGenericType` named `T` with `capture` false; `typeParameters` names `[T]` | evaluating a generic term like any other: `UNKNOWN` |
  | `testCaptureParameter` | `c.lua` = `---@generic T` / ``---@param name `T` `` / `---@return T` / `local function make(name) end` / `return { make = make }` | member `make`'s parameter `name` is a `LuaGenericType` named `T` with `capture` true | `capture = term is Capture` replaced by `false` |
  | `testMethodTemplate` | `t.lua` = `---@class T` / `local T = {}` / `---@generic V` / `---@param v V` / `---@return V` / `function T:keep(v) return v end` / `return T`; `classType("T")` | `genericMethod("keep")` is non-null, with `typeParameters` naming `[V]` | `methodTemplates` left empty: null; no `declaredSignature` from `bindParams`: null (executed, above) |
  | `testReturnSlots` | `f.lua` = `local function none() end` / `local function inferred() return "s" end` / `---@return number` / `local function declared() return "s" end` / `return { none = none, inferred = inferred, declared = declared }` | the members' `returnType`s are `VOID`, `STRING` and `NUMBER` | ignoring `inferredReturns`: `inferred` is `VOID`; ignoring `declaredReturns`: `declared` is `STRING`; `UNKNOWN` in place of `VOID`: `none` is `UNKNOWN` |
  | `testCyclicTable` | `c.lua` = `local t = {}` / `t.self = t` / `return t` | member `self`'s type is the export instance (`assertSame`) | filling fields before registering the placeholder: `StackOverflowError` |
  | `testFunctionMemberSource` (Gap 2.2) | `m.lua` = `local M = {}` / `function M.run() end` / `M.n = 1` / `return M` | `run`'s `sourceElement` is the `LuaFuncDecl` of `function M.run()`; `n`'s is null | no location lookup: null; the leaf at the offset without the `LuaFuncDecl` parent: not a `LuaFuncDecl` |
  | `testDumbDoorRecordsNothing` | `DumbModeTestUtils.runInDumbModeSynchronously(project) { … }` around `LuaTypeSourceRecorder.recording { globalType("g", ctx) }` in a read action | the answer is null and the frame's `linkKeys` is empty | reporting before the dumb check: `linkKeys` holds `Global("g")` |
  | `testAtomsDistinctTypes` | `conv = LuaLinkedTypeConverter(linked.publishedReader(), ctx)` in a read action; `conv.toLuaType(LuaLinkValue.of(listOf(LuaLinkAtom.Prim("number"), LuaLinkAtom.Prim("string"))))` | a `LuaUnionType` whose `types` are `[NUMBER, STRING]` in that order | the first atom only: `NUMBER` |
  | `testAtomsSameTypeDeduped` | as above, over `LuaLinkValue.of(listOf(LuaLinkAtom.Unknown("a"), LuaLinkAtom.Unknown("b")))` | `LuaPrimitiveType.UNKNOWN`, not a `LuaUnionType` | choosing the union by atom count: a `LuaUnionType` of one member |
  | `testBareClassAtomIsReference` | as above, over `LuaLinkValue.of(LuaLinkAtom.Class("K", emptyList()))` | a `LuaTypeReference` named `K` | converting through `classType`: a `LuaClassType` |
  | `testUnknownAtom` | as above, over `LuaLinkValue.of(LuaLinkAtom.Unknown("x"))` | `LuaPrimitiveType.UNKNOWN` | `Unknown` mapped to `ANY`: `ANY` |
  | `testUnionTermKeepsGeneric` | `o.lua` = `---@generic T` / `---@param x T\|nil` / `---@return T` / `local function opt(x) return x end` / `return { opt = opt }` | member `opt`'s parameter `x` is a `LuaUnionType` holding a `LuaGenericType` named `T` and `NIL` | no `Union` branch in `termType`: `x` holds `UNKNOWN`, not `T` |

  **Phase 2 gate:** `builder-run libvirt "test --rerun --no-build-cache --tests 'net.internetisalie.lunar.type.*'"`,
  0 failures, so the TYPE-25-04 relink and fuzzer tests hold under the new rendering.

  **Phase 2 result: passed.** `LuaSummarizerTest`, `LuaLinkRenderingTest`, `LuaTypeEngineSwitchTest` and
  `LuaLinkedTypeConverterTest` are green, and each row's mutation turned its test red. Three fixtures differ from the
  tables, one row's mutation needs Phase 5, and one test dispatches the event queue first:
  - `testClassArgsParameterized`: the summary reads `string` in `Box<string>` as `ClassRef("string")`, so the export
    links as `{C:Box<{C:string}>}` and its argument converts to a `LuaTypeReference` named `string`; the test checks
    the argument's and `value`'s type names. Its second mutation, `toClassType` ignoring `generics.fields`, stays
    green through `value`, which resolves through `resolveType` and so reaches `classType` only in Phase 3; the test
    also asserts that `classType("Box")`'s member `value` is a `LuaGenericType` named `T`, which the mutation turns
    red (a `LuaPrimitiveType` where the `LuaGenericType` is expected).
  - `testShapeInClassWatch`: with `classRendering` writing no shape the watch is still bumped, because the edit to
    `: Q` drops the state (`OWNER_OUTSIDE`: `q.lua` was never linked), and a drop bumps every watch. The test calls
    `classType("Q")` before reading `w`, which keeps the state; the mutation then leaves the watch unbumped.
  - `testBareClassAtomIsReference`: with no file owning `K`, converting through `classType` stays green, because the
    door answers null. The test adds `k.lua` = `---@class K` / `local K = {}`, and the mutation then gives a
    `LuaClassType`.
  - `testRunEngineMatchesProperty` (DR-15) passes in the plain run; its mutation needs Phase 5's `-PlinkedEngine`.
  - `testFlipRestartsDaemon` dispatches the event queue after its first `isLinked()`, before replacing
    `restartDaemon`: a flip left by an earlier test's registry restore schedules a restart that reads the seam
    when it runs.

**Phase 3: the doors and the linked snapshot.** [Must]
- `LuaTypeManagerImpl`, each branch taken only when `LuaTypeEngineSwitch.isLinked()`, before any cache or
  recorder:
  - `resolveModule` (`LuaTypeManagerImpl.kt:186`): `return LuaLinkedTypes.moduleType(moduleName, context)`.
  - `resolveGlobal` (`:220`): `return LuaLinkedTypes.globalType(name, context)`.
  - `resolveType` (`:147`), after its `PRIMITIVES` line: `return linkedType(name, context)`. New
    `private fun linkedType(name: String, context: PsiElement): LuaType?`: when `'<' in name`,
    `resolveParameterized(name, context)` (`:402`), whose head comes back through `resolveType`; else
    `LuaLinkedTypes.classType(name, context)`. It takes no `resolvingTypes` guard and resolves no base: bases are
    cut before conversion (design §3.7, Cycle cut), and design §3.8 states why this cannot deadlock.
- `LuaTypesSnapshot.forFile` (`LuaTypes.kt:332`): after the in-progress check, `if (LuaTypeEngineSwitch.isLinked())
  LuaLinkService.getInstance(psiFile.project).refresh()`; the provider becomes `{ engineResult(psiFile) }`. New
  `private fun engineResult(psiFile: PsiFile): CachedValueProvider.Result<LuaTypes>`: `linked = isLinked()`;
  `result = if (linked) LuaLinkedSnapshots.result(psiFile) else recursiveResult(psiFile)`; when `isLinked() !=
  linked`, `CachedValueProvider.Result.create(result.value, ModificationTracker.EVER_CHANGED)`, else `result`.
  `private fun recursiveResult(psiFile: PsiFile)` is today's lambda body, unchanged. The re-check keeps a
  snapshot built under one value from being stored as current under the other: `CachedValueBase` stamps the
  dependencies after computing (`CachedValueBase.java:50-52`), after any bump made during the build. Both engines
  share `LuaTypesVisitor.KEY` (design §3.7, Snapshot dependencies).
- `LuaLinkedSnapshots.kt` (package `…lang.psi.types`): `internal object LuaLinkedSnapshots`:
  - `fun result(psiFile: PsiFile): CachedValueProvider.Result<LuaTypes>`: `generation = service.refresh()`;
    `(types, frame) = LuaTypeSourceRecorder.recordingFor(psiFile) { LuaTypesVisitor.buildSnapshot(psiFile) }`;
    `LuaTypeSourceRecorder.snapshotFrames[types] = frame`;
    `CachedValueProvider.Result.create(types, *dependenciesFor(psiFile, frame.linkKeys.toSet(), generation))`.
  - `internal fun dependenciesFor(psiFile: PsiFile, keys: Set<LuaExportKey>, generation: Long): Array<Any>` =
    `arrayOf(psiFile, service.readTracker(keys, generation), LuaProjectSettings.getInstance(psiFile.project).state.targetModificationTracker)`.

  In `LuaLinkedDoorsTest`, `resolveType` and `resolveGlobal` are `LuaTypeManager.getInstance(project)`'s, called in a
  read action, and a local's type is read as `n` is.

  | Test (`LuaLinkedDoorsTest`, a `LuaLinkedTestCase`) | Given | Then | Mutation that turns it red |
  |---|---|---|---|
  | `testCyclicHierarchyTerminates` | `a.lua` = `---@class A : B` / `---@field a integer` / `local A = {}`; `b.lua` = `---@class B : A` / `---@field b integer` / `local B = {}`; `t = requireNotNull(resolveType("A", ctx)) as LuaClassType`, `u` the same for `"B"`; then `linked.resetForTest()` and the same two reads with `B` first | `t.getMembers().keys == setOf("a", "b")`, `t.resolveMember("zz")` is null, `t.isAssignableTo(LuaPrimitiveType.STRING)` is false; `t.superTypes` names `[B]`, `u.superTypes` is empty, `u.getMembers().keys == setOf("a", "b")` (design §3.7, Cycle cut: members are not cut), `t.isAssignableTo(u)` is true and `u.isAssignableTo(t)` is false, in both orders | no cut: `StackOverflowError` (executed with no cut and no forced bases, above); dropping by first-converted order rather than by name: the `B`-first round cuts `A → B` instead |
  | `testConcurrentCycleResolution` | the same two files; 50 rounds, each `linked.resetForTest()`, then a `CountDownLatch(1)` released after two `AppExecutorUtil.getAppExecutorService()` tasks are submitted, one running `runReadAction { (resolveType("A", ctx) as LuaClassType).getMembers() }` after `await()`, the other the same for `"B"` | each round, both futures' `get(10, TimeUnit.SECONDS)` return, with `A`'s keys `{a, b}` and superTypes `[B]`, and `B`'s keys `{a, b}` and no superTypes | the guard-in-lazy variant (a `resolvingTypes` guard with forced base resolution, no cut): a `TimeoutException` from a deadlock, where each thread holds one reference of the pair and waits on the other's, or a `StackOverflowError` |

  `testConcurrentCycleResolution` cannot force the interleaving deterministically: that would need a hook inside
  `LuaTypeReference`'s lazy. So the test is a repeated run, released together by the latch, with a timeout. Its
  mutation goes red only when an interleaving deadlocks, so it is evidence, not proof; design §3.8's argument is
  the proof.

  | `testSameInstanceWithinState` | `testSelfReturningGlobalTerminates`'s `lib.lua`; in one read action, `resolveGlobal("Builder", ctx)` twice and `resolveType("Builder", ctx)` twice | `assertSame` for each pair (executed, above) | no conversion cache: `assertNotSame` (executed, above) |
  | `testSelfReturningGlobalTerminates` | `lib.lua` = `local _ = 0` / `---@class Builder` / `Builder = {}` / `function Builder:m() return self end` (an assignment that is a file's first statement hosts no comment, design §3.2's assignment row, so the class needs a line before it); `use.lua` = `local b = Builder` / `local r = b:m():m()` | `LuaGraphType.materialize(requireNotNull(resolveGlobal("Builder", ctx)), ctx)` returns; `r` is `Builder` (executed, above) | no conversion cache: `StackOverflowError` from both (executed, above) |
  | `testEditedClassReconverted` | `k.lua` = `---@class K` / `local K = {}` / `K.a = 1` / `return K`; `t1 = resolveType("K", ctx)`; `refreshEdit(k, …)` appending `K.b = 2`, with no `refresh()` call | `resolveType("K", ctx)` is not `t1`, and resolves member `b` to `NUMBER` | a hit served before `converted`'s `refresh()`: `t1`, with no `b` |
  | `testMemoizedReferenceReplaysKey` | `s.lua` = `---@class S : P` / `local S = {}`, `p.lua` = `---@class P` / `local P = {}`; `ref = (requireNotNull(resolveType("S", ctx)) as LuaClassType).superTypes.single() as LuaTypeReference`, all in read actions; `ref.resolved` once outside any frame | `LuaTypeSourceRecorder.recording { ref.resolved }`'s frame has `Class("P")` in `linkKeys` | keys kept in a thread-local set beside the source frames: the frame is empty, because `ref` is memoized |
  | `testDeclaredSignatureParity` | `lib.lua` = `---@class L` / `local L = {}` / `---@param a number` / `---@param b number` / `function L.f(a, b) end` / `return L`; `use.lua` = `local L = require("lib")` / `L.f(1)` / `L.f("x", 2)` / `L.f(1, 2, 3)`; with the switch set off, `f0 = resolveType("L", ctx)`'s member `f` as a `LuaFunctionType`; switch back on, `f1` the same | `f0` and `f1` agree on `declaredSignature` (true) and on their parameters' names and type names (`a:number`, `b:number`); `use.lua`'s `getErrors()` holds `string is not assignable to number` as `ERROR` and both arity messages as `WARNING` (executed, above) | the summarizer rule removed: `f1.declaredSignature` false, and the three messages are `HYPOTHESIS` (executed, above) |

  These tests are DR-16, run before Phase 4 starts:

  | Test (`LuaLinkedSnapshotTest`) | Given | Then | Mutation that turns it red |
  |---|---|---|---|
  | `testNoNestedBuild` (case 11) | case 5's files; `LuaSnapshotBuildMeter.sink` collects each `BuildRecord`; read `c.lua` | the records are one, `c.lua` at depth 0; `n` is `STRING` | `resolveModule` without its linked branch: a `d.lua` record at depth 1 |
  | `testBodyEditKeepsSnapshot` (case 12) | case 5's files; read `c.lua`; `refreshEdit(d, …)` inserting `local _ = 0;` at the start of `helper`'s body; read again | `assertSame` | adding `LuaSourceChangeTracker.getInstance(project).trackerFor(…)` of `d.lua`, or `PsiModificationTracker.MODIFICATION_COUNT`, to `dependenciesFor`: a new instance |
  | `testExportEditRebuilds` (case 13) | as above, the edit `name = "s"` to `name = 1` | `assertNotSame`; `n` is `NUMBER` | `dependenciesFor` without the read tracker: the old instance, `STRING` |
  | `testFlipRebuilds` (case 14) | case 5's files; `setValue(false, testRootDisposable)`; read; `setValue(true, testRootDisposable)`; read | `assertNotSame`; the second `n` is `STRING` | `isLinked` without `engineChanged`: the first instance |
  | `testFlipDuringBuild` | case 5's files; a sink that, on its first record only, calls `setValue(false, testRootDisposable)` and then `isLinked()` (another reader's bump, landing inside the build); read `c.lua`; clear the sink and install a collecting one; read again | `assertNotSame`, and the second read's records hold `d.lua` at depth 1 (the recursive engine built it) | `engineResult` without its re-check: the first instance, and no record |
  | `testClassChangeAfterBuild` (Gap 2.4) | `k.lua` = `---@class K` / `local K = {}` / `return K`; `x.lua` = `---@class K` / `local X = {}` / `X.w = true`; `r.lua` = `local k = require("k")` / `local z = k.z`; read `r.lua` | after `refreshEdit(x, …)` appending `X.z = 1`: a new instance, and `z` is `NUMBER` (it was `UNKNOWN`) | the door not reporting its key: the old instance, `UNKNOWN` |

  **DR-16 fail actions:** `testBodyEditKeepsSnapshot` red → print each dependency's count before and after the edit
  (`CachedValueBase` reads them through `ModificationTracker.getModificationCount`); if the read tracker moved
  without a bump, design §3.5's tracker count is revisited and the story stops before Phase 4.
  `testExportEditRebuilds` or `testClassChangeAfterBuild` red with the mutation absent → the watch was not bumped
  or the -1 was not taken as stale: design §3.5 Watches or the read tracker is revisited, and the story stops
  before Phase 4.

  **Phase 3 result: passed; DR-16 passed.** `LuaLinkedDoorsTest` (7) and `LuaLinkedSnapshotTest` (6) are green,
  and each row's mutation turned its test red:
  - `testCyclicHierarchyTerminates`: no cut gave `StackOverflowError`. Cutting by shape order rather than by
    name gave `A`'s bases `[]` in the `B`-first round.
  - The first run found `B`'s members to be `{a, b}`, not `{b}`. The linker's class members already hold
    inherited members (risks-and-gaps Gap 2.12). Design §3.7's Cycle cut now states that the cut acts on
    `superTypes` only. Both rows assert `B`'s members `{a, b}`, the bases `[B]` and `[]`, and the assignability
    in one direction only.
  - `testConcurrentCycleResolution`: the guard-in-lazy mutation, which drops the cut, was red in 3 of 3 runs.
    Each time the cause was round 0's assertion on `B`'s bases, at `LuaLinkedDoorsTest.kt:90`. There was no timeout and no overflow.
    To test the deadlock itself, the mutation was run 3 more times with the test's assertions replaced by a
    print. All 150 rounds returned in time (values transcribed from the printed output, which the kept logs do not
    hold), with `A` and `B` each `{a, b}` and bases `[B]` and `[A]`. No
    deadlock or overflow was seen, so the race stays argued by design §3.8, not shown. The guard-in-lazy
    variant with the cut kept was not run. With the cut, no base reference points back to its holder.
  - `testSameInstanceWithinState` and `testSelfReturningGlobalTerminates`: with no conversion cache,
    `expected same` and `StackOverflowError`.
  - `testEditedClassReconverted`: a hit served before `refresh()` returned `t1`.
  - `testMemoizedReferenceReplaysKey`: when `absorb`, `absorbCovered` and `isEmpty` ignore `linkKeys`, the
    frame's `linkKeys` is `[]`.
  - `testDeclaredSignatureParity`: with the summarizer rule removed, `f1.declaredSignature` is false.
  - `LuaLinkedSnapshotTest`, in table order:
    - `resolveModule` with no linked branch added a `d.lua` record at depth 1.
    - Adding `PsiModificationTracker` to `dependenciesFor` gave a new instance.
    - Dropping the read tracker kept the old instance.
    - `isLinked` without `engineChanged` kept the first instance.
    - `engineResult` with no re-check kept the first instance.
    - A door that reports no key kept the old instance.
  - `LuaCatsDocumentationRendererSectionsTest.testCyclicInheritanceTerminates` passes with the switch on (set
    in the test for one run, with `isLinked()` checked). The renderer calls no type door, so the no-cut
    mutation leaves it green. It shows termination only, not the linked branch.
  - With the switch off, `net.internetisalie.lunar.type.*` passes: 333 tests, which are Phase 2's 320 and
    these 13.

**Phase 4: consumers' cross-file reads.** [Must] A declaration in the file the consumer serves stays on `forFile`.
- `LuaExpectedCallbackResolver.functionTypeOf` (`LuaExpectedCallbackResolver.kt:92`):
  `LuaCrossFileTypes.valueTypeOf(decl, call.containingFile)?.let(::extractFunctionType)`.
- `LuaParameterInlayHintsProvider.resolveMethodCall` (`:113`, read at `:130`) and `resolveStandardCall` (`:134`,
  read at `:149`): `LuaCrossFileTypes.valueTypeOf(decl, callee.containingFile)?.let(::extractFunctionType)`.
- `LuaMethodChainInlayHintProvider.inferredReturnNames` (`:226`) gains `file: LuaFile` (call site `:158`); when
  `LuaTypeEngineSwitch.isLinked() && funcDecl.containingFile != file`, its names are
  `(LuaCrossFileTypes.valueTypeOf(funcDecl, file) as? LuaFunctionType)?.returnType?.name`, as `emptyList()` when
  null or in `UNRESOLVED_NAMES`, else `listOf(name)`; slot 0 only (Gap 2.11). Otherwise today's graph read.
- `LuaMemberResolution.requiredModuleType` (`LuaMemberResolution.kt:169`): when linked, after
  `requiredModuleName`, `return LuaLinkedTypes.moduleType(moduleName, binding).takeIf(::isKnown)`; the
  under-construction guard is not needed, since nothing is built.

  | Test | Given | Then | Mutation that turns it red |
  |---|---|---|---|
  | `testValueTypeOfCrossFile` (`LuaLinkedConsumersTest`, a `LuaLinkedTestCase`, as are the next two) | `lib.lua` = `local function f(a) return a end` / `return f`; `use.lua` = `return 1`; sink installed | `valueTypeOf(<f's LuaLocalFuncDecl>, use)` is a `LuaFunctionType`; no record | the linked branch removed: a `lib.lua` record |
  | `testCallbackCrossFile` | `lib.lua` = `lib = {}` / `---@param cb fun(n: number)` / `function lib.each(cb) end`; `use.lua` = `local lib = require(modname)` / `lib.each(function(x) end)` (the executed reaching fixture); sink installed; read `use.lua` | `x` is `NUMBER`; the only record is `use.lua` | `functionTypeOf` reading `forFile(declFile)`: a `lib.lua` record at depth 1 |
  | `testRequiredModuleMember` | `lib.lua` = `local M = {}` / `function M.run() end` / `return M`; `use.lua` = `local m = require("lib")` / `m.run()`; sink installed | `LuaMemberResolution.typedTargets(<run in use.lua>)` is `[lib.lua's LuaFuncDecl]`; no `lib.lua` record | `requiredModuleType` reading `forFile(module)`: a `lib.lua` record |
  | `testChainInferredCrossFile` (`LuaLinkedChainHintTest`, a `LuaInlayHintsTestCase` whose `setUp` isolates the chain provider as `LuaMethodChainInlayHintsTest.setUp` does, sets the switch on and calls `resetForTest()`) | `lib.lua` = `---@class Builder` / `---@field setName any` / `local Builder = {}` / `function Builder:setName(n) return self end` / `function Builder:setAge(a) return self end` / `return Builder` (the executed reaching fixture); sink installed; `doLuaTestProvider("test.lua", …, LuaMethodChainInlayHintProvider())` over `local B = require("lib")` / `local b = B` / `b:setName("x")` / `    :setName("y")` / `    :setAge(3)` | the dump has `:setName("y")/*<# : Builder #>*/` and `:setAge(3)/*<# : Builder #>*/`; no `lib.lua` record | `inferredReturnNames` reading `forFile(declFile)` under the switch: a `lib.lua` record |
  | `testChainInferredCrossFileSwitchOff` (control, same class) | the same, with the switch set off | the same dump | — (it fixes the expected dump: if it differs, both rows take this row's actual dump) |

  Each mutation is the evidence that its fixture still reaches its site under the switch. A row whose mutation
  stays green is a fixture that no longer reaches it; the implementer stops and reports it rather than changing
  the assertion.

  `LuaParameterInlayHintsProvider`'s two sites have no reaching fixture under the switch (executed with the switch
  on, above). Their
  change is the one-line call of `LuaCrossFileTypes.valueTypeOf`, whose rule `testValueTypeOfCrossFile` covers.

  **Phase 4 result: passed, with the control's dump differing from the table.** `LuaLinkedConsumersTest` (3) and
  `LuaLinkedChainHintTest` (2) are green, and each row's mutation turned its test red:
  - `testValueTypeOfCrossFile`: with `valueTypeOf`'s linked branch removed, the records were `[(lib.lua, 0)]`.
    The same mutation also turned `testCallbackCrossFile` and `testChainInferredCrossFile` red.
  - `testCallbackCrossFile`: with `functionTypeOf` reading `forFile(declFile)`, the files were
    `[lib.lua, use.lua]`. The test asserts files, not depths, so the log does not hold the `lib.lua` record's depth.
  - `testRequiredModuleMember`: with `requiredModuleType` reading `forFile(module)`, the records were
    `[(lib.lua, 0)]`.
  - `testChainInferredCrossFile`: with `inferredReturnNames` reading `forFile(declFile)` under the switch, the dump
    lost both hints, which fails the test before its record check. A run printing the records in a `finally`
    showed `[(test.lua, 0), (lib.lua, 0)]` for this test, attributed by the order of the test report's cases.
  - `testChainInferredCrossFileSwitchOff`: the switch-off dump has no hints. A probe printed the recursive engine's
    inferred return for `function Builder:setName` as `[{  } | Builder]`, which names no class, so no later step
    is hinted; the linked engine answers `[Builder]`. The table's rule, that both rows take the control's dump,
    would assert that the linked engine also shows no hints, so the control asserts its own dump: the
    table's dump with its hints removed. With the four consumer files at this phase's base commit, the control
    is green, so its dump is the answer from before this phase.
  - `LuaLinkedChainHintTest` turns its type and parameter hints back on in `tearDown`. `LuaInlayHintsTestCase`
    restores only settings that held a value at its `setUp`. Without that, the first gate run had
    `LuaColonCallInlayHintsTest`'s two tests find no inlays at all, after this class had run earlier in the
    same JVM.

**Phase 5: the sweep under the switch and the gates.** [Must]
- `build.gradle.kts`, in the `test` task (`:359`): in the `withSnapshotSweep` block (`:456`),
  `systemProperty("lunar.snapshotCost.linkedEngine", project.hasProperty("linkedEngine").toString())` and
  `systemProperty("lunar.snapshotCost.noSources", project.hasProperty("linkedNoSources").toString())`; outside it,
  beside `noSettle` (`:511`), `if (project.hasProperty("linkedEngine")) systemProperty("lunar.types.linkedEngine",
  "true")` (DR-15).
- `LuaSnapshotCostSweepTest.setUp`: when `lunar.snapshotCost.linkedEngine` is `true`,
  `Registry.get(LuaTypeEngineSwitch.KEY).setValue(true, testRootDisposable)`; when `lunar.snapshotCost.noSources`
  is `true`, `LuaLinkedTypeConverter.locateSources = false`, restored in `tearDown`. `testZzVerdict` writes
  `engine linked` or `engine recursive` (from `isLinked()`) as `verdict.txt`'s first line and prints it.
- `tooling/corpus/digest_agreement.py` (new): `digest_agreement.py <off.jsonl> <on.jsonl>` pairs rows by
  `(member, file)` where both `coldStatus` are `ok`, prints `compared=<n> equal=<e> share=<e/n>` to four places,
  then `differs <member> <file>` for each pair whose `digest` differs, sorted, then `sample <member> <file>` for
  each of `random.Random(25).sample(differs, min(10, len(differs)))` over that sorted list. Python's generator is
  enough here: the sample feeds a trace, not an estimate shared with DR-11, and the sorted population and seed are
  in the output; DR-11's samples stay on `java.util.Random(25)` (design §4.2). `test_digest_agreement.py` beside it
  (`unittest`) feeds two in-memory files: member `m1` with `init.lua` equal and `a.lua` differing, member `m2` with
  `init.lua` equal, and `b.lua` whose on-side `coldStatus` is `exception:x`; it expects `compared=3 equal=2
  share=0.6667`, one line `differs m1 a.lua`, and one `sample m1 a.lua`. Mutations: dropping the `ok` filter
  gives `compared=4`; pairing by `file` alone gives one `init.lua` pair, `compared=2`.
- Evidence goes to `~/.cache/claude-scratch/type-25-05/evidence/`; each sweep's `build/snapshot-cost/` is copied
  from `builder:/home/builder/lunar/build/snapshot-cost/` into the subfolder its gate names.

Gates, all at the story's head. The corpus is fetched first (`tooling/corpus/fetch-corpus.py --manifest
tooling/corpus/type-corpus.json`).
- **Switch off: nothing changes** (blocking). `builder-run libvirt "test --rerun --no-build-cache"` and
  `builder-run libvirt "test -PwithCorpus --rerun --no-build-cache"`: each 0 failures, so every committed corpus
  baseline holds (`BaselineRatchetTest`, `LuaCorpusSweepTest`); `tooling/gce-builder/gce-builder.sh run
  ktlintCheck` green; and `cd tooling/corpus && python3 -m unittest test_digest_agreement` passes.
- **Off sweep** (no bar of its own): `builder-run libvirt "test -PwithSnapshotSweep --rerun --no-build-cache --tests
  '*SnapshotCostSweep*'"` → `off/`. It is the agreement measure's base.
- **On sweep, the v0.21.23 verdict** (recorded): `builder-run libvirt "test -PwithSnapshotSweep -PlinkedEngine
  --rerun --no-build-cache --tests '*SnapshotCostSweep*'"` → `on/`. Blocking: `verdict.txt` starts `engine
  linked`, and no row of `sweep.jsonl` has a `coldStatus` or `editStatus` starting `exception:`. Recorded in the PR
  body: `verdict.txt`'s p99 cold, p99 edit, misses, checks and release lines, and `ranked.tsv`'s header and first
  20 rows. `release READY` meets TYPE-25-R-12 early. `release HOLD`, or a failing `testZzVerdict` check, is
  reported with those deciding numbers and every named miss with its item, and **does not block the merge**: the
  switch defaults off, and TYPE-25-06 owns R-12.
- **No nested builds on the corpus** (DR-17, blocking): in `on/sweep.jsonl`, every row has `topDep` and `editTopDep`
  empty, the sweep's mark for a pass with no build at depth 1 or more (`LuaSnapshotCostSweepTest.kt:415-417`).
- **Source-location cost** (DR-19): `builder-run libvirt "test -PwithSnapshotSweep -PlinkedEngine -PlinkedNoSources
  --rerun --no-build-cache --tests '*SnapshotCostSweep*'"` → `on-nosources/`, compared with `on/`.
- **Correctness with the switch on: findings agreement** (measured, with a trace that always runs). `python3
  tooling/corpus/digest_agreement.py <evidence>/off/sweep.jsonl <evidence>/on/sweep.jsonl > <evidence>/agreement.txt`
  is design §4.2's Findings measure over the whole type corpus; its share is recorded in the PR body. Each
  `sample` file is traced: both engines' findings for it are listed, and each difference is followed to the
  door, conversion rule or recursive-engine read that produced it, citing source lines. A difference is
  **expected** when the trace ends at a limit Gap 2.11 names, or at a recursive-engine answer that is wrong under
  Lua semantics; it is recorded in Gap 2.11 under its limit. Any other difference is a **linked-engine defect**:
  it is filed as a BUG, and TYPE-25-06 is not planned while it is open. The traces go in `<evidence>/traces.md`
  and their outcome in the PR body. Neither outcome blocks the merge.
- **Switch-on unit suite** (DR-15): `builder-run libvirt "test -PlinkedEngine --rerun --no-build-cache"`. Blocking:
  `testRunEngineMatchesProperty`, every class in `net.internetisalie.lunar.type.link`, and
  `LuaCatsDocumentationRendererSectionsTest.testCyclicInheritanceTerminates` pass.
  - `LuaLinkedSnapshotTest.testFlipRebuilds` and `testFlipDuringBuild` run only in the switch-off suite.
    `build.gradle.kts` excludes them when `linkedEngine` is set.
  - The reason: in that JVM the system property pins the switch on. `RegistryValue.setValue` drops a stored value
    equal to the bundle default `false` (`RegistryValue.kt:278-279`), and resolution then returns the property
    (`:208`), so a test cannot set the switch off there. Every other failing test is
  listed in `<evidence>/linked-suite-failures.txt` for TYPE-25-06, unclassified and non-blocking.
  `testRunEngineMatchesProperty` failing in either run is DR-15's fail, which blocks the merge.

**Exit.** Phases 1 to 4's tests and every existing test green with the switch off; the blocking bars above met;
the on-sweep verdict, DR-17 and DR-19 results, the agreement share and the trace outcomes recorded in the PR body
and in their DR rows.

  **Phase 5 result: every blocking bar passes: the switch-off bars, the on sweep's, DR-17's and the switch-on
  suite's.** The gates ran on the libvirt builder at the story's head, before the flip-test exclusion was added.
  That exclusion applies only when `linkedEngine` is set, so the switch-off results stand.
  `digest_agreement.py`'s two mutations turned `test_digest_agreement` red: dropping the `ok` filter gave
  `compared=4 equal=3 share=0.7500`, and pairing by `file` alone gave `compared=2 equal=1 share=0.5000`.
  - **Corpus fetch:** exit 0, every member already at its pin.
  - **Switch off:**
    - `test --rerun --no-build-cache`, run through `unit_gate.sh suite`: `class=green`, 4192 tests, 4188 passed,
      0 failed, 4 skipped. Its CTRF record is stored against `56f799f9`, the code commit before the exclusion was amended in.
    - `test -PwithCorpus --rerun --no-build-cache`: `BUILD SUCCESSFUL`, 4201 tests, 0 failures.
    - `ktlintCheck`: `BUILD SUCCESSFUL`.
    - `python3 -m unittest test_digest_agreement`: 3 tests OK.
  - **Off sweep:** 2026 rows. `verdict.txt`: `engine recursive`, `p99 cold 482 ms: FAIL`, `p99 edit unmeasured:
    FAIL`, `misses 144: FAIL`, `checks 0: PASS`, `release HOLD`.
  - **On sweep:** 2026 rows; no `coldStatus` or `editStatus` starts `exception:`. One row is not `ok`:
    `fallo lua/fallo/init.lua`, cold `timeout` at 60233 ms (cold `ok` in 1448 ms in the off sweep).
    - `verdict.txt`: `engine linked`, `p99 cold 481 ms: FAIL`, `p99 edit 263 ms: FAIL`, `misses 70: FAIL`,
      `checks 0: PASS`, `release HOLD`.
    - `ranked.tsv`'s first rows: fallo's two rows (`timeout` and `not-run`, item BUG-96), then `cold-250` rows of
      3459 ms (`blinkcmp lua/blink-cmp.lua`) down to 608 ms, all `own build`.
  - **DR-17:** pass. No row of `on/sweep.jsonl` has a `topDep` or `editTopDep`, and every row's `builds` is 1. In
    the off sweep, 356 rows have one.
  - **DR-19:**
    - `-PlinkedNoSources` gives `p99 cold 431 ms`, `p99 edit 258 ms`, `misses 77`, and the same 2025 digests as
      the on sweep.
    - Against the on sweep, cold p99 is 50 ms higher, edit p99 5 ms higher, and misses 7 fewer.
    - The cold p99 is outside the 10 ms bar, so DR-19 fails on one run each. That does not block the merge.
  - **Findings agreement:** `compared=2025 equal=1266 share=0.6252`, so 759 files differ.
    - The 10 sampled files were each read alone under both engines by a throwaway probe whose digests equal the
      sweep's, and traced to source lines.
    - Expected differences: five samples have findings that end at Gap 2.11's no-optional-parameter limit, and five
      at a recursive-engine answer that is wrong (Gap 2.11, Measured).
    - Candidate linked-engine defects, for filing (TYPE-25-06 is not planned while they are open):
      - Seven samples have a function's `...` dropped by `LuaSummarizerStatements.bindParams`, so every vararg
        callee converts fixed-arity.
      - One sample has `return setmetatable(t, mt)` linking as the stub's `table` rather than `t`.
      - Two samples hold findings whose trace stops before a door.
    - The fallo timeout is a further candidate. Its stack samples are all in the root file's own graph fixed point,
      not in the linker.
  - **Switch-on suite (DR-15):** `test -PlinkedEngine --rerun --no-build-cache`: 4192 tests, 123 failed.
    - `testRunEngineMatchesProperty` passes in this run and in the switch-off run, so DR-15 passes.
    - `testCyclicInheritanceTerminates` passes.
    - In that full run, `net.internetisalie.lunar.type.link` passed 187 of 189. `LuaLinkedSnapshotTest.testFlipRebuilds`
      and `testFlipDuringBuild` failed with `expected not same`, because the property pins the switch on (the bar
      above).
    - A probe run under `-PlinkedEngine` printed `property=true before=true afterSetFalse=true isLinked=true`.
    - So the two tests are excluded from the switch-on run. With the exclusion, `test -PlinkedEngine --rerun
      --no-build-cache --tests 'net.internetisalie.lunar.type.link.*'` and `--tests '*testRunEngineMatchesProperty*'`
      have 0 failures, and neither flip test is in the report.
    - The other 121 failures of the full run are listed, unclassified, in the evidence's `linked-suite-failures.txt`.
  - Evidence: `~/.cache/claude-scratch/type-25-05/evidence/`, holding `off/`, `on/`, `on-nosources/`,
    `agreement.txt`, `traces.md` and `linked-suite-failures.txt`.

### TYPE-25-06: Cutover, with the parity gate and deletion
- **Scope:** the pre-gate fixes DR-20 names, the parity gate (DR-11), default on, re-recorded corpus baselines and
  type goldens, live verification of every surface, and deletion of the switch and the recursive cross-file
  machinery (design §4.2 to §4.4).
- **Delivery:** four PRs. PR 1 is Phase 1 and PR 2 is Phase 2; both keep the switch off, and PR 2 may land before
  the prerequisite bugs are fixed. PR 3 is Phases 3 to 5 (it turns the switch on by default). PR 4 is Phase 6
  (deletion).
- **Size:** L. **Depends on:** TYPE-25-03, TYPE-25-05, and the bugs in Prerequisites below.
- **DRs before its detailed plan:** DR-20 (done). DR-11 is its acceptance gate, run in Phase 3.
- **Status:** in progress: Phase 1 done. Step 9 PASS; Phase 6's per-test table is reviewed when Phase 6 starts.

#### Detailed plan
New production code is in `net.internetisalie.lunar.lang.psi.types.link` unless a bullet names another package;
unit tests go in `src/test/kotlin/net/internetisalie/lunar/type/link/` and extend `LuaLinkedTestCase`, which sets
the switch on (`LuaLinkedTestCase.kt:27`). Phase 1 extends `LuaSymParam`, `LuaSymTable`, `LuaSymFunction`, their
raw forms, `LuaCanonicalForm`, `LuaSummaryNodesCodec`, `LuaLinkRendering`, `LuaSummarizerStatements`,
`LuaSummaryAnnotations`, `LuaSummaryWrites`, `LuaSummaryTypeReader`, `LuaLinkMembers` and
`LuaLinkedTypeConverter`; Phase 2 extends the link export sweep and adds one opt-in test and one script. Nothing is
replaced until Phase 6. DR-20 is the one home for the triage this plan rests on; the plan cites its rows.

**Prerequisites.** Each is a bug whose fix is outside this plan; each blocks the phase named.

| Bug | Blocks | Why |
|---|---|---|
| BUG-137 (`@field package`) | Phase 3 | it changes both engines' answers (Gap 2.8) |
| BUG-138 (a LuaCATS block after a `--` line) | Phase 3 | the same; DR-20 sample S02 |
| BUG-146 (a `@class` host local checked as the union) | done | a false `ERROR` in druid's `component.create` modules (DR-20 S03); the shared graph flowed a non-table initializer into the host local beside its class, and now checks it against the class instead. Conformance `030`'s false report under the switch has another cause, BUG-165 (BUG-146 §4) |
| BUG-147 (a settled snapshot stale after a callee edit) | done | a finding that does not follow an edit (DR-20's suite table). TC22: a STRUCT rendering missed Phase 1's fields; TC11: a linked snapshot depends on the lookup tracker for the lookups its build recorded (risks-and-gaps Gap 2.13) |
| BUG-149 (a suffixed colon call unresolved) | done | navigation and arity on `a.b:m()` |
| BUG-165 (`a.__index = a` checks the host's `{}` against the class) | done | conformance case `assign-type-mismatch-030` was `false-report` under the switch; the linked engine types `__index` as the exact class, and the shared check reported the host's own `{}` as an instance missing it. A `@class` host's table constructor is no longer checked for missing fields (BUG-165 §4) |
| BUG-153, BUG-154, BUG-156 (DR-20's suite table) | cancelled | not linked-engine defects. BUG-153 and BUG-154 are the recursive engine leaving compound `@field` types untyped, an accepted change whose expectations Phase 4 updates. BUG-156's remainder is hypotheses-only. |
| BUG-155 (DR-20's suite table) | done | the converter's return for a function that declares and infers none |
| BUG-164 (BUG-163's `pg:` wants merged SCCs) | done | Phase 3's switch-on MAINT-60 sweep times the link. A class's declaring file wanted the functions patched onto it, so the stdlib stubs merged every patcher's require closure into one SCC (snabb 26 to 44). It now wants `c:` and `pc:` only, and a member read wants `pf:<member>` (DR-21). The link-time rise since BUG-163 on telescope and blinkcmp remains (DR-21) |

**Re-running DR-11.** DR-11's verdicts hold for the commit they ran at. Any change that lands after Phase 3's runs and
moves a finding digest of a MAINT-60 sweep file, a corpus baseline line, or a type golden (a prerequisite's fix, a
rebase onto `main`, a Phase 4 expectation change in production code) reruns Phase 3 in full at the new head before
Phase 4's flip lands; the older evidence directory is kept as `dr11-<sha>/`. A change that moves none of them (a test
expectation, a doc) does not.

#### Phase 1: pre-gate fixes (PR 1) [Must] — done
**Result.** `test --tests 'net.internetisalie.lunar.type.*'` (CTRF): 360 tests, 0 failed. `test -PlinkedEngine`:
`4214 tests completed, 86 failed, 4 skipped`, against DR-20's 121: the 35 in its S-1, S-2, S-3 and S-1/S-2 rows
pass, the other 86 are each in their DR-20 row, and none is new. The five in the S-4 row now differ only in its
equivalent primitives (`integer`, `table`), Phase 4's. Every mutation below was shown red. The two unverified tests
still fail, each at an assertion S-2 does not cover:
`LuaFileDeclarationScanTest.testFirstWriteWinsAcrossReceiverAndSelfWrites` (`v` is `number | string`, expected
`string`), and `MemberEnumerationMaterializationTest.testFirstWinsWithinAReceiver`, whose `@field` assertion passes
and whose `shared` return is `number` (from `w.shared`), expected `string` (from `Widget.shared` in a file with no
`@class` tag).

The switch default stays `false`. Every summary-format change in this phase shares one `LuaSummaryIndex.getVersion()`
bump to the next version (`LuaSummaryIndex.kt:37`); without it a test sandbox that kept the index misreads every
summary (DR-20, Results: prototypes).

With the switch off, Phase 1 has two effects, and no others:
- The version bump makes the IDE rebuild `LuaSummaryIndex` once, on the first start after the update. The recursive
  engine reads no summary, so its answers do not change.
- `TypeParser.parseFunctionArgument` calls the shared `isOptionalArgument` (S-1) in place of its inline rule
  (`TypeParser.kt:239-244`). The rule is unchanged: a `?` leaf on the name or a type ending in `?`; `b: number|nil`
  is not optional, today or after. `TestTypeParser` gains `testOptionalArgumentByMarkerOrTrailingQuestionMark`:
  `fun(a?: number, b: number|nil, c: number, d: number?)` parses to `isOptional` `true`, `false`, `false`, `true`,
  switch off. The existing `testOptionalFunParameter` and `testNilableFunParameterIsOptional` stay green.

**S-1: optional parameters** (Gap 2.11; DR-20's largest suite cause and sample class). The prototype of DR-20 is
this change.
- `LuaSymParam` (`LuaFileSummary.kt:18`) gains `val optional: Boolean = false`.
- `LuaCatsDeclarations` gains `fun isOptionalArgument(argument: LuaCatsFunctionSignatureArgument): Boolean`, true
  when the argument's AST has a `?` leaf child (`argument.node.getChildren(null).any { it.text == "?" }`) or
  `argument.argType?.text?.trimEnd()?.endsWith("?") == true`. `TypeParser.parseFunctionArgument`
  (`TypeParser.kt:229-246`) calls it in place of its inline rule; `hasOptionalMarker` stays for `TypeParser.kt:200`.
- `LuaSummarizerStatements.bindParams` (`:359-369`): each named parameter's `optional` is
  `tags[param.text]?.let(LuaCatsDeclarations::isOptionalParam) == true`, the recursive engine's rule
  (`LuaTypesVisitor.kt:1577`).
- `LuaSummaryTypeReader.signature` (`:150-166`): each argument's `optional` is `isOptionalArgument(argument)`.
- `LuaCanonicalForm.functionOf` (`:167`) copies `optional`. `LuaSummaryNodesCodec` writes
  `out.writeBoolean(it.optional)` after each parameter's term (`:72-73`) and reads it in the same place (`:91`).
- `LuaLinkRendering` (`:75`) renders an optional parameter as `name?:`, so adding or removing `?` moves the
  digest and bumps the readers' watches.
- `LuaLinkedTypeConverter.functionType` (`:168`) passes `isOptional = param.optional`.

**S-2: a declared field wins over writes** (DR-20's missing-field and union clusters). The recursive engine reads
a `@field` member by its declared type (`declaresMember`); the summary joins every write into it (design §3.2 I4,
I5), so `self.decision = m` widens `@field decision? Action`, and a `function C.new` joins `@field new fun(…)`.
- `LuaRawTable` (`LuaRawSummary.kt:4-15`) gains `val declared = mutableSetOf<String>()` (new).
- `LuaSummaryAnnotations.addFields` (`:73-92`): for each member, `table.declared += member.name`, then the field's
  writes are replaced by the declared type (`writes.clear()` before `writes += …`; the `if (writes.isEmpty())`
  guard goes, so a constructor value under a `@field` no longer wins over it).
- `LuaSummaryWrites.fieldWrite(base, key, value)` (`:19`) keeps its three parameters; its keyed branch skips a table
  whose `declared` holds the key (`else if (key !in it.declared) it.field(key) += value`). Index writes
  (`key == null`) are unchanged.
- `LuaSummaryWrites.declaredFieldWrite(base: LuaSymType, key: String, value: LuaSymType)` (new): the tables are
  `fieldWrite`'s (`tablesOf(base)`, else the augmented table); when there are none it calls `fieldWrite`; otherwise
  for each table, `declared += key`, the field's writes are cleared, and `value` is added.
- `LuaSummarizerStatements.declareTo(target: LuaVar, value: LuaSymType, scope: LuaWalkScope)` (new): a target with
  no `varSuffixList` goes to `assignTo`; otherwise `val (base, key) = expressions.writeTarget(target, scope)`, then
  `declaredFieldWrite(base, key, value)` when `key != null`, else `fieldWrite(base, null, value)`.
- `LuaSummarizerStatements.assignment` (`:268-282`) calls `declareTo` for the first target when the statement's
  cats comment has a `---@type` tag (`cats.getTypeTagList().isNotEmpty()`), and `assignTo` for every other target:
  `---@type integer` / `m.x = 1` declares `x`, as the recursive engine does (`LuaFieldAssignmentReportTest`).
- `LuaSymTable` gains `val declaredFields: Set<String>` (new). `LuaCanonicalForm` copies `declared` sorted; the codec
  writes its size and names after `methodPart`; `LuaLinkRendering` prefixes a declared field's name with `!`.
- `LuaLinkMembers.classMember` (`:71-91`): when any part in `own` has `name in table.declaredFields`, only those
  parts contribute. A write into class C from another file is a method part (design §3.2 I5, I7) and has no
  declared fields, so a `@field` in C's own file wins over it.
- Design §3.2's I4 and I5 rows state this rule.

**S-3: cross-file argument counts** (BUG-38 under the switch). The recursive engine counts a declaration-typed
callee's arguments only when `countsArguments` is set (`LuaTypesVisitor.reportDeclaredArity`, `:1062-1076`), and
sets it only for a function declared with `---@param` tags, no `@overload`, in project source
(`countsArguments(hasParamTags, cats)`, `:1088-1091`; `hasParamTags` is `catsParams.isNotEmpty()`, `:1604`). A bare
`---@type fun(...)` value is never counted. The converter leaves it false, so `LuaCrossFileArityTest` sees nothing
(DR-20). The summary's `declaredSignature` is true for both a `---@param` function and a `fun(...)` type, so it
cannot carry the rule; the summary gains a marker that only the first sets.
- `LuaRawFunction` (`LuaRawSummary.kt:17-31`) gains `var paramTagged = false`, and `LuaSymFunction`
  (`LuaFileSummary.kt:23-31`) `val paramTagged: Boolean` (both new). Only `LuaSummarizerStatements.function`
  (`:339-356`) sets it, to `cats.any { it.getParamTagList().isNotEmpty() } && cats.none {
  it.overloadTagList.isNotEmpty() }`, `cats` being its `LuaCatsHosting.functionCats(site.element)`.
  `LuaSummaryTypeReader.signature` never sets it. The canonical form copies it, the codec writes it after
  `implicitSelf` (in the Phase 1 version bump), and the rendering appends `P` to a function node's flags when it is
  set, so adding or removing the last `---@param` moves the digest.
- `LuaLinkedTypeConverter.functionType` passes `countsArguments = function.paramTagged &&
  isProjectSource(node.ref.fileId)`. `LuaLinkedTypeConverter.isProjectSource(fileId: Int): Boolean` (new, private)
  finds the file with `VirtualFileManager.getInstance().findFileById` (as `sourceOf` does, `:217`) and returns
  `ProjectFileIndex.isInContent && !isInLibrary`, the rule of `LuaTypesVisitor.isProjectSource` (`:1094`, private
  to the visitor).
- A cross-file call through a `fun(...)`-typed *member* (`M.f = function(a) end` under `---@type fun(a: number)`)
  is arity-checked at `WARNING` today with the switch on, through CALL demand rather than `countsArguments`. That
  is correct, and the recursive engine's silence is the defect (BUG-154, cancelled); Phase 4 updates the expectation.

**S-4: builtin class names.** `thread`, `userdata` and `lightuserdata` are `builtinType` in the LuaCATS grammar
(`luacats.bnf:220`), so the summary reads them as `Prim` (`LuaSummaryTypeReader.kt:85`), and the converter maps a
`Prim` outside `LuaPrimitiveType.PRIMITIVES` to `unknown` (`LuaLinkedTypeConverter.kt:73`). The recursive engine
resolves them as the classes the bundled `builtin.lua` declares (`---@class thread`, `runtime/standard/lua-5.4/builtin.lua:63`).
- `LuaLinkedTypeConverter.atomType` (`:73`): a `Prim` whose kind is `thread` or `userdata` converts to
  `LuaTypeReference(atom.kind, context)`, the lazy reference by which the converter names every class (design
  §3.7); any other kind outside `PRIMITIVES` stays `LuaPrimitiveType.UNKNOWN`. The conversion calls no door:
  the reference resolves later, through `resolveType`. `lightuserdata` has no `@class` in any bundled
  `builtin.lua`, so it stays `unknown`, as in the recursive engine.
- S-4 changes only those two names. The stdlib rows' other differences (`integer` against `number`, `table`
  against `{ }`, `void` against `unknown`) are DR-20's equivalent primitive row and Phase 4's expectation updates,
  not Phase 1's.

Tests, in `LuaLinkedPreGateTest` (new) unless the row names an existing class. Each row's mutation is reachable
from its fixture: every fixture's callee is cross-file, so the converted signature is what the checker reads.

| Story | Given | Then | Mutation that turns it red |
|---|---|---|---|
| S-1 | `lib.lua` = `local M = {}` / `---@param t? table` / `function M.g(t) end` / `return M`; `use.lua` = `local M = require("lib")` / `M.g(nil)` / `M.g()` | `use.lua`'s errors hold no `Too few arguments` and no `nil value is not assignable` | the converter passing `isOptional = false` (DR-20's reduced fixture gives both) |
| S-1 | the same with `---@param t table\|nil` | no `Too few arguments` | `bindParams` testing `argSymbol` only, not `isOptionalParam` |
| S-1 | `lib.lua` = `---@class O` / `---@field cb fun(a: number, b?: string)` / `local O = {}` / `return O`; `use.lua` = `---@type O` / `local o` / `o.cb(1)` | no `Too few arguments` | `isOptionalArgument` returning false |
| S-1 | the first row with `---@param t table` (control) | `WARNING:Too few arguments: expected at least 1, got 0` | marking every parameter optional |
| S-1 | `LuaFileSummaryExternalizerTest`: a summary of `---@param t? table` / `function f(t) end` round-trips | the read summary's parameter has `optional = true` | not writing the boolean (the read misaligns) |
| S-1 | `LuaLinkRenderingTest`: the digests of `---@param t? table` and `---@param t table` over `function f(t) end` | differ | the rendering dropping `?` |
| S-1 | `TestTypeParser.testOptionalArgumentByMarkerOrTrailingQuestionMark`, switch off (above) | `true`, `false`, `false`, `true` | `isOptionalArgument` testing only the `?` leaf (`d` becomes `false`) |
| S-2 | `c.lua` = `---@class C` / `---@field n number` / `local C = {}` / `---@param s string` / `function C:set(s) self.n = s end` / `return C`; `use.lua` = `local C = require("c")` / `---@type C` / `local o` / `local x = o.n` | `x` is `number` | dropping the `declared` check in `fieldWrite` gives `number \| string` |
| S-2 | `c.lua` = `---@class C` / `---@field n number` / `local C = {}` / `return C`; `w.lua` = `---@class C` / `function C:set2() self.n = "s" end` (a `methodPart` of C, I5); `use.lua` as above | `x` is `number` | removing the `declaredFields` restriction in `classMember` gives `number \| string` |
| S-2 | `---@class A` / `local m` / `---@type integer` / `m.x = 1` / `m.x = true` | `m.x`'s declared field is `integer`, and the finding is on line 5 only | `assignment` calls `assignTo`, not `declareTo` |
| S-2 | `q.lua` = `---@class Q` / `---@field id integer` / `---@field new fun(a: integer): Q` / (blank) / `---@type Q` / `local q = {}` / `function q.new(a) return q end` / `return q` (DR-20's `queue.lua` reduction) | `q.lua`'s errors are `Missing required field 'id'` only | dropping the `declaredFields` restriction in `classMember` adds `Missing required field 'new'` (the field becomes a union, which `checkTableCompatibility` does not exempt, `LuaTypeGraph.kt:1404-1406`) |
| S-2 | `LuaFieldAssignmentReportTest`, `LuaFieldDeclarationCheckTest`, run under `-PlinkedEngine` | pass | either S-2 mutation |
| S-2 | `LuaLinkRenderingTest`: `---@class C` / `---@field n number` / `local C = {}` / `return C` renders | its table node holds `!n=` | the rendering dropping `!` |
| S-2 | `LuaLinkRenderingTest`: the digests of that file and of `---@class C` / `local C = {}` / `C.n = 1` / `return C` | differ | the same |
| S-2 | `LuaFileSummaryExternalizerTest`: that summary round-trips | the read table's `declaredFields` is `{n}` | not writing the declared names |
| S-3 | `LuaCrossFileArityTest` and `LuaOpenEndedCallArityTest.testNoArgumentsIsStillReportedCrossFile`, under `-PlinkedEngine` | pass | `countsArguments = false` in the converter |
| S-3 | `d.lua` = `---@param s string` / `---@overload fun(n: number, m: number)` / `function over(s) end`; `caller.lua` = `over()` | no `WARNING:Too few arguments` | dropping the `overloadTagList` term from `paramTagged` |
| S-3 | `lib.lua` = `local _ = 0` / `---@type fun(a: number)` / `g = function(a) end` (on a file's first line the `@type` does not reach `g`'s summary, and the mutation stays green); `main.lua` = `g()` / `g(1, 2)`; read with the switch off, then on (`Registry.get(LuaTypeEngineSwitch.KEY).setValue(…, testRootDisposable)`) | no `Too few arguments` and no `Too many arguments` under either engine (executed: DR-20, Results: the trace) | setting `paramTagged` from `declaredSignature` |
| S-3 | `LuaLinkRenderingTest`: the digests of `---@param s string` / `function f(s) end` and `function f(s) end` | differ, the first node's flags holding `P` | the rendering dropping `P` |
| S-3 | `LuaFileSummaryExternalizerTest`: the `---@param` summary round-trips | the read function's `paramTagged` is `true` | not writing the boolean |
| S-4 | `LuaLinkedPreGateTest.testBuiltinClassNamesConvertToClasses`: `---@type thread` / `local a`, `---@type userdata` / `local b` in one file, each local's linked type read through `LuaLinkedTypes.declarationType` | `a` is a `LuaTypeReference` whose `name` is `thread`, `b` one whose `name` is `userdata` | mapping every unknown `Prim` to `UNKNOWN` |

Gate (PR 1): `builder-run libvirt "test --rerun --no-build-cache"` 0 failures (switch off); `builder-run libvirt
"test -PlinkedEngine --rerun --no-build-cache"`, whose failures are listed in the PR body against DR-20's table
(`linked-suite-failures.tsv`'s bucket column), with every class above at 0, no `net.internetisalie.lunar.type.link`
failure, and no failure outside a bucket DR-20 names; `ktlintCheck` green; each mutation run once and shown red.
The `-PlinkedEngine` run includes `LuaFileDeclarationScanTest.testFirstWriteWinsAcrossReceiverAndSelfWrites` and
`MemberEnumerationMaterializationTest.testFirstWinsWithinAReceiver`, which DR-20 marks unverified: any of their
assertions still failing becomes a filed bug that blocks Phase 3, never a pin.

#### Phase 2: parity tooling (PR 2) [Must] (done)
The switch stays off; PR 2 changes no production code.
Design §4.2's four measurements come from four runs here, because three already exist: the export paths from the
link export sweep, the findings population from two MAINT-60 sweeps, the corpus findings from the corpus sweep, and
only the findings detail (`-PwithLinkParity`) is new.
- **Exports.** In `LuaLinkExportSweepTest.kt`:
  - `private class FileKinds(val member: String, val file: String, val engine: Map<String, String>?, val linked:
    Map<String, String>)` (new).
  - `Coverage.add(kinds: FileKinds)` replaces `add(engine, linked)` (`:503-517`); it counts as today and, for each
    engine-known path whose kinds differ, appends `member<TAB>file<TAB>path<TAB>engineKind<TAB>linkedKind` to its
    new `val mismatches = mutableListOf<String>()`, `linkedKind` being `null` when the linked side has no such path.
  - `rowOf` (`:409-417`) calls `coverage.add(FileKinds(run.name, it.path, run.engine[it.path], linkedKinds(…)))`
    and appends `coverage.mismatches` to `build/link-sweep/mismatches.tsv`. The opt-in's `doFirst` already clears
    the directory (`build.gradle.kts:482-483`).
- **Findings detail.** `net.internetisalie.lunar.corpus.LuaLinkParityFindingsTest` (new, opt-in): `build.gradle.kts`
  excludes `*LinkParityFindings*` unless `-PwithLinkParity`, and with it clears `build/link-parity/` in `doFirst`
  and passes `systemProperty("lunar.linkParity.differs", project.property("linkParityDiffers"))`. The test reads
  that file's `differs <member> <file>` lines (`digest_agreement.py`'s output), and for each member pins the
  corpus target, provisions its definition libraries, copies its roots and sets its source path exactly as
  `LuaSnapshotCostSweepTest` does, then for each listed file reads its errors with the switch off, then on
  (`Registry.get(LuaTypeEngineSwitch.KEY).setValue(…, testRootDisposable)`, the flip bumps the snapshots), each by
  `CorpusSnapshotReads.readErrors(file, SnapshotCostVerdict.COLD_DEADLINE_MS)`. It writes
  `build/link-parity/<member>__<file, '/' as '_'>.off.txt` and `.on.txt`: line 1 `status=<status>
  digest=<errorDigest>`, then one line per finding, sorted: `L<line>@<offset> <SEVERITY> <message> [<element text,
  first 60 chars, newlines as spaces>]`. DR-20's probe is this test.
- **`tooling/corpus/link_parity.py`** (new), standard library only, with `test_link_parity.py` beside it:
  - `JavaRandom(seed)` and `sample(population, n)`: `java.util.Random`'s generator (seed scrambled with
    `0x5DEECE66D`, 48-bit LCG, `next(bits)`, `nextInt(bound)` with the power-of-two and rejection branches) and
    `Collections.shuffle` (`for i in size down to 2: swap(i - 1, nextInt(i))`), then the first `n`. Executed: over
    DR-20's sorted 654-file list it gives the same first 24 as the Java sampler.
  - `findings <dir>`: for each `.off.txt`/`.on.txt` pair, the multiset difference of the lines whose severity is
    not `HYPOTHESIS`, compared without the `L<line>@<offset>` prefix's line part; writes
    `differing-findings.tsv` (`member file side line offset severity message text`, side `ON` or `OFF`), sorted,
    and prints `files=<n> visibleFiles=<v> hypothesisOnlyFiles=<h> findings=<f>`.
  - `draw <population.tsv> <n>`: sorts the file's rows as strings, then prints `S<nn> <row>` (`nn` from `01`) for
    `sample(rows, min(n, len(rows)))`.
  - `exports <sweep.jsonl> <classified.tsv>`: `K` and `E` are the sums of each JSON row's `engineKnownPaths` and
    `engineKnownEqual` fields (`LuaLinkExportSweepTest`'s per-member rows), `M = K - E`; reads the
    classified sample (`member file path class citation`); `w` = rows of class `engine-wrong` with a non-empty
    citation; `L` = the Wilson lower bound `(p + z²/2n − z·sqrt(p(1−p)/n + z²/4n²)) / (1 + z²/n)`, `p = w/n`,
    `z = 1.96`; exclusion `X = floor(M·L)`; prints `known=K equal=E mismatches=M sample=n engineWrong=w
    lower=<4 places> exclusion=X coverage=<E/(K−X), 4 places> verdict=PASS|FAIL`, PASS when the unrounded coverage
    is ≥ 0.95. Every printed decimal is rounded half up to 4 places
    (`Decimal(repr(v)).quantize(Decimal("0.0001"), ROUND_HALF_UP)`).
  - `classes <classified.tsv>`: counts each class, a row with an empty citation counting `linked-wrong`; prints
    `engine-wrong=… linked-wrong=… both-wrong=… equivalent=… verdict=PASS|FAIL`, PASS when linked-wrong ≤
    engine-wrong. Used for (b) and (c).
  - `corpus <off-dir> <on-dir>`: per member, the multiset difference of `build/corpus-findings/<member>.json`
    findings keyed by `(rule, path, line, column, message)`, each finding repeated `count` times; writes
    `corpus-changes.tsv` (`member side rule path line column message`, side `ON` or `OFF`), sorted, and prints
    `members=<m> changed=<c>`.

  | Test | Input | Expected | Mutation |
  |---|---|---|---|
  | `test_sample` | `p00` to `p09`, n = 3 | `[p05, p02, p04]` | `nextInt(i + 1)` in the shuffle; Python's `random.Random(25).sample(population, 3)` (gives `p06, p00, p03`) |
  | `test_wilson` | w = 80, n = 200 | `0.3346`; w = 0 gives `0.0` | `+ z·sqrt` for `− z·sqrt` |
  | `test_exports` | sweep rows summing `K=23042 E=21348`; 200 rows, 81 `engine-wrong` with citations | `lower=0.3394 exclusion=574 coverage=0.9502 verdict=PASS`; with 80, `lower=0.3346 exclusion=566 coverage=0.9498 verdict=FAIL` | `ceil` for `floor`; using `p` for `L`; truncating in place of rounding (gives `0.9501`) |
  | `test_classes` | one `engine-wrong`, one `linked-wrong`, one `engine-wrong` with no citation | `engine-wrong=1 linked-wrong=2 verdict=FAIL` | counting uncited rows by their stated class |
  | `test_findings` | an off file `[L1@0 HYPOTHESIS a, L2@5 ERROR b]`, on `[L1@0 HYPOTHESIS c, L2@5 ERROR b, L3@9 WARNING d]`, and a second pair differing only in a `HYPOTHESIS` line | one `ON` row `WARNING d`; `visibleFiles=1 hypothesisOnlyFiles=1` | keeping `HYPOTHESIS` lines |
| `test_corpus` | member `m`: off findings `[(R, a.lua, 1, 1, x), (R, a.lua, 2, 1, y) count 2]`, on `[(R, a.lua, 2, 1, y), (R, b.lua, 3, 1, z)]` | rows `m OFF R a.lua 1 1 x`, `m OFF R a.lua 2 1 y`, `m ON R b.lua 3 1 z`; `members=1 changed=3` | ignoring `count`; a set difference in place of a multiset one |
| `test_draw` | a file of `p09` to `p00`, one per line, unsorted, n = 3 | `S01 p05`, `S02 p02`, `S03 p04` | drawing before sorting; numbering from `00` |
| `test_draw_small` | 2 rows, n = 5 | both rows, `S01` and `S02` | `sample(rows, n)` without the `min` |

Gate: `cd tooling/corpus && python3 -m unittest test_link_parity` passes, each mutation shown red; the opt-in test
compiles and is excluded from `run test`.

**Phase 2 result: done.** `test_link_parity.py` has 8 tests, all pass, and each named mutation went red
(`nextInt(i + 1)` gives `[p02, p03, p09]`; truncation gives `0.9501`). `sample` raises `ValueError` when `n` exceeds
the population, as Python's `random.sample` does, so that `test_draw_small`'s mutation (`sample(rows, n)` without the
`min`) is red; a slice would have passed it. The new `-PwithLinkParity` opt-in also accepts a missing
`-PlinkParityDiffers` (the test then writes nothing). `LuaLinkParityFindingsTest` has one test per corpus member
(like the sweeps) and skips a member with no `differs` line; a finding's message has its newlines folded to spaces
so each finding stays on one line. `corpus-changes.tsv` goes to the on-dir and `differing-findings.tsv` to the
findings dir. `compileTestKotlin ktlintCheck --rerun-tasks` is green. The two opt-ins were each run for one member
on the libvirt builder: `LuaLinkExportSweepTest.testM01Telescope` (`mismatches.tsv` held the 2 rows that
`engineKnownPaths=73 - engineKnownEqual=71` gives) and `LuaLinkParityFindingsTest` on two `ldoc` files
(its pairs fed to `link_parity.py findings`).

#### Phase 3: the parity gate, DR-11 (PR 3) [Must]
All runs at one commit, PR 3's head with every prerequisite bug fixed, on the libvirt builder, after
`tooling/corpus/fetch-corpus.py` and `tooling/corpus/fetch-corpus.py --manifest tooling/corpus/type-corpus.json`. Evidence goes to
`~/.cache/claude-scratch/type-25-06/dr11/`; each run's `build/…` output is copied there before the next run.
1. MAINT-60 sweeps, alternating: `test -PwithSnapshotSweep --rerun --no-build-cache --tests '*SnapshotCostSweep*'` →
   `off1/`, the same with `-PlinkedEngine` → `on1/`, then `off2/`, `on2/`.
2. `python3 tooling/corpus/digest_agreement.py off1/sweep.jsonl on1/sweep.jsonl > agreement.txt`.
3. `test -PwithLinkParity -PlinkParityDiffers=<path of agreement.txt on the builder> --rerun --no-build-cache
   --tests '*LinkParityFindings*'` → `parity/`; `link_parity.py findings parity/` → `differing-findings.tsv`.
4. `test -PwithLinkSweep --rerun --no-build-cache --tests '*LinkExportSweep*'` → `link-sweep/`.
5. `test -PwithCorpus --rerun --no-build-cache --tests '*Corpus*'` → `corpus-off/` (`build/corpus-findings/`),
   then `test -PwithCorpus -PlinkedEngine -PrecordCorpusBaseline --rerun --no-build-cache --tests '*Corpus*'` →
   `corpus-on/` and the builder's `src/test/resources/corpus/*.baseline`, diffed against the committed ones;
   `link_parity.py corpus corpus-off corpus-on`.
6. Samples: `link_parity.py draw link-sweep/mismatches.tsv 200`, `link_parity.py draw differing-findings.tsv 60`
   and `link_parity.py draw corpus-changes.tsv 60`. (c) is sampled as (b) is, because its population is far larger
   than 60 (DR-20, Results: corpus findings).
7. **Populations.** (b)'s population is the files `agreement.txt` lists as differing: `digest_agreement.py` pairs
   only rows whose `coldStatus` is `ok` in both sweeps (`ok_digests`), so a file not `ok` under either engine has no
   digest to compare and is outside it. (c)'s population is the rows of `corpus-changes.tsv`, one per finding that
   differs between the two step-5 runs, so it is counted per finding, not per baseline line:
   - a changed `inspection.<Rule>=N` line is the rows of `corpus-changes.tsv` with that member and rule, each one
     finding with its side;
   - `symbol.<Rule>.<name>=N` lines count the same findings again, by symbol, and add none;
   - the population compares the two runs, not a run with the committed baselines, which may be stale (at
     `1d374e67`, lazynvim's committed `unresolvedRequires=6` reads 4 under both engines);
   - a row whose rule does not start with `inspection.` (`corpus.unresolvedRequire`, parse errors, highlight
     failures) is engine-independent; one in `corpus-changes.tsv` is a defect of the run, and Phase 3 stops;
   - one line's findings may fall in different classes; each finding has its own, and the line has none.
8. **Classification** (design §4.2): the Step 9 reviewer of PR 3, who implemented none of TYPE-25-02, TYPE-25-05
   or this PR, gives every sampled path, sampled finding and sampled corpus finding one class with a cited source
   line, in `exports-classified.tsv`, `findings-classified.tsv` and `corpus-classified.tsv`
   (`<the row> class citation`). The implementer runs the tooling and does not classify.
9. Verdicts: `link_parity.py exports link-sweep/sweep.jsonl exports-classified.tsv` for TYPE-25-R-05(a);
   `link_parity.py classes` over the findings file for (b) and over the corpus file for (c), where every sampled
   `linked-wrong` row of (c) also needs a filed bug.

**TYPE-25-R-09, concretely.** For each pair `i` in {1, 2}: `misses` of `on<i>/verdict.txt` ≤ `misses` of
`off<i>/verdict.txt`, and the rows of `on<i>/ranked.tsv` whose `cause` is `edit cascade` are fewer than those of
`off<i>/ranked.tsv`. Both pairs must hold. DR-19's source-location cost is inside the on sweeps, so it is accepted
when R-09 passes.

**TYPE-25-R-12** does not gate: the `release` line and the p99 lines of `on1/` and `on2/` are recorded in DR-11's
section and the PR body. `release HOLD` names its misses, which DR-20 attributes to items outside TYPE-25
(Results: the switch-on sweep's misses).

**Exit.** Each verdict line, the R-09 comparison and the R-12 lines are recorded in DR-11's section of
risks-and-gaps and in the PR body. All of (a), (b), (c) and R-09 pass, or Phase 4 does not start; a later change that
moves a digest, baseline or golden reruns this phase (Re-running DR-11).

#### Phase 4: default on (PR 3) [Must]
- `plugin.xml:595`: `defaultValue="true"`.
- **Suite disposition.** Run `test --rerun --no-build-cache`. Each failing test gets one disposition:
  - it asserts a mechanism design §4.4 deletes: it is one of the tests in DR-20's machinery row
    (listed there by class). That test, and no other test of its
    class, runs under the recursive engine: its first statement is `pinRecursiveEngine(testRootDisposable)`. The
    function is new, in `src/test/kotlin/net/internetisalie/lunar/type/LuaRecursiveEnginePin.kt`:
    `fun pinRecursiveEngine(disposable: Disposable) = Registry.get(LuaTypeEngineSwitch.KEY).setValue(false,
    disposable)`, one argument and one line. It runs before the test reads any type, so no snapshot is built under
    the other engine first, and it works under the JUnit 3 and JUnit 4 runners alike. With the default `true` and
    no system property, setting `false` holds (executed: DR-20, Results: the trace). A failing test outside the machinery
    row is never pinned; it takes one of the two dispositions below;
  - its expectation is the recursive answer and DR-20 or a trace classifies the difference `equivalent` or
    `engine-wrong` (DR-20's primitive row: `integer` against `number`, `table` against `{ }`, `void` against
    `unknown`): the expectation becomes the linked answer, and the commit message cites the source lines;
  - it is `linked-wrong`: a bug is filed, and the flip does not land while it fails.

  The tracing rule is design §4.2's; the Step 9 reviewer checks each disposition against its citation.
- **Baselines.** The corpus baselines recorded by Phase 3 step 5 are committed; a re-run of
  `test -PwithCorpus -PrecordCorpusBaseline --rerun --no-build-cache --tests '*Corpus*'` at the flip commit must
  leave them unchanged. If it changes one, a change since Phase 3 moved a finding: Phase 3 is rerun at the flip
  commit (Re-running DR-11, above), and the flip lands only on its passing verdicts. Type goldens: `test -PrecordTypeGolden --rerun --no-build-cache --tests '*TypeGolden*'`,
  `build/type-golden/recorded/` copied over the committed goldens, and each changed golden classified as in Phase
  3, its class and citation in the PR body.
- Gate: `test --rerun --no-build-cache` 0 failures, `test -PwithCorpus --rerun --no-build-cache` 0 failures,
  `ktlintCheck` green.

#### Phase 5: live verification (PR 3) [Must]
[human-verification-checklists.md](human-verification-checklists.md) is the checklist for TYPE-25-R-07, run with the
`verify-in-ide` skill against the PR's plugin build with the default on. Each row's screenshot goes to
`~/.cache/claude-scratch/type-25-06/vnc/`, and its result to the PR body. Every row passing is PR 3's last gate.

#### Phase 6: deletion (PR 4) [Must]
Design §4.4's list, with these settlements, each from a grep at `1d374e67`:
- `LuaImplicitFields` and `LuaFileDeclarationScan` are deleted: their only callers are `LuaTypeManagerImpl`
  (`:472`, `:542`, `:568`) and each other; `LuaReceiverMemberIndex` names them in comments only.
- The MAINT-69 lookup tracker stays for the lookups a linked build records (risks-and-gaps Gap 2.13, BUG-147):
  `LuaIndexLookups.kt` whole; `LuaNameReference.lookupKeys()` and its caller
  `LuaExpectedCallbackResolver.recordNameKeys`; `LuaTypeSourceRecorder.reportLookup` and `SourceFrame.lookups`,
  with `reportLookup` writing only to `lookups` (the frame keeps no `urls`); and in `LuaSourceChangeTracker`
  `lookupTrackerFor` and what it calls (`currentEpoch`, `answerOf`, `lookupTerm`, `currentAnswers`, `indexStamps`,
  `stampOf`, `stampTotal`, `answerMemo`) with the classes it builds (`LuaTrackedSources`, `LuaTrackedAnswers`,
  `LuaSourceSetTracker`, `LuaLookupState`, `LuaAnswerMemo`, `LuaStampTotal`, `INDEX_COUNT`, `DUMB_OFFSET`).
  `lookupTrackerFor` drops `coveredLookups`, which only a type door fills, and `LuaSourceSetTracker` may be reduced
  to the lookup term and the answering files' counters once pending frames and door reads are gone.
- `LuaExportStyleDetector.detect` (`:32-35`) drops its stub fast path and always calls `detectFromPsi`; then
  `exportedTypeString` leaves `LuaFileStub`, `LuaFileStubImpl` and `LuaFileElementType` (`:33`, `:137`, `:144`),
  and `LuaFileElementType.getStubVersion()` goes from `12` to `13` (`:26`).
- The switch: the `registryKey` (`plugin.xml:595-596`), `LuaTypeEngineSwitch`, and each `isLinked()` branch, keeping
  its linked arm (`LuaMethodChainInlayHintProvider.kt:235`, `LuaMemberResolution.kt:173`, `LuaCrossFileTypes.kt:18`,
  `LuaTypes.kt:340`, `:355-357`, `LuaTypeManagerImpl.kt:152`, `:201`, `:236`); `build.gradle.kts`'s `linkedEngine`
  block (`:518-526`) and the `lunar.snapshotCost.linkedEngine` / `noSources` properties with the sweep's switch
  code; `LuaLinkedTypeConverter.locateSources`.
- `LuaTypeManagerImpl` keeps `resolveType`, `resolveModule` and `resolveGlobal` as their linked arms only
  (`linkedType`, `LuaLinkedTypes.moduleType`, `LuaLinkedTypes.globalType`), with `resolveType`'s `PRIMITIVES`
  line first, and `linkedType`, `resolveParameterized`, `inferType` and `createTypeReference`. Deleted with the
  recursive arms: the answer caches `typeCache`, `moduleCache` and `globalCache`; `resolvingModules`,
  `resolvingTypes`, `resolvingGlobals`; `doResolveType`, `doResolveModule`, `doResolveGlobal`; `clearCache` (no
  caller at `1d374e67`); `logError`; and the method-collection helpers of design §4.4, which only these call:
  `typeOrReference`, `catsClassTags`, `DeclaredParts`, `hostedParts`, `unhostedParts`, `collectMethodMembers`,
  `MemberSink`, `MethodScan`, `addMethodsOf`, `candidateScope`, `declaredMethod`, `DeclaredSignature`,
  `declaredSignatureOf`, `methodTypeParameters`, `funcTypeFromStub`, `genericTemplateOf`, `MethodSite`,
  `methodType`, `materializeAlias`, `record`. The constructor keeps `project: Project` as a plain parameter (the
  class is a project service), not a property.
- `LuaTypesSnapshot.forFile` (`LuaTypes.kt:334-345`) keeps its `inProgressSnapshot` guard and drops the in-progress
  report (`:337`, `LuaTypeSourceRecorder.depth()` and `reportInProgressHit`) and the warm-snapshot report (`:343`,
  `reportWarmSnapshot`). `engineResult` keeps its linked arm, so `recursiveResult` (`:362`) and its
  `dependenciesFor` (`:394`) go with `isPinnable` and `churnDependencyFor`.
- Every test that sets or reads the switch, with its disposition:

  | File | Disposition |
  |---|---|
  | `type/link/LuaLinkedTestCase.kt` | the `setValue(true)` line in `setUp` (`:27`) and its import are deleted; the class stays |
  | `type/link/LuaLinkedDoorsTest.kt` | `testDeclaredSignatureParity` is rewritten linked-only: lines `:158-161` (both switch writes and the switch-off read `f0`), the import at `:14` and the `f0` assertions are deleted; the `f1` assertions and the errors check stay |
  | `type/link/LuaLinkedPreGateTest.kt` | the S-3 `fun`-typed global row is rewritten to one read, with no `Too few arguments` and no `Too many arguments`; the other rows need no change |
  | `type/link/LuaLinkedSnapshotTest.kt` | `setLinked`, `testFlipRebuilds` and `testFlipDuringBuild` are deleted |
  | `lang/insight/hint/LuaLinkedChainHintTest.kt` | `setLinked`, its call in `setUp` (`:29`) and `testChainInferredCrossFileSwitchOff` are deleted |
  | `type/LuaTypeEngineSwitchTest.kt` | deleted |
  | `corpus/LuaSnapshotCostSweepTest.kt` | `LINKED_ON`, `NO_SOURCES_ON` and their uses (`:99-106`) are deleted; the verdict's `engine …` line (`:231-234`) is deleted, so `verdict.txt` begins with its checks |
  | `corpus/LuaLinkExportSweepTest.kt`, `corpus/LinkExportKinds.kt` | the engine side is deleted: `engineKinds`, `engineKindsOf`, `MemberRun.engine`, `Coverage`, `FileKinds`, `mismatches.tsv`, `LinkSweepRow`'s `engineNotRead`, `engineKnownPaths`, `engineKnownEqual` and their verdict lines (`:247-254`), and `EngineKinds`; the link and relink measurements stay |
  | `corpus/LuaLinkParityFindingsTest.kt` | deleted, with the `withLinkParity` block in `build.gradle.kts` |
  | `tooling/corpus/link_parity.py`, `test_link_parity.py`, `digest_agreement.py`, `test_digest_agreement.py` | deleted: they compare the two engines, and that ends at cutover |

- **Per-test dispositions are planned when Phase 6 starts.** Every test method of a class that holds a test
  reading a deleted component gets one disposition: **keep** (linked behaviour, unchanged), **rewrite** (linked behaviour that names a deleted component;
  the change is named) or **delete** (it tests a deleted component; the component is named). The table is built with
  `grep -n 'fun test'` over each test file at Phase 6's base commit, and passes a Step 9 review before Phase 6's
  implementation starts. Its starting draft is `~/.cache/claude-scratch/type-25-06/m1/table.tsv` (the classes holding
  DR-20's machinery tests, at `1d374e67`). The classes it covers include, as a non-exhaustive start,
  `LuaTypeSourceRecorderTest`, `LambdaParamInferenceTest` (MAINT65_TC1, TC2), `TypeElevenPinSurvivesUnrelatedEditTest`,
  `TypeElevenPinnableCostTest`, `TypeElevenDefinitionLibraryTestCase`, `LuaSnapshotRetentionTest` and
  `LuaTypeFingerprintTest`. The tests Phase 4 pinned lose their pin call with this table, and
  `LuaRecursiveEnginePin.kt` is deleted with the switch.
- Gate: every component of design §4.4 is gone. `scripts/deleted_components.sh` (new, with this phase) is TC17's
  definition. It runs the checks below with `git grep -n -E`, drops every hit whose code text (after `file:line:`
  and leading spaces) begins with `//`, `*` or `/*`, prints the rest, and exits non-zero if any remains:
  - whole files gone: `git ls-files src` lists none of `LuaTypeFingerprint.kt`,
    `LuaSnapshotRetention.kt`, `LuaImplicitFields.kt`, `LuaFileDeclarationScan.kt`, `LuaTypeEngineSwitch.kt`,
    `LuaTypeEngineSwitchTest.kt`, `LuaLinkParityFindingsTest.kt`, `LuaRecursiveEnginePin.kt`, and `git ls-files tooling` none of
    `link_parity.py`, `digest_agreement.py`;
  - in `LuaTypeSourceRecorder.kt`, `(fun|val|var|class) (recordingDoor|isolated|reportDoorRead|report|reportFile|reportAbsence|reportRescuedGlobal|reportInProgressHit|reportWarmSnapshot|depth|isUnidentified|inProgressFrames|absorbCovered|urls|absences|unreplayedWarm|inProgressHits|rescuedGlobals|pendingFrames|coveredUrls|coveredLookups|doorReads|LuaDoorRead)\b`
    (what stays is design §4.4's list, with `reportLookup` and `lookups`);
  - in `LuaSourceChangeTracker.kt`, any top-level or member declaration (`^( {4})?(private |internal )?(data )?(fun|val|var|class|object) `)
    whose name is not one design §4.4 keeps: `LuaSourceChangeTracker`, `fileCounters`, `structureEpoch`, `total`,
    `fileChanged`, `structureChanged`, `countOf`, `totalCount`, `counts`, `structureCount`, and the lookup tracker's
    members and classes named above (the pattern does not match
    `companion object`, and its `getInstance` is nested deeper, so both stay; `targetProject` becomes a plain
    constructor parameter);
  - in `LuaTypeManagerImpl.kt`, `(fun|val|class) (CachedAnswer|recordInto|reportTypeAnswer|typeFingerprint|getModuleType|classExportOf|typeOfGlobalIn|globalTypeIn|materializeClass|materializeUnhostedClass|typeCache|moduleCache|globalCache|resolvingModules|resolvingTypes|resolvingGlobals|doResolveType|doResolveModule|doResolveGlobal|clearCache|logError|typeOrReference|catsClassTags|DeclaredParts|hostedParts|unhostedParts|collectMethodMembers|MemberSink|MethodScan|addMethodsOf|candidateScope|declaredMethod|DeclaredSignature|declaredSignatureOf|methodTypeParameters|funcTypeFromStub|genericTemplateOf|MethodSite|methodType|materializeAlias|record)\b`;
  - in `LuaTypes.kt`, `fun (isPinnable|churnDependencyFor|dependenciesFor|recursiveResult)\b`, and `reportInProgressHit|reportWarmSnapshot|LuaTypeSourceRecorder\.depth\(`
    (`forFile`'s reporting);
  - in `src`, `(val|var|fun) (exportedTypeString|locateSources)\b`,
    `registryKey key="lunar\.types\.linkedEngine"`, `LuaTypeEngineSwitch`, and `lunar\.snapshotCost\.(linkedEngine|noSources)`;
    in `build.gradle.kts`, `linkedEngine`, `linkedNoSources`, `withLinkParity`.

  Run at PR 4's base it prints the components and exits non-zero (the control); at PR 4's head it prints nothing.
  Then `test --rerun --no-build-cache` and `test -PwithCorpus --rerun --no-build-cache`
  0 failures with no baseline re-recorded; `ktlintCheck` green; one MAINT-60 sweep, whose `misses` is no more than
  Phase 3's `on2/`.

**Exit (TYPE-25-06).** PR 1's to PR 4's gates met; DR-11 passed and recorded; TYPE-25's requirements set to
`done`.

| Phase | Size |
|---|---|
| 1: pre-gate fixes | M |
| 2: parity tooling | S |
| 3: DR-11 | M: about 2 h of builder runs (four MAINT-60 sweeps, the parity findings run, the link sweep, two corpus runs of about 6 min each, DR-20), and the classification of three drawn samples of 200, 60 and 60 |
| 4: default on | M |
| 5: live verification | S |
| 6: deletion | M |

## Order
```
TYPE-25-01 → TYPE-25-02 → TYPE-25-03 → TYPE-25-04 → TYPE-25-05 → TYPE-25-06
```
TYPE-25-04's tests use TYPE-25-03's binder (`Q03`, `Q04`). TYPE-25-05 may start once TYPE-25-04 has landed. Each
story's test cases run in that story (requirements, Owner column): those of TYPE-25-01 to TYPE-25-04 call the summary index
and the linker directly and need no switch. TYPE-25-06's parity gate needs TYPE-25-03, TYPE-25-05, TYPE-25-06 Phases 1 and 2, and every bug in TYPE-25-06's Prerequisites table.

**Stop points.** Each DR's fail action is in its row in [risks-and-gaps](risks-and-gaps.md); these are the ones that halt a
story:
- DR-06 or DR-10 fails: design §3.1 and §3.2 are revisited before TYPE-25-01 is planned in detail.
- DR-04, DR-05 or DR-09 fails: design §3.3 or §3.4 is revisited before TYPE-25-02 is planned in detail.
- TYPE-25-04's Gate 0 fails: the story stops, and design §3.3's monotone link is revisited (TYPE-25-04 Phase 0, Gate 0).
- TYPE-25-04's Gate 1 fails: it stops before Phase 3, and design §3.3's settle or §3.5's state is revised (TYPE-25-04 Phase 2, Gate 1).
- TYPE-25-04's fuzzer gate fails: it stops before Phase 5, and design §3.5 is revisited.
- TYPE-25-04's relink sweep fails: TYPE-25-05 waits, and design §3.5 is revisited.
- DR-16 fails: TYPE-25-05 stops before Phase 4, and design §3.5's read tracker or watches are revisited.
- DR-17 fails: TYPE-25-05 does not merge until each nested build is routed through a door (its row).
- DR-15 fails: TYPE-25-05 does not merge (its row).
- A traced agreement difference is a linked-engine defect: TYPE-25-06 is not planned while its BUG is open (TYPE-25-05 Phase 5).
- DR-11 fails: TYPE-25-06 stops before Phase 4: the switch stays off by default, nothing is deleted, and each
  failing bucket is filed as a bug against TYPE-25-06 (DR-11's row).
- A bug in TYPE-25-06's Prerequisites table is open: the phase it blocks does not start.
- TYPE-25-06 Phase 6's per-test disposition table has not passed its Step 9 review: Phase 6's implementation does not start.
- A change after DR-11's runs moves a finding digest, a corpus baseline or a type golden: Phase 4's flip waits for DR-11 to
  rerun at the new head (TYPE-25-06, Re-running DR-11).
- A test that TYPE-25-06 Phase 4's disposition classifies `linked-wrong`: the flip does not land while it fails.
- A scenario of TYPE-25-06 Phase 5 shows the recursive answer or none: its PR 3 does not merge.

## Value on the v0.21.23 sweep
The MAINT-60 sweep measures the shipping engine, so nothing changes its numbers until the switch is
on. **TYPE-25-05 is the first story measurable on it**: the sweep can then be run with the switch on, and that
run removes nested builds (TYPE-25-R-03) and the edit cascade behind unchanged exports (TYPE-25-R-04).
Users get that only at TYPE-25-06. TYPE-25-01 to TYPE-25-04 move no sweep number.

## Requirement → Story Coverage
| Requirement | Story |
|---|---|
| TYPE-25-R-01 | TYPE-25-01 |
| TYPE-25-R-02 | TYPE-25-02 |
| TYPE-25-R-03 | TYPE-25-05 |
| TYPE-25-R-04 | TYPE-25-01, TYPE-25-04, TYPE-25-05 |
| TYPE-25-R-05 | TYPE-25-06 |
| TYPE-25-R-06 | TYPE-25-05 |
| TYPE-25-R-07 | TYPE-25-05, TYPE-25-06 |
| TYPE-25-R-08 | TYPE-25-06 |
| TYPE-25-R-09 | TYPE-25-06 |
| TYPE-25-R-10 | TYPE-25-02, TYPE-25-04 |
| TYPE-25-R-11 | TYPE-25-01, TYPE-25-02, TYPE-25-03 |
| TYPE-25-R-12 | TYPE-25-06 (reported, not gated) |
| TYPE-25-R-13 | TYPE-25-04 |

## Verification
Each story's gate is in its detailed plan. Every story's PR runs the full unit suite with the switch off,
so the recursive engine is unchanged until TYPE-25-06; from TYPE-25-05 on, also an opt-in run switch-on.
