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
| `testCase6ClassMembers` | case 6's `shape.lua` and `square.lua`, as in the probe's `testP04Case6` (`~/.cache/claude-scratch/type-25-02/planprobe/`) | `linkedClass("Square")` has members `area, id, me, name, side`; `id` is `{number}`, `name` is `{F0()->D[{string}]I[{string}]}`, `reader.call(me, 0)` is `{C:Square}` † `P04` | plain union over bases: `id` is `{number\|?field-of-table}` † `P04 plain`; no base inheritance: no `id` or `name` |
| `testCase7StringMethods` | case 7 | `{number}` † `P15` (no off-edge read) | case 7's: dropping the `c:string` want gives `{}` † `P15 dropString`, and 8 off-edge reads are logged |
| `testJoinKeepsOwnUnknown` | `l.lua` = `---@class L` / `local L = {}` / `function L:init(opts)` / `self.items = opts.items` / `self.items = {}` / `end` / `return L` | member `items` is `{T0{}B[]\|?field-of-unknown}` † `P10`: accepted, DR-09 round 2's blinkcmp `provider/list.lua` `R.items` | dropping a known contribution's own `Unknown` atoms gives `{T0{}B[]}` ‡ |
| `testJoinAllUnknownKept` | `m.lua` = `local T = setmetatable({}, {})` / `return T.k`; `n.lua` = `local B = setmetatable({}, {})` / `local T = B:extend()` / `return T.k` | both `{?field-of-table}` († `P10` for `m.lua`) | absorbing an all-`Unknown` contribution when no other is known gives `n.lua` `{}`. `m.lua` alone cannot go red: `T` is the `Call` of the library's `setmetatable`, whose declared `table` return answers `field-of-table` with no join; `n.lua` reaches it through `extend`'s base, one all-`Unknown` contribution |
| `testInheritanceCycleTerminates` | `self.lua` = `local M = {}` / `M.hit = 1` / `setmetatable(M, { __index = M })` / `local o = {}` / `setmetatable(o, { __index = M })` / `local p = o` / `return { a = o.hit, b = p.hit, miss = o.miss }`; `classes.lua` = `---@class A : B` / `local A = {}` / `A.a = 1` / `---@class B : A` / `local B = {}` / `B.b = "s"` / `---@type A` / `local x = A` / `local y = x` / `return { a = x.b, b = y.b, miss = x.miss }` | `self.lua` `{T0{a={number};b={number};miss={};}B[]}`; `classes.lua` `{T0{a={string};b={string};miss={};}B[]}` ‡. The statement form of `setmetatable` adds the base; the expression form is the library's declared `table` return and never reaches R3. The second read goes through another local, as one term read twice is one hole | no early return on a lookup already on the stack: `StackOverflowError` ‡; no `finally` pop: `b={}` in `self.lua` ‡ |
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
    then `local c = {}` / `setmetatable(c, mt)` / `return { a = c("s"), b = c:call2("s"), c = c }`. The
    statement form of `setmetatable` is needed: the expression form is the library's declared `table`.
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
- **Scope:** `LuaLinkState`, the change rule with graph rebuild, the summary and export cutoffs, export versions, `refresh(file)`, `LuaLinkReadTracker`, `compareAndSet` publication (design §3.5); an incremental graph update only behind DR-07, DR-08 and test case 10b. Before relying on 10b step (e), confirm its `ga`/`gb` fixture is order-dependent (DR-05's in-SCC shuffle); if it is not, replace the fixture, or step (e) cannot go red.
- **Size:** M. **Depends on:** TYPE-25-02.
- **DRs before its detailed plan:** DR-07, DR-08.

### TYPE-25-05: Linked lookups behind the switch
- **Scope:** the switch `lunar.types.linkedEngine` and, behind it, `LuaLinkedTypes`, `LuaLinkedTypeConverter`, `refresh()` before the snapshot `CachedValue`, the snapshot dependency under the switch, and the consumers' cross-file reads (design §3.7, §4.1); settles Gap 2.2 and Gap 2.4. `LuaDeclPaths.pathOf`/`find` run a whole walk per call and `declarationsOf` does not catch `StackOverflowError` as the indexer does: cache per file stamp, check the summary's stamp before trusting a path (DR-03), and guard deep files.
- **Size:** L. **Depends on:** TYPE-25-02, TYPE-25-04.
- **DRs before its detailed plan:** none of its own; DR-08 (TYPE-25-04) must have passed.

### TYPE-25-06: Cutover, with the parity gate and deletion
- **Scope:** the parity gate first, then default on, re-recorded corpus baselines, live verification of every surface, and deletion of the switch and the recursive cross-file machinery (design §4.2 to §4.4). It lands as two PRs: the gate with default on, then the deletion.
- **Size:** L. **Depends on:** TYPE-25-03, TYPE-25-05.
- **DRs before its detailed plan:** DR-11 is its acceptance gate, run as its first step.

## Order
```
TYPE-25-01 → TYPE-25-02 ─┬→ TYPE-25-03 ─────────────────────────┐
                         └→ TYPE-25-04 → TYPE-25-05 ────────────┴→ TYPE-25-06
```
TYPE-25-03 and TYPE-25-04 can run in parallel after TYPE-25-02. TYPE-25-05 may start once TYPE-25-04 has landed. Each
story's test cases run in that story (requirements, Owner column): those of TYPE-25-01 to TYPE-25-04 call the summary index
and the linker directly and need no switch. TYPE-25-05 does not need TYPE-25-03; TYPE-25-06's parity gate needs both.

**Stop points.** Each DR's fail action is in its row in [risks-and-gaps](risks-and-gaps.md); these are the ones that halt a
story:
- DR-06 or DR-10 fails: design §3.1 and §3.2 are revisited before TYPE-25-01 is planned in detail.
- DR-04, DR-05 or DR-09 fails: design §3.3 or §3.4 is revisited before TYPE-25-02 is planned in detail.
- DR-07 or DR-08 fails: design §3.1 or §3.5 is revisited before TYPE-25-04 is planned in detail, and TYPE-25-05 waits.
- DR-11 fails: TYPE-25-06 stops before turning the switch on by default, and nothing is deleted.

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
| TYPE-25-R-12 | TYPE-25-06 |
| TYPE-25-R-13 | TYPE-25-04 |

## Verification
Each story's gate is in its detailed plan. Every story's PR runs the full unit suite with the switch off,
so the recursive engine is unchanged until TYPE-25-06; from TYPE-25-05 on, also an opt-in run switch-on.
