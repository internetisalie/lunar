---
id: "MAINT-67"
title: "67: Edit Fan-Out Through Declared Types"
type: "feature"
status: "planned"
priority: "high"
parent_id: "MAINT"
folders:
  - "[[features/maint/requirements|maint]]"
---

# MAINT-67: Edit Fan-Out Through Declared Types

## Overview
An edit to a file invalidates every unpinned snapshot that recorded the file as a source
(`LuaSourceSetTracker`, MAINT-63). A reader that recorded it because it resolved a LuaCATS type the
file declares (`LuaTypeManager.resolveType`) is rebuilt even when the edit, inside a function body,
leaves that type unchanged. This item records such reads as *door reads*: the name, a digest of a
canonical encoding of the answer, and the sources the answer consumed. When one of those sources changes, the tracker
re-resolves the name and keeps the snapshot if the digest is unchanged (design §1, *Target State*).

Goal (v0.21.22): every type-corpus file's snapshot builds in under 250 ms, cold and after an edit.
This item removes the declared-type share of the edit fan-out. The rest is out of scope below.

## Evidence
The four-member sweep (luals, opensmce, factoryplanner, druid) at the base and with the prototype,
and the probes that bound what each channel can recover, are risks DR-01 to DR-03. luals, whose
fan-out is through declared types, gains most; factoryplanner does not move, because its fan-out is
cycle reads of the edited file's in-progress build (risks DR-02).

Related: [[MAINT-69]] (index lookups; its design §3.2 makes the answering-file URL counters
load-bearing, and this item keeps them as the trigger for re-verification, design §3.4);
[[MAINT-66]] (cycle answers read from half-built results).

## Scope
- In scope: reads made inside `LuaTypeManagerImpl.resolveType` (class, unhosted class, alias and
  method materialization, and the index lookups they make), and the per-source term of an unpinned
  snapshot's churn dependency for those reads.
- Out of scope: reads of another file's inferred snapshot — `getModuleType`, `typeOfGlobalIn`,
  `LuaExpectedCallbackResolver.functionTypeOf` — which stay raw sources (risks Debt *Inferred
  reads*, [[MAINT-71]]); reads of a build still in progress on the thread, which is factoryplanner's
  residue (risks Debt *Cycle reads*, [[MAINT-70]]); the pinned branch (TYPE-11), except that a door-read
  project file still denies a pin (MAINT-67-04); own-build cost (druid, [[MAINT-68]]).

## Functional Requirements

| ID | Requirement | Priority | Status | Description |
|----|-------------|----------|--------|-------------|
| MAINT-67-01 | **An edit that leaves a declared type unchanged keeps the reader** | M | Not Implemented | A snapshot that consumed file F only through `resolveType` answers is kept after an edit to F when every such answer it consumed has the same digest (design §3.3) after the edit. |
| MAINT-67-02 | **No stale reader** | M | Not Implemented | A snapshot is rebuilt when a `resolveType` answer it consumed changes: a field's type, a field renamed, a method added, a declared return type, an alias target, a referenced class's field, an inherited field, the door class's parent, a type parameter's position, a method generic's bound, a captured generic parameter, a method's parameter name, `:`/`.` form and optional marker, the shape of a generic field (array, union, `table<K, V>`, table literal, function parameters), and the same through a module whose snapshot was served warm. Answers differing in any component design §3.3 encodes have different digests, including names whose Java `hashCode()` is equal. The settled type equals the type after a full rebuild. |
| MAINT-67-03 | **Unknown stays conservative** | M | Not Implemented | A covered source that cannot be identified gives the snapshot no tracker; a door abandoned by an exception reports its sources as raw sources; a file that answers a covered lookup and is a source of no door read is a raw source, and so is one that answers it but is not among the file ids the lookup recorded, whatever door read lists it. A door read that cannot be re-verified counts as changed (design §3.4). |
| MAINT-67-04 | **A door-read project file denies a pin** | M | Not Implemented | `LuaTypesSnapshot.isPinnable` answers `false` for a frame whose covered sources include a file that is not provisioned. |
| MAINT-67-05 | **Existing channels unchanged** | M | Not Implemented | Every MAINT-63 and MAINT-69 test and every `TypeEleven*Test` passes; the only edits to them are those design §2.7 lists. |
| MAINT-67-06 | **Fewer edit misses on the four measured members** | M | Not Implemented | With the function-body edit, the higher edit-miss count of two sweeps at this item's commit is below the lower count of two sweeps at the base commit. Margin and counts: risks DR-01. |
| MAINT-67-07 | **Fewer timeouts** | M | Not Implemented | The higher timeout count of the same two change sweeps is at least 13 below the lower base timeout count. |
| MAINT-67-08 | **Checking is cheap** | S | Not Implemented | The higher cold-miss count of the same two change sweeps is at most the lower base cold-miss count plus 4. |
| MAINT-67-09 | **luals' declared-type fan-out goes** | M | Not Implemented | The higher luals edit-miss count of the same two change sweeps is at most the lower base luals count minus 7 (14 at the measured base of 21). Margin: risks DR-01. |

