---
id: "BUG-164"
title: "Every linked summary wants pg:string, which merges SCCs and may slow linking"
type: "bug"
parent_id: "BUG"
status: "todo"
priority: "high"
folders:
  - "[[features/bug-fixes|bug-fixes]]"
---

# BUG-164: every linked summary wants `pg:string`, which merges SCCs and may slow linking

## 1. Reproduction
Run `LuaLinkExportSweepTest` (`-PwithLinkSweep`) on snabb, ldoc, telescope, gitsigns, blinkcmp and differ, at the commit before BUG-152/162/163's fix and after it.

## 2. Expected vs Actual
- **Expected:** fixing class members leaves the link graph and link time about where they were. The TYPE-25-06 goal is p99 under 100 ms per snapshot build.
- **Actual:** the `pg:` wants added for BUG-163 make every file that reads `string` depend on any file that declares `function string.f()`. When that file requires others, they form one cycle.
  - In snabb, `core/lib.lua` is required everywhere, so the largest SCC grows from 26 to 44 files (30 SCCs become 14).
  - ldoc's largest SCC grows from 3 to 6.
  - Link time rose by 7% to 46% on all four Risk 1.6 members, though none of them patches `string`. Each side was run once, so this may be noise, or the cost of the new `pg:<class>` owner lookups.
  - The full table is in TYPE-25 risks-and-gaps, Risk 1.6.

## 3. Where
`LuaLinkWants` adds a `pg:<name>` want to every summary, and member lookups (`LuaLinkMembers.classMember`, `LuaLinkPatches.classFunctions`) consult those patches. Options, not chosen yet:
- First, an interleaved before/after timing on blinkcmp and telescope, to see whether the time increase is real.
- Want `pg:string` only in summaries that read a member on a string.
- Cache the class-function patch lookups per class within a session.

Blocks the TYPE-25-06 cutover's speed check (the MAINT-60 sweep with the switch on), not DR-11's parity check.
