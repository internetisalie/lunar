---
id: "BUG-165"
title: "Under the linked engine, `a.__index = a` on a @class host reports the host's `{}` as missing `__index`"
type: "bug"
parent_id: "BUG"
status: "done"
priority: "high"
folders:
  - "[[features/bug-fixes|bug-fixes]]"
---

# BUG-165: `a.__index = a` false report under the linked engine

## 1. Reproduction

With `lunar.types.linkedEngine` on, one file:

```lua
---@class A
local a = {}
a.__index = a
```

reports `L2 ERROR '{}' Missing required field '__index'`. Switch off, no finding. Conformance case
`assign-type-mismatch-030` stays `false-report` under the switch for this reason (TYPE-25 DR-20).

## 2. Expected vs actual

Expected: no finding, as with the switch off and in LuaLS. Actual: the assignment checks the host's own
initializer `{}` against the field's type.

## 3. Trace
Traced at `7435c7dc` with a throwaway probe that read each fixture's findings and its class's linked members under
both engines in one JVM.

- **Where the field gets its type.** The summary joins every write into the class's member (design §3.2 I5), and
  `a`, a `@class` host local, reads as its class, so the linked member `__index` is the class `A`, which LuaLS also
  infers. The recursive engine types a written member from its right-hand side's syntactic kind alone
  (`LuaImplicitFields.lightInferType`): a name is `any`, which no check demands anything of. The linked type is
  right; it only exposes the check below.
- **What the check compares.** `a` reads `{ ... } | A`: the `{}` it was declared with, ahead of the class (BUG-146
  keeps a table constructor's edge). `a.__index = a` flows that `{}` into the member, whose demand is the exact
  class `A`, and `LuaTypeGraph.checkTableCompatibility` reports each exact member the anonymous table lacks:
  `__index` itself.
- **Not linked-only.** With the switch off, `---@class A` / `---@field f A` / `local a = {}` / `a.f = a` reported
  `L3 ERROR Missing required field 'f'` the same way, under both engines; so did `---@field n number` / `local a =
  {}` / `---@type A` / `local o = a` (`'n'` at the `{}`). The recursive engine only missed BUG-165's form because
  it gives a written member `any`.
- **Not `__index`.** `a.self = a` and `local a = { n = 1 }` / `a.__index = a` report the same under the switch.
  Nothing in either engine or in LuaLS treats the name `__index` specially here.

## 4. Root Cause
The table a `@class` host local is declared with is the class (BUG-558), and BUG-558 relaxed only that local's own
declared demand (`LuaTypeGraphBridge.declaringTableDemand`). Wherever else the host's value flows into a demand of
the class (a member typed by the class, a `---@type` variable), the `{}` was checked as an instance and its missing
fields reported. LuaLS never checks a class's bound table for missing fields (`script/core/diagnostics/
missing-fields.lua`: `if def.bindSource and guide.isInRange(def.bindSource, src.start) then return`).

## 5. Fix
`LuaCatsHosting.isClassHostTable(element)` is true for a table constructor that initializes a local whose comment
hosts a `@class` (a `@class` and no `@type`, the rule `LuaTypesVisitor.flowClassHost` uses, moved to
`LuaCatsHosting.hostsClass` so both read one rule). `checkTableCompatibility` does not report a missing field
whose value is such a table, asked last beside BUG-75's `isWrittenToMember` because both walk the PSI. The graph
is unchanged: edges, types and `HYPOTHESIS` findings stay as they were. Summaries do not change, so
`LuaSummaryIndex` keeps its version.

With the switch off this removes the reports in §3's second bullet; a table built as an instance of the class
(`---@type A` / `local o = {}`) is still reported.

## 6. Verification
- `LuaLinkedPreGateTest.testAClassHostTableWrittenToItsOwnFieldIsNotAnInstance` (switch on, §1's fixture): red
  before (`[L2 ERROR:Missing required field '__index']`), green after.
- `LuaClassHostLocalTest.testTheHostTableWrittenToADeclaredFieldOfItsClassIsNotAnInstance` (switch off,
  `---@field f A` / `a.f = a`): red before (`[Missing required field 'f']`), green after.
  `testAnInstanceTableOfTheClassStillNeedsItsFields` is the control, green before and after.
- Changed expectations: two switch-off type goldens, `shapes/builderFixture.golden` and
  `shapes/annotated-builder.golden`, each lose one line, `ERROR|Missing required field 'name'` on the host's `{}`:
  `function LB:setName(name) ... return self end` under `---@return LB` sent `self`, which carries the host's
  `{}`, into the class. Each keeps its `{ ... } | LB is not assignable to LB` (§7). No other line of any golden moved.
- Mutation: the `!LuaCatsHosting.isClassHostTable(valueElement)` condition removed from
  `checkTableCompatibility`. Both tests went red with their before-fix messages; restored byte-identically.

## 7. Not fixed here
- Under the switch, an instance literal of a class that writes `a.__index = a` (`---@type A` / `local o = {}`) is
  reported as missing `__index` (BUG-167); with the switch off it is not, because the recursive engine's written member is
  `any`, which is optional. A written member being required at all is shared behaviour (`a.x = 1` makes `x`
  required under both engines), and LuaLS requires only `---@field`s.
- `---@return A` returning the host local, or `---@type A` / `local o = a`, still reports
  `{ ... } | A is not assignable to A` under both engines: the union of the constructor and the class, checked as a
  whole. This fix removes only the missing-field report on the `{}` (BUG-168).
