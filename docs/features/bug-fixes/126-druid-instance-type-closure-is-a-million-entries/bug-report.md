---
id: "BUG-126"
title: "druid's `druid_instance.lua` converts every class once per `require`, so its type graph is nine times its size"
type: "bug"
parent_id: "BUG"
status: "todo"
priority: "high"
folders:
  - "[[features/bug-fixes|bug-fixes]]"
---

# BUG-126: druid's `druid_instance.lua` converts every class once per `require`

## 1. Reproduction
The corpus member `druid` (`tooling/corpus/type-corpus.json`): `Insality/druid` at commit
`3eeb5c7ab701bd99503cc83ff5aa49cbeffbea24`, root `druid`, target LuaJIT 2.1, definition libraries as
the manifest provisions them. Copy the root into a light fixture as `LuaSnapshotCostSweepTest` does and
read `LuaTypesSnapshot.forFile(file).getErrors()` on `druid/system/druid_instance.lua` (818 lines), with
`LuaSnapshotBuildMeter` recording the file's own build. Read it once cold, then append `"\n"` to its
document six times, committing and reading after each.

## 2. Expected vs Actual Behavior
**Expected.** The file's own build is under 250 ms cold and after an edit (the v0.21.23 goal), and its
graph is in proportion to the file.

**Actual.** Measured on `7dbf50ec`, builder `libvirt`, GoLand 2026.2.3 test platform, with the
throwaway probe of §3 (one JVM; the cold read is the JVM's first and includes JIT warm-up):

| Measure | Value |
|---|---|
| graph nodes | 328 467: 110 348 variables, 109 058 values, 46 lazy values, 109 015 uses |
| closure (`closureSize`) | 223 993 |
| pair attempts (`pairAttemptCount`) | 133 567 |
| own build, cold | 1 540–2 075 ms over four JVMs |
| own build, each of 6 reads after an edit | 1 192–1 735 ms |
| `checkTypes` share of an after-edit own build | 613–1 138 ms |
| findings | 137, digest `-2096489446` on every read |

BUG-96 Part 3 (`caf54ba2`) took the closure from 1 185 540 to 223 993 and the findings from 140 to
137; the figures above are what remains.

## 3. Histogram (executed)
A throwaway light-fixture probe (§1's setup, not committed) read the snapshot's graph through a
temporary test-only accessor and grouped every cluster representative by the size of its up- and
down-set.

| set size | up-sets | down-sets |
|---|---|---|
| 0 | 909 | 1 013 |
| 1–10 | 108 884 | 108 779 |
| 11–100 | 33 | 33 |
| 101–1 000 | 0 | 1 (`M`, line 28: 187 entries) |

**No variable fans out.** The largest up-set holds 26 entries and the largest down-set 187; the
biggest value (`local M = {}`, line 28) is in 63 up-sets. The closure is breadth, not depth: 109 028
down-set entries and 109 367 up-set entries belong to variables anchored on the `LuaFile` element,
which is where `LuaGraphType`'s class conversions anchor their synthetic nodes
(`graph.firstNodeElement()`). Each such variable holds one value and one use.

Counters added to the conversion code (same probe) attribute them:

| source of variables | count |
|---|---|
| canonical class conversions (`variable()` while `sharedBuildDepth > 0`) | 97 847 |
| per-annotation overlay members (`overlayClass`) | about 8 200 |
| per-overlay declared parameters (`overlayParameter`) | 3 238 |
| per-edge clones of shared nodes (`cloneFor`) | 100 |

`LuaGraphType.canonicalClass` ran 1 099 times for 51 class names: `druid.container` 36 times,
`druid.component` 36, `druid.layout` 35, `druid.text` 33, every `druid.*.style` class 23 times. 1 098
of the 1 099 conversions descend from `LuaTypesVisitor.modelRequireCall`.

## 4. Root cause
**The closure is an artefact of the conversion, not of the code.** BUG-96 Part 3 converts each
`@class` once per graph and gives each annotation an overlay of that conversion. The once-per-graph
cache is `LuaTypeGraph.sharedClasses`, an `IdentityHashMap<LuaClassType, SharedClass>`
(`LuaTypeGraph.kt:138`), read by `sharedClass`/`putSharedClass` (`:159`, `:161-166`) from
`LuaGraphType.canonicalClass` (`LuaGraphType.kt:459-475`). It assumes one `LuaClassType` instance per
class name in a graph, and a required module breaks that assumption:

1. `modelRequireCall` (`LuaTypesVisitor.kt:1006`) converts `resolveModule(name)`'s type with
   `LuaGraphType.fromLuaType`.
2. A module whose file has no stub export string is typed from its own snapshot:
   `LuaTypeManagerImpl.getModuleType` (`LuaTypeManagerImpl.kt:315-318`) returns
   `snapshot.graphTypeToLuaType(...)`.
3. `LuaTypesSnapshot.tableToLuaType` (`LuaTypes.kt:196-212`) builds a new `LuaClassType` placeholder
   for every class-named table it reaches, so each module's type is a fresh tree of every class its
   export reaches: `druid.text` reaches `druid.instance`, whose `new_*` methods reach every component
   class and its style class.
4. `canonicalClass` misses on each fresh instance and converts the whole tree again.

druid_instance.lua requires about two dozen component modules, so every class is converted 22–36
times. The repeats are an artefact of the cache key, not of druid's code. They are not inert,
though: removing them moves findings elsewhere in the corpus (§5).

## 5. Prototype (executed)
Keying `sharedClasses` by `LuaClassType.name` instead of by instance (§6's change) was measured with
the §3 probe on `7dbf50ec`. Both columns ran with the probe's counters in place:

| druid_instance.lua | base | prototype |
|---|---|---|
| graph nodes | 328 467 | 36 825 |
| canonical conversions | 1 099 | 92 (48 names) |
| closure | 223 993 | 28 503 |
| pair attempts | 133 567 | 28 259 |
| own build, cold | 1 540–2 075 ms | 694–768 ms |
| own build, after an edit (6 reads) | 1 192–1 735 ms | 519–708 ms |
| `checkTypes`, after an edit | 613–1 138 ms | 74–114 ms |
| findings | 137, digest `-2096489446` | 137, digest `1710267523` |

On this file the findings keep their 137 offsets and severities. Four HYPOTHESIS messages lose copy
arms (offsets 7194, 10724, 16837, 17727: *`fun(style?) | fun(style?) | fun(style?) | fun(style?) |
fun(style?) is not assignable to fun(style?)`* becomes *`fun(style?) | fun(style?) is not assignable
to fun(style?)`*), the display class of BUG-96 §8.8.

In the type-corpus sweep the file's own build after an edit is 177–180 ms; its read still times out on
dependency rebuilds (MAINT-70). Net sweep misses fall from 144 and 155 to 136 and 127 (DR-3).

**Across the corpus the prototype changes findings in both directions** (DR-4): 32 files' cold
findings differ in location or severity, in druid, factoryplanner, gitsigns, luals and opensmce.
Over those cold reads it removes 75 ERROR rows and adds 47. Some removals are union renderings of a
class against itself (gitsigns `sign_renderer.lua`, *`Gitsigns.Signs | { ... } is not assignable to
Gitsigns.Signs`*); some additions look false (factoryplanner `ui/main/production_box.lua` line 37,
`local factory = factory_list.add_factory(...)`, gains *`Factory is not assignable to District | nil`*
and three ERROR *Missing required field* rows). None is traced.

## 6. Fix strategy (not yet plannable)
**The candidate.** In `src/main/kotlin/net/internetisalie/lunar/lang/psi/types/LuaTypeGraph.kt`,
`sharedClasses` becomes `HashMap<String, SharedClass>`; `sharedClass(type)` reads
`sharedClasses[type.name]` and `putSharedClass(type, shared)` writes `sharedClasses[type.name] = shared`.
A test-only meter `internal fun sharedClassCount(): Int = sharedClasses.size` on `LuaTypeGraph`, exposed
as `@TestOnly internal fun sharedClassCount()` on `LuaTypesSnapshot` beside `closureSize()`
(`LuaTypes.kt:114-115`), backs TC-01. The prototype's diff is kept outside the repository.

**Why it is not planned to the bar.** The premise that the per-`require` copies are inert is refuted
(DR-4): with a name key the first instance converted in a graph supplies every later instance's member
types, and a placeholder carries its dependency's inferred member types over the declared ones
(`LuaTypes.kt:204-211`). The copies also kept each required module's class tree apart, as BUG-96 §8.3
role 2 describes for nested conversions. Which of the two moves each finding, and whether the
added ERRORs are false, decides between three designs (Gap 2.1 in `risks-and-gaps.md`):

1. the name key as above, with each changed finding classified as BUG-96 §8.6 did;
2. a name key that prefers the nominal class (`LuaTypeManagerImpl.resolveType`) over any placeholder,
   so the shared conversion holds declared member types;
3. no change to the key, and `getModuleType` reusing one placeholder per class name within a build.

**DR-5 measured designs 3 and 2; neither qualifies.** Bar: `druid_instance.lua` closure within 2× of
design 1's 28 503, and zero changed findings against DR-4's base dump.

| `druid_instance.lua` probe / sweep | base | design 1 | design 3 | design 2 |
|---|---|---|---|---|
| closure / pair attempts | 223 993 / 133 567 | 28 503 / 28 259 | 42 617 / 42 879 | 37 087 / 42 116 |
| own build after edit, 6 edits | 1 192–1 735 ms | 519–708 ms | 353–511 ms | 396–619 ms |
| own findings, digest | 137, -2096489446 | changed | 137, unchanged | 138, changed |
| sweep misses | 144 / 155 | 136 / 127 | 145 | 136, plus `testM00bFallo` `StackOverflowError` |
| reads with changed findings (cold / edit) | — | 41 / 32 | 9 / 5 | 70 / 67 |
| ERROR rows removed / added (all reads) | — | DR-4 | 8 / 5 | 46 / 578 |

Design 3 meets the cost bar (1.5×) and changes the fewest findings. Its ERROR changes, traced in full:

- **Removed, right** (4 rows, cold and edit): gitsigns `lua/gitsigns/sign_renderer.lua` offsets 2003,
  2042 (line 79) and 3215, 3297 (lines 116–117), `Gitsigns.Signs | Gitsigns.Signs | { ... } is not
  assignable to Gitsigns.Signs`. The arguments are `Signs.new()` results (lines 9–10), declared
  `--- @return Gitsigns.Signs` (`signs.lua:159`) and passed to `--- @param signs Gitsigns.Signs` (line 72).
- **Added, wrong** (5 rows, cold): luals `script/vm/compiler.lua` lines 1277, 1281, 1502 and 1694,
  `Missing required field 'safe'`. The field is declared optional, `---@field safe? boolean`
  (`compiler.lua:18`); the shared placeholder loses the `?`.

Its other changes are HYPOTHESIS or message-only. Example: druid `druid/druid.lua` line 1662 swaps a
union of five identical `fun(component)` types for `Too many arguments`.

Design 2 resolves the nominal class from inside the graph build. That re-enters the type manager,
overflows the stack on fallo, and adds 578 ERRORs. Sample: druid `druid/extended/slider.lua` line 43,
`druid.component | druid.slider is not assignable to druid.slider`, is wrong. The argument is the
slider itself (`---@class druid.slider: druid.component`, line 22).

**DR-6 measured design 3 with the `?` kept; it fails.**

- **Where the `?` is lost.** `LuaCatsDeclarations.fieldMember` (`LuaCatsDeclarations.kt:52-61`) encodes `safe?` as the type text
  `(boolean) | nil`, a `LuaTypeReference` that resolves to `unknown`. `putGraphMember`
  (`LuaTypes.kt:229-246`) then replaces that member's type with the graph's. In luals, the class copy is
  built while typing `parser/compile.lua`'s module, and that graph writes `getfield.safe = true`
  (`compile.lua:2282`). So `safe` becomes `boolean`, and that copy is shared with the consumer.
- **The fix tried at that spot** keeps `nil` when the declared type text is the optional spelling. The
  five luals `safe` errors are gone and the four gitsigns removals stay. `druid_instance.lua` is
  identical to design 3.
- **The failure.** factoryplanner `ui/main/production_box.lua` gains 41 findings on its cold read
  (27 ERRORs, `Missing required field` at lines 37, 40 and 42), but not on its edit read. The design-3
  run did not show these rows. Design 1 showed the same rows.

Cold and edit reads of unchanged code disagree, so the result depends on read order. The prototype
keeps one class instance per name for the whole project, refreshed on each PSI change, rather than
one per snapshot. The first module typed anywhere then supplies every later consumer's copy. That
scoping is unresolved, and this bug stays `todo`.

## 7. Test strategy
These hold for any of §6's designs, since each converts a class once per graph.

**TC-01** (new `src/test/kotlin/net/internetisalie/lunar/lang/types/LuaSharedClassPerNameTest.kt`,
light fixture). Files added with `myFixture.addFileToProject`:

- `gadget.lua`: `---@class Gadget` / `local G = {}` / `function G:spin() return 1 end` / `return G`
- `holder.lua`: `---@class Holder` / `---@field gadget Gadget` / `local H = {}` /
  `function H:get() return self.gadget end` / `return H`
- `use.lua`: `local H = require('holder')` / `local G = require('gadget')` / `return H, G`

In EDT + read action, read `LuaTypesSnapshot.forFile(use)`, call `getErrors()`, and assert
`sharedClassCount() == 2`. Mutation: the identity key. Executed (DR-1): the name key passes, the
identity key fails with `expected:<2> but was:<3>`. The fixture reaches the mutation because
`holder.lua`'s module type is built from its snapshot and carries its own `Gadget` placeholder through
the `gadget` field, while `require('gadget')` brings a second one.

**TC-02** (gate, run with the §3 probe and recorded in the PR; not committed, since the druid member is
fetched only for the opt-in sweeps). On druid_instance.lua, `closureSize() <= 30 000` (prototype
28 503, base 223 993) and `pairAttemptCount() <= 30 000` (prototype 28 259, base 133 567). Mutation:
the identity key gives the base values. Both meters are identical on every read of a run.

**Findings gate.** Whatever DR-5 selects, every finding that differs from the base in the sweep dumps
of DR-4 is classified in this report before the fix lands.

## 8. Related
- [[BUG-96]] §8: introduced the once-per-graph conversion this bug's cache key defeats.
- BUG-97: the checker frames this file shared with `compile.lua`; with the prototype the file's
  `checkTypes` is under 120 ms.
- MAINT-70: rebuilds of readers built inside another file's in-progress build (the 36 dependency
  builds of a cold read).
- MAINT-68: `druid/druid.lua`'s first build.

## Parked

Parked after DR-6 (2026-12-04). One untested step remains: scope the shared class instance per
snapshot, as design 3 specifies, rather than per project as the prototype did. If the cold and edit
reads of `production_box.lua` then agree, and nothing else moves against the design-3 dump, that is
the fix. TYPE-25-05 removes the cause outright: under linked lookups, a `require` reads linked
exports instead of rebuilding the dependency's class types from its snapshot. So pick this up again
only if TYPE-25 slips past the release that needs druid's own build.
