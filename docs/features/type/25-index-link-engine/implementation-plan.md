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
- **DRs before its detailed plan:** DR-06, DR-10.

### TYPE-25-02: Linker
- **Scope:** the project-wide file graph, SCCs, the deterministic per-SCC fixpoint over named atoms, `LuaLinkMeter`, and `LuaLinkService` queries, relinking in full per query, with an opt-in export-coverage sweep (design §3.3, §3.4).
- **Size:** L. **Depends on:** TYPE-25-01.
- **DRs before its detailed plan:** DR-04, DR-05, DR-09.

### TYPE-25-03: Generics
- **Scope:** rule R5, `LuaGenericBinder`, environments bounded at depth 3 (design §3.3).
- **Size:** M. **Depends on:** TYPE-25-02.
- **DRs before its detailed plan:** none.

### TYPE-25-04: Incremental relink
- **Scope:** the change rule with graph rebuild, the summary and export cutoffs, export versions, `refresh(file)`, `LuaLinkReadTracker`, `compareAndSet` publication (design §3.5); an incremental graph update only behind DR-07, DR-08 and test case 10b. Before relying on 10b step (e), confirm its `ga`/`gb` fixture is order-dependent (DR-05's in-SCC shuffle); if it is not, replace the fixture, or step (e) cannot go red.
- **Size:** M. **Depends on:** TYPE-25-02.
- **DRs before its detailed plan:** DR-07, DR-08.

### TYPE-25-05: Linked lookups behind the switch
- **Scope:** the switch `lunar.types.linkedEngine` and, behind it, `LuaLinkedTypes`, `LuaLinkedTypeConverter`, `refresh()` before the snapshot `CachedValue`, the snapshot dependency under the switch, and the consumers' cross-file reads (design §3.7, §4.1); settles Gap 2.2 and Gap 2.4.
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
