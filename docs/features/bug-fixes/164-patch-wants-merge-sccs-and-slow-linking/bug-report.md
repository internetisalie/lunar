---
id: "BUG-164"
title: "Every linked summary wants pg:string, which merges SCCs and may slow linking"
type: "bug"
parent_id: "BUG"
status: "done"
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

## 4. Root Cause
Measured in TYPE-25 risks-and-gaps DR-21; Risk 1.6 summarises it.
- **The time increase is real.** In interleaved runs, every run with BUG-163's `pg:` wants was slower than every
  run without them on telescope and blinkcmp, by about 5% to 15%, at the same load.
- **The SCC growth is not caused by `pg:string`.** No edge between members of snabb's 44-file SCC or ldoc's 6-file
  SCC is a `pg:string` edge. snabb's SCC holds no `src/core` file: it is the builder's busted, cliargs and penlight
  files with the luajit-2.1 stdlib stubs, closed by `pg:table`, `pg:_G` and `pg:package`. ldoc's is closed by `pg:_G`.
- **The cause is BUG-163's class want on the file that declares the class.** `LuaLinkWants` gave a table whose
  `className` is `C` the want `pg:C`.
  - The stdlib stubs declare `---@class table`, `_G`, `package` and `string` on their own tables, so they wanted
    every file that patches those names.
  - Every file reaches the stdlib through `c:string` and `g:` wants, so each patcher's require closure became one
    SCC with the stdlib.
  - Narrowing only `pg:string` to a want per member name read left both SCCs and telescope's time unchanged.

## 5. Fix
- `LuaLinkWants`: a table's own `className = C` wants `c:C` and `pc:C`, and no longer `pg:C`, in every summary.
  `Field(b, k)` and `MethodCall(r, k, …)` want `pf:k`. The universal `pg:string` is gone, since `pf:` covers it.
  `ClassRef`, `Global` and `Str` keep their `pg:` wants.
- `LuaPatchKeys.functionKeyOf` and `LuaSummaryKeys`: a `function name.k()` patch filed under `pg:name` is also filed
  under `pf:k`. `LuaSummaryIndex` goes from version 9 to 10.
- `LuaLinkPatches.classFunctions(C, k)` reads the owners of `pf:k`, keeping the `pg:C` path match, so R3's class
  functions are read along the reader's own `pf:` edge, whichever class the receiver is.
- `LuaLinkSession.linkClass`, used by `linkedClass` and by `linkFor` before a class watch's read level opens, links
  every `pg:C` owner as well as every `c:C` owner. A class's member enumeration cannot want by name, and its
  declaring file no longer links the patchers.
- Design §3.3 R3 and §3.4 Keys and Wants state the rule.

| Measure, at `8b42ca7e` | Before | After |
|---|---|---|
| snabb largest SCC / SCCs | 44 / 14 | 26 / 30 |
| ldoc largest SCC / SCCs | 6 / 33 | 3 / 36 |
| telescope link ms, median of 6, URL / reverse | 3680 / 2659 | 3729 / 2710 |
| blinkcmp link ms, median of 6, URL / reverse | 2658 / 2494 | 2688 / 2606 |

Residual: telescope's and blinkcmp's link-time rise since BUG-163 remains, and it is within run-to-run spread of
the fix. One profiling pass puts it in the closure walk's owner lookups over twice the want keys (`pg:<class>` from
`ClassRef`, and `pf:`), not in R3's class-function scans (DR-21).

## 6. Verification
- `LuaLinkGraphTest`: `testADeclaringSummaryDoesNotWantItsClassFunctions`,
  `testAMemberReadWantsTheFunctionsOfThatName`, `testALibraryIsNotInTheSccOfAFileThatPatchesIt` and the updated
  `testWantsOfRequireGlobalClassAndString` are red at `8b42ca7e` and green with the fix. `LuaLinkerTest`'s
  `testAPatchedClassFunctionIsReadThroughARequiredInstance`, `testAStringFunctionIsReadByName` and
  `testTheStringClassListsAStringFunction` are guards: green before and after.
- `test --tests 'net.internetisalie.lunar.type.*'`: 388 tests, 0 failed (BUG-152, BUG-162 and BUG-163's tests among
  them).
- Mutations, each shown red and restored byte-identically:
  - a declaring table wants `pg:` again: `testADeclaringSummaryDoesNotWantItsClassFunctions` and
    `testALibraryIsNotInTheSccOfAFileThatPatchesIt`;
  - a class query skips the `pg:` owners: `testTheStringClassListsAStringFunction` and all three of
    `LuaLinkedClassMembersTest`'s BUG-163 tests;
  - a `Field` wants no `pf:`: `testAPatchedClassFunctionIsReadThroughARequiredInstance` and
    `testWantsOfRequireGlobalClassAndString`.