## Test Cases
TC 1 to TC 4, TC 6, TC 8 to TC 11, TC 14 and TC 16 to TC 22 are methods of
`net.internetisalie.lunar.type.LuaTypeDoorReadTest` (design §2.7); TC 15 of `LuaTypeFingerprintTest`; TC 7 is a method of `TypeElevenIncompleteFrameDecisionTest`; TC 12 of
`LuaTypeSourceRecorderTest`; TC 23 of `LuaTypeDoorReadPinnedTest`, which extends
`TypeElevenDefinitionLibraryTestCase` (design §2.7). Files are added with `myFixture.addFileToProject`; "kept" is
`assertSame` with the earlier snapshot. "Settled equals rebuilt" is: read the type, call
`forceFullRebuild()`, read it again, and assert the two are equal. `classText` is
`---@class D67\n---@field n number\nlocal D67 = {}\n---@return number\nfunction D67:get()\n  return 1\nend\nreturn D67\n`.

| # | Requirement | Given (input) | When (action) | Then (expected) |
|---|-------------|---------------|---------------|-----------------|
| 1 | MAINT-67-01 | `cls.lua` = `classText`; `use.lua` = `---@type D67\nlocal o\nlocal y = o.n\nprint(y)\n`; the type of `y` is `number`. Premises, asserted: `cls.lua`'s URL is in `use`'s frame `coveredUrls` and not in its `urls`; its `doorReads` hold a read named `D67` | `insertInFunctionBody(cls, "local _ = 0; ")`, then read `use` | `use` is kept |
| 2 | MAINT-67-02 | TC 1's files | `replaceText(cls, "---@field n number", "---@field n string")` | settled equals rebuilt; the type of `y` is `string` |
| 3 | MAINT-67-02 | `cls.lua` = `classText`; `use.lua` = `---@type D67\nlocal o\nlocal z = o:extra()\nprint(z)\n`; `z` is `undefined` | `append(cls, "---@return string\nfunction D67:extra() return '' end\n")` | settled equals rebuilt; `z` is `string` |
| 4 | MAINT-67-02 | `cls.lua` = `classText`; `use.lua` = `---@type D67\nlocal o\nlocal r = o:get()\nprint(r)\n`; `r` is `number` | `replaceText(cls, "---@return number", "---@return string")` | settled equals rebuilt; `r` is `string` |
| 5 | MAINT-67-05 | the suites of design §2.7, and the full unit suite | run them | all pass. `LuaSourceChangeTrackerTest`'s MAINT-63 TC 2 is the inferred-read case (a `require`d module's field), which stays a raw source |
| 6 | MAINT-67-02 | `ali.lua` = `---@alias A67 number\nlocal A67\n`; `use.lua` = `---@type A67\nlocal v\nprint(v)\n` | `replaceText(ali, "---@alias A67 number", "---@alias A67 string")` | settled equals rebuilt, and differs from the type before the edit |
| 7 | MAINT-67-04 | the file `provisionedFile()` installs; a `SourceFrame()` whose `coveredUrls` hold the URL of project file `door.lua` = `---@class Door\n` | `isPinnable(that library file, the frame)` | `false` |
| 8 | MAINT-67-02 | `cls.lua` = `---@class D67\n---@field other O67\nlocal D67 = {}\nreturn D67\n`; `other.lua` = `---@class O67\n---@field k number\nlocal O67 = {}\nreturn O67\n`; `use.lua` = `---@type D67\nlocal o\nlocal p = o.other\nlocal w = p.k\nprint(p)\nprint(w)\n`; `p` is `O67`, `w` is `number` | `replaceText(other, "---@field k number", "---@field k string")` | settled equals rebuilt; `w` is `string` |
| 9 | MAINT-67-02 | `cls.lua` = `---@class D67 : B67\nlocal D67 = {}\nreturn D67\n`; `base.lua` = `---@class B67\n---@field b number\nlocal B67 = {}\nreturn B67\n`; `use.lua` = `---@type D67\nlocal o\nlocal u = o.b\nprint(u)\n`; `u` is `number` | `replaceText(base, "---@field b number", "---@field b string")` | settled equals rebuilt; `u` is `string` |
| 10 | MAINT-67-02 | `cls.lua` = `classText`; `mod67.lua` = `---@type D67\nlocal o\nreturn { v = o.n }\n`; `req67.lua` = `local m = require("mod67")\nlocal y = m.v\nprint(y)\n`. Read `mod67` first, then `req67`; `y` is `number` | `replaceText(cls, "---@field n number", "---@field n string")` | settled equals rebuilt; `y` is `string` |
| 11 | MAINT-67-03 | `f.lua` = `local x = 1\n`; a `SourceFrame()` whose `coveredUrls` hold `unidentified:consumed-file` | `LuaTypesSnapshot.churnDependencyFor(f, the frame)` | `PsiModificationTracker.MODIFICATION_COUNT` |
| 12 | MAINT-67-03 | a frame opened with `LuaTypeSourceRecorder.recording` | inside it, `recordingDoor { report(listOf("file:///x67.lua")); throw IllegalStateException() }`, caught | the outer frame's `urls` hold `file:///x67.lua` |
| 13 | MAINT-67-06 to -09 | implementation plan *Sweep*, twice at the base commit and twice at this item's commit | count edit rows, cold rows, timeouts and luals edit rows over each complete `sweep.jsonl` | MAINT-67-06, -07 and -09 hold for the higher change count against the lower base count; MAINT-67-08's comparison is reported |
| 14 | MAINT-67-03 | `a67.lua` = `---@class K67\nlocal K67 = {}\n`; `b67.lua` = `---@class K67\nlocal K67b = {}\nlocal function g()\n  return 1\nend\n`; `f67.lua` = `local x = 1\n`. A `SourceFrame()` with `coveredLookups` = `{LuaIndexLookup(CLASS_NAME/ALL/K67, emptyList())}`, `coveredUrls` = `{a67}`, `doorReads` = `{LuaDoorRead("K67", LuaTypeDigest(0, 0), {a67: its current count})}`; `tracker = trackerFor(f67, frame)`, count `c0` | `insertInFunctionBody(b67, "local _ = 0; ")` | `tracker.modificationCount` differs from `c0` |
| 23 | MAINT-67-03 | `installDefinitionLibrary("luassert", …)` with `lib.lua` = `---@meta\n\n---@class K12\n---@field f number\nlocal K12 = {}\nreturn K12\n` and `alpha.lua` = `---@type K12\nlocal k = nil\nlibVal = k.f\n`; build `alpha`'s snapshot and assert its churn dependency is the library generation tracker (pinned). Then `shared.lua` = `---@class K12\n---@field f string\nlocal K12x = {}\n---@class Z23\n---@field z number\nlocal Z23 = {}\n`, wait for indexes, `reader.lua` = `local v = libVal\n---@type Z23\nlocal z\nlocal w = z.z\nprint(v, w)\n`; `s0` = reader's snapshot. Premises: its frame holds a `CLASS_NAME/ALL/K12` lookup with one file id; a door read `Z23` lists `shared.lua`; `shared.lua` is not in `frame.urls`. `before` = the types of `v` and `w` | `replaceText(shared, "---@field f string", "---@field f boolean")` | reader's snapshot is not `s0` (`assertNotSame`); the types of `v` and `w` equal `before` (`[number, number]`). Not compared with `forceFullRebuild()`: that unpins `alpha` (TYPE-11), so `v` becomes `boolean` with or without the rule |
| 15 | MAINT-67-02 | `LuaTypeFingerprintTest`: pairs of types built with their constructors, each pair differing in one component — class `name`, `superTypes`, a member's key, type, visibility and description, `typeParameters` (`[T, U]` against `[U, T]`), `typeArguments`, a `methodTemplates` key and value; a function's parameter name, type, `isOptional`, `isVararg`, `returnType`, `typeParameters`, `declaredSignature`, `implicitSelf`, `countsArguments`; alias name and target; union arms; array element; generic name, bound, capture; parameterized base and arguments; table-literal members; an array against an alias. Hash-equal names: member key `id`/`jE`, reference and class names `Aa`/`BB`, primitive `ab`/`bC`. Controls: two separately built equal classes; `number\|string` against `string\|number`; `of(null)` twice; a class whose member is itself, built twice | `LuaTypeFingerprint.of` of each side (a flag pair gives both sides the same parameter `x: number`) | each pair's digests differ; each control's are equal, and the self-referencing class terminates |
| 16 | MAINT-67-02 | (a) `cls.lua` = `---@class D67\n---@field id number\nlocal D67 = {}\nreturn D67\n`; `use.lua` = `---@type D67\nlocal o\nlocal y = o.id\nprint(y)\n`; `y` is `number`. (b) `cls.lua` = `---@class D67\n---@field n Aa\nlocal D67 = {}\nreturn D67\n`; `aa.lua` = `---@class Aa\n---@field q number\nlocal Aa = {}\nreturn Aa\n`; `bb.lua` the same with `BB` and `string`; `use.lua` = `---@type D67\nlocal o\nlocal p = o.n\nlocal w = p.q\nprint(p)\nprint(w)\n`; `w` is `number` | (a) `replaceText(cls, "---@field id number", "---@field jE number")`; (b) `replaceText(cls, "---@field n Aa", "---@field n BB")` | settled equals rebuilt; (a) `y` is `undefined`; (b) `w` is `string` |
| 17 | MAINT-67-02 | `cls.lua` = `---@class D67 : P1\nlocal D67 = {}\nreturn D67\n`; `p1.lua` = `---@class P1\n---@field b number\nlocal P1 = {}\nreturn P1\n`; `p2.lua` the same with `P2` and `string`; `use.lua` = `---@type D67\nlocal o\nlocal u = o.b\nprint(u)\n`; `u` is `number` | `replaceText(cls, "---@class D67 : P1", "---@class D67 : P2")` | settled equals rebuilt; `u` is `string` |
| 18 | MAINT-67-02 | `g67.lua` = `---@class G67<T>\n---@field a T[]\n---@field u T\|number\n---@field t table<string, T>\n---@field r { k: T }\n---@field f fun(x: T, y: number)\nlocal G67 = {}\nreturn G67\n`; `use.lua` = `---@type G67<boolean>\nlocal o\nlocal a = o.a\nlocal u = o.u\nlocal t = o.t\nlocal r = o.r\nlocal rk = r.k\no.f(true, 1)\nlocal f = o.f\nprint(a, u, t, rk, f)\n` | in turn, by `replaceText` on the whole `---@field` line: `a T[]` → `a T[][]`, `u T\|number` → `u T\|string`, `t table<string, T>` → `t table<number, T>`, `r { k: T }` → `r { j: T }`; then `f fun(x: T, y: number)` → `f fun(x: T, y: string)`; then `f fun(x: T, y: string)` → `f fun(x: T, ...: string)` | after each of the first four edits, the type of `a`, `u`, `t` and `rk` respectively is settled equal to rebuilt and differs from before that edit; after the fifth, `use`'s error messages equal those after `forceFullRebuild()` and differ from before it; after the sixth, `f`'s type is settled equal to rebuilt and differs from before it (a function renders as `fun(x, y)`, without parameter types, and a table literal as `{ ... }`, so those two are observed through a call's errors and a member read) |
| 19 | MAINT-67-02 | `box.lua` = `---@class Box67<T, U>\n---@field a T\nlocal Box67 = {}\nreturn Box67\n`; `sub.lua` = `---@class Sub67<X> : Box67<X, string>\nlocal Sub67 = {}\nreturn Sub67\n`; `use.lua` = `---@type Sub67<number>\nlocal o\nlocal a = o.a\nprint(a)\n`; `a` is `number` | `replaceText(box, "---@class Box67<T, U>", "---@class Box67<U, T>")` | settled equals rebuilt; `a` is `string` |
| 20 | MAINT-67-02 | `cls.lua` = `---@class D67\nlocal D67 = {}\n---@generic T : number\n---@param v T\n---@return T\nfunction D67:echo(v) return v end\nreturn D67\n`; `use.lua` = `---@type D67\nlocal o\nlocal r = o:echo("x")\nprint(r)\n`; `before` = the messages of `use`'s `getErrors()` | `replaceText(cls, "---@generic T : number", "---@generic T : string")` | `use`'s error messages equal those after `forceFullRebuild()`, and differ from `before` |
| 21 | MAINT-67-02 | `cls.lua` = ``---@class D67\nlocal D67 = {}\n---@generic T\n---@param c `T`\n---@return T\nfunction D67:make(c) end\nreturn D67\n``; `w67.lua` = `---@class W67\n---@field w number\nlocal W67 = {}\nreturn W67\n`; `use.lua` = `---@type D67\nlocal o\nlocal m = o:make("W67")\nprint(m)\n`; `before` = the type of `m` | ``replaceText(cls, "---@param c `T`", "---@param c T")`` | `m` is settled equal to rebuilt and differs from `before` |
| 22 | MAINT-67-02 | `cls.lua` = `---@class D67\nlocal D67 = {}\n---@param x number\nfunction D67:put(x) end\nreturn D67\n`; `use.lua` = `---@type D67\nlocal o\nlocal g = o.put\no:put()\no.put()\nprint(g)\n` | in turn: (1) `---@param x number\nfunction D67:put(x)` → `---@param y number\nfunction D67:put(y)`; (2) `function D67:put(y)` → `function D67.put(y)`; (3) `---@param y number` → `---@param y? number` | (1) `g` is settled equal to rebuilt and differs from before; (2) and (3) each: `use`'s error messages equal those after `forceFullRebuild()` and differ from before the edit |

### Mutation checks
Each was run against the prototype, one at a time, with the test classes of implementation plan
Phase 1's exit criteria (risks DR-05).

| # | Mutation | Turns red |
|---|----------|-----------|
| 1 | design §3.1 step 1 sets `d = -1` (every frame raw) | TC 1: its `urls` premise; with that premise disabled, its `assertSame` |
| 2 | `sameAnswer` always answers `true` | TC 2, TC 3, TC 4, TC 6, TC 8, TC 9; MAINT-69 TC 10 |
| 3 | `LuaTypeFingerprint`'s class encoding omits `localMembers` | TC 2, TC 3, TC 4, TC 8, TC 9, TC 10, TC 15, TC 16, TC 18; MAINT-69 TC 10 |
| 4 | `LuaTypeFingerprint`'s function encoding omits `returnType` | TC 4, TC 15 |
| 5 | `isPinnable` drops its `coveredUrls` clause | TC 7 |
| 6 | `trackedLookups` step 4 passes `sources` in place of `coveredAnswerUrls` | TC 1's `assertSame` |
| 7 | `SourceFrame.absorb` drops `doorReads` | TC 10 |
| 8 | `trackerFor` drops design §3.5 step 1 | TC 11 |
| 9 | `recordingDoor` reports nothing on an exception | TC 12 |
| 10 | `trackedLookups` drops step 5's `sources.addAll` | TC 14 |
| 11 | `LuaTypeFingerprint.of` returns `LuaTypeDigest(h, 0)` where `h` is the `listOf(...).hashCode()` composition of the same components | TC 15 (hash-equal names), both TC 16 methods |
| 12 | the class encoding omits `superTypes` | TC 15, TC 17 |
| 13 | a parameter's encoding omits its type | TC 15, TC 18 |
| 14 | the class encoding omits `typeParameters` | TC 15, TC 19 |
| 15 | the class encoding omits `methodTemplates` | TC 15, TC 20 |
| 16 | the union encoding omits its arms | TC 15, TC 18 |
| 17 | the array encoding omits its element | TC 15, TC 18 |
| 18 | the parameterized encoding omits its arguments | TC 15, TC 18 |
| 19 | the table-literal encoding omits its members | TC 15, TC 18 |
| 20 | the generic encoding omits its bound | TC 15, TC 20 |
| 21 | the class encoding omits `typeArguments` | TC 15 (no end-to-end fixture: risks Risk 1.1) |
| 22 | the generic encoding writes no name | TC 15, TC 19 (the names in `typeParameters`) |
| 23 | the class encoding writes no name | TC 15 |
| 24 | a member's encoding omits its key | TC 15, TC 16, TC 18 |
| 25 | a member's encoding omits its type | TC 2, TC 4, TC 8, TC 9, TC 10, TC 15, TC 16, TC 18, TC 22 |
| 26 | a member's encoding omits its visibility | TC 15 |
| 27 | a member's encoding omits its description | TC 15 |
| 28 | a method template's encoding omits its key | TC 15 |
| 29 | a parameter's encoding omits its name | TC 15, TC 22 |
| 30 | a parameter's encoding omits `isOptional` | TC 15, TC 22 |
| 31 | a parameter's encoding omits `isVararg` | TC 15 |
| 32 | the function encoding omits `typeParameters` | TC 15 |
| 33 | the function encoding omits `declaredSignature` | TC 15 |
| 34 | the function encoding omits `implicitSelf` | TC 15 |
| 35 | the function encoding omits `countsArguments` | TC 15 |
| 36 | the alias encoding writes no name | TC 15 |
| 37 | the alias encoding omits its target | TC 6, TC 15 |
| 38 | the generic encoding omits `capture` | TC 15 |
| 39 | the parameterized encoding omits its base | TC 15 |
| 40 | the primitive encoding writes no name | TC 15, TC 18, TC 20 |
| 41 | the reference encoding writes no name | TC 2, TC 4, TC 6, TC 8, TC 9, TC 10, TC 15, TC 16, TC 17, TC 18 |
| 42 | `trackedLookups` drops `sources.addAll(newlyAnswering)` (design §3.5 step 5) | TC 23 |

## Acceptance Criteria
- [ ] TC 1 to TC 12 and TC 14 to TC 23 pass, and each mutation above turns its tests red.
- [ ] On the recorded sweeps, MAINT-67-06, -07 and -09 hold; MAINT-67-08's comparison is recorded,
  and a miss of it is named in the PR without blocking the item (a Should).
- [ ] `ktlintCheck` and the full unit suite pass.

## Non-Functional Requirements
- The re-verification (design §3.4) runs inside the caller's read access with an empty frame stack,
  queries no index while `LuaDoorState`'s monitor is held, and builds no snapshot.
- No new field holds a `Project`, `PsiFile`, `PsiElement` or `VirtualFile`; frames and door reads hold
  `String` URLs, `Long` counts and `LuaTypeDigest` values (two `Long`s) only (engineering contract §4).

## Dependencies
[[MAINT-63]] and [[MAINT-69]] (the tracker this extends), at BUG-125 (`4a791d5b`) or later: covered
lookups are verified through `lookupTerm` by `LuaIndexLookup.fileIds`, compared exactly. Split from
this item: [[MAINT-70]] (cycle reads)
and [[MAINT-71]] (inferred reads).

## See Also
- Design: [design.md](design.md)
- Plan: [implementation-plan.md](implementation-plan.md)
- Risks: [risks-and-gaps.md](risks-and-gaps.md)
