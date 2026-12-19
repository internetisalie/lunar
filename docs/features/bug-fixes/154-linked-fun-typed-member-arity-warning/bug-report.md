---
id: "BUG-154"
title: "A call through a fun-typed member is arity-checked at WARNING under the linked engine"
type: "bug"
parent_id: "BUG"
status: "cancelled"
priority: "high"
folders:
  - "[[features/bug-fixes|bug-fixes]]"
---

# BUG-154: a call through a `fun(...)`-typed member is arity-checked at `WARNING` under the linked engine

## 1. Reproduction
- Run `LuaDotCallExplicitSelfTest.testColonCallOfParameterlessFunFieldIsSilent` with `-PlinkedEngine` (`---@field f fun()`, then `g:f(1)`).
- Or, both engines in one JVM: `lib2.lua` = `local M = {}` / `---@type fun(a: number)` / `M.f = function(a) end` / `return M`; `main.lua` = `local M = require('lib2')` / `M.f()` / `M.f(1, 2)`.

## 2. Expected vs Actual
- **Expected:** no finding, as with the recursive engine, which counts arguments only for a function declared with `---@param` tags (`LuaTypesVisitor.countsArguments`, `LuaTypesVisitor.kt:1088-1091`).
- **Actual (linked engine):** `Too many arguments: expected at most 0, got 1` in the test; in the fixture, `L2 WARNING Too few arguments: expected at least 1, got 0` and `L3 WARNING Too many arguments: expected at most 1, got 2`. The same at `1d374e67` with no TYPE-25-06 change applied.

## 3. Where
The converted signature of a `fun(...)` type has `declaredSignature` set, and the call reaches `reportArity` through CALL demand at `WARNING`. Not traced further. Not fixed by TYPE-25-06 S-3, which covers declaration-typed callees only. Found by TYPE-25-06's switch-on suite (TYPE-25 risks-and-gaps DR-20). Blocks TYPE-25-06 Phase 3 (DR-11).

## 4. Trace
Both engines' answers, one JVM, switch off then on (a throwaway probe at `313c9571`):

| Fixture | Recursive engine | Linked engine |
|---|---|---|
| `---@field f fun()`, `g:f(1)` | member `f` is `LuaTypeReference("fun()")`, graph `Undefined`; no finding | `fun()`, `declaredSignature`; `WARNING Too many arguments: expected at most 0, got 1` |
| `lib2.lua`'s `---@type fun(a: number)` / `M.f = function(a) end`, `M.f()` and `M.f(1, 2)` | the module's member `f` is `Undefined`; no finding | `fun(a)`, `declaredSignature`; `WARNING` too few and too many |

The recursive engine does not count these calls because it gives the callee no type, not because of
`countsArguments`: an `Undefined` callee raises no arity check. Its `@field` types are lazy references to their
text, and a type expression such as `fun()` names no class, so it resolves to nothing (`LuaTypeManagerImpl.typeOrReference`,
`funcTypeFromStub`'s KDoc; risks-and-gaps Gap 2.9). The linked engine reads the declared signature, and a call
against a declared signature is counted at `WARNING` (`LuaTypeGraph.reportArity`), as it is in one file for a
`---@param cb fun(a: number)`. `testColonCallOfParameterlessFunFieldIsSilent` came from BUG-8, whose report
already notes that such a colon call "does not appear to be arity-checked at all".

Parity here means dropping the declared signature, or demoting it to a hypothesis, only where it reaches a file
through a door, so the same `fun()` would count in one file and not across files. Not fixed: the disposition is a
planning decision. BUG-153 has the same cause.

## 5. Disposition
Not a linked-engine defect. The recursive engine counts no arguments here because it leaves the callee's compound `@field`/`---@type fun(...)` type untyped, which BUG-8's report already noted. The linked engine reads the declared signature, so a wrong argument count is reported, which is correct. The difference is an accepted change at cutover; Phase 4 updates the test's expectation.
