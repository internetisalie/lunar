---
id: "BUG-126-risks"
title: "BUG-126: Risks & Gaps"
type: "risk"
parent_id: "BUG-126"
priority: "high"
folders:
  - "[[features/bug-fixes/126-druid-instance-type-closure-is-a-million-entries/bug-report|bug-report]]"
---

# BUG-126: Risks & Gaps

## Critical Risks

### Risk 1.1: the first instance of a class name supplies its member types
- **Impact**: with `sharedClasses` keyed by name, a placeholder built from one dependency's snapshot
  (inferred member types over declared ones, `LuaTypes.kt:204-211`) and the nominal class from
  `LuaTypeManagerImpl.resolveType` share one conversion, whichever a graph converts first. A member
  type that differs between them could move a finding.
- **Likelihood**: measured, DR-3 and DR-4: the fix changes finding digests on 13 cold and 31–33 edit
  reads of five members.
- **Mitigation**: design 3 (DR-5) shares a class only within module typing, which leaves 9 cold and 5 edit reads changed; the chosen fix ships only with every changed finding
  classified.

## Design Gaps

### Gap 2.1: which instance a shared conversion is built from
- **Question**: with one conversion per class name, should it be built from the first instance met
  (a placeholder with a dependency's inferred member types, or the nominal class), from the nominal
  class always, or should `getModuleType` stop handing out several instances?
- **Options**: bug-report §6 designs 1–3.
- **Resolved by**: not resolved. DR-5 chose design 3; DR-6 fixed its lost `safe?` but showed findings depending on read order (bug-report §6).

## Premises
- *A class name names one class within a graph.* Chosen, not inherited: LuaCATS class names are
  project-global and `resolveType` already answers one type per name (`typeCache`). The identity key
  was BUG-96's, chosen when every instance of a name was assumed to be the cached one.
- *The placeholder trees stay.* `graphTypeToLuaType` building fresh instances is what defeats the
  identity key, and other readers (hover, inlay hints, `resolveModule` callers) depend on its merge of
  graph and nominal members. Design 3 of bug-report §6 is the option that removes this constraint.
- *The per-`require` copies are inert.* Refuted by DR-4.

## Pre-Implementation De-risking Tasks
Every row ran on `7dbf50ec` plus the §6 change of `bug-report.md` (the prototype), builder `libvirt`,
GoLand 2026.2.3 test platform.

| DR | Command | Observed | Control | Verdict |
|---|---|---|---|---|
| DR-1 | `test --rerun --no-build-cache`; then `test --rerun --no-build-cache --tests '*LuaSharedClassPerNameTest*'` with the fix and with the identity key restored | suite: 3 998 tests, 0 failures, 0 errors, `BUILD SUCCESSFUL in 20m 6s`. TC-01: passes with the fix; the mutant fails `expected:<2> but was:<3>` | TC-01's mutant run is the control: it must fail, and it does | no pinned meter, golden or finding list moves; TC-01 is falsifiable |
| DR-2 | `test --rerun --no-build-cache -PwithCorpus` | `BUILD SUCCESSFUL in 27m 8s`; no ratchet line (no `IMPROVED`, no regression) for any member; `build/corpus-findings` lists lazynvim 35, luacheck 137, luarocks 242, penlight 99, zerobrane 2 389 findings | the committed baselines are the control: a moved count fails the run | the five corpus members' baselines hold. A finding-by-finding comparison against a base run was not made |
| DR-3 | two full sweeps, `test -PwithSnapshotSweep --rerun --no-build-cache --tests '*SnapshotCostSweep*'`, against the MAINT-68 sweeps `p2-change1` and `p2-change2` (`b07be75f`, the tree merged as `7dbf50ec`) | misses 144 and 155 on the bases, 136 and 127 with the fix; cold/edit misses (41, 103), (42, 113) against (35, 101), (37, 90); timeouts 67, 78 against 65, 62. druid: cold misses 3 and 4 against 2 and 2, the member's summed cold ms 4 486 and 5 052 against 2 113 and 1 938. `druid_instance.lua`'s own build in its edit read is 177 and 180 ms; the read still times out on 13 and 24 dependency rebuilds, filed MAINT-70. The fix's two sweeps have identical digests (1 519 cold, 1 960 edit). Against either base, 13 cold and 31–33 edit digests differ (luals, gitsigns, opensmce, factoryplanner, druid): DR-4 | the bases against each other: 0 of 1 519 cold and 0 of 1 944 edit digests differ, and their misses differ by 11 | net misses fall by 8 to 28, beyond the bases' spread of 11 only for the second sweep; digests differ on 44–46 of the reads the comparison admits (it skips prebuilt cold reads); DR-4 compares every read |
| DR-4 | the DR-3 sweep with the sweep test temporarily writing each read's sorted findings (offset, severity, message), once with the fix and once with the identity key restored | the instrumented runs reproduce their sweeps' digests (fix against fix-sweep 1: 0 of 1 520 cold, 0 of 1 953 edit differ; base against `p2-change1`: 0 of 1 519, 0 of 1 956). Findings differ on 41 cold reads (32 in location or severity, 9 in message only) and 32 edit reads (24, 8). Over the cold reads: ERROR rows −75 and +47, HYPOTHESIS −653 and +540, WARNING −6. By member, ERROR −/+: druid 32/1, factoryplanner 9/33, gitsigns 12/0, luals 13/2, opensmce 9/11 | the base run against `p2-change1` (0 digest differences) | refutes "the copies are inert": the fix moves findings in both directions; not classified |
| DR-5 | designs 3 then 2 of bug-report §6, each as a temporary change: the slim `druid_instance.lua` probe, then the DR-4 dump sweep compared with DR-4's base dump | design 3: closure 42 617, pairs 42 879, own digest unchanged; sweep `BUILD SUCCESSFUL in 7m 33s`, misses 145; 9 cold and 5 edit reads changed, ERROR −8 / +5. Design 2: closure 37 087, own digest changed; sweep `BUILD FAILED` (`testM00bFallo` `StackOverflowError`), 70 cold and 67 edit reads changed, ERROR −46 / +578 | DR-4's base dump | design 3 meets the cost bar. Not zero-change: 4 right removals (gitsigns `sign_renderer.lua`) and 5 wrong additions (luals `compiler.lua`, `safe?`), traced in bug-report §6. Design 2 rejected |
| DR-6 | design 3 plus `putGraphMember` keeping `nil` for a member whose declared type text is `LuaCatsDeclarations`' optional spelling; same probe and dump sweep as DR-5 | probe identical to design 3 (closure 42 617, digest unchanged); sweep `BUILD SUCCESSFUL in 8m 7s`, misses 147. Against DR-5's design-3 dump, 2 cold reads differ: luals `compiler.lua` loses the 5 `safe` ERRORs, and factoryplanner `production_box.lua` gains 41 findings on its cold read only (edit read unchanged) | DR-5's design-3 dump | fails: the `safe` fix holds, but the cold/edit disagreement shows design 3's project-wide class map is order-dependent |
