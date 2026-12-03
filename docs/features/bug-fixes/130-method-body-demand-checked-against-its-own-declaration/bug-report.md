---
id: "BUG-130"
title: "A method's arguments in its own file come back to importers as its parameter demand, so correct code reads as incompatible"
type: "bug"
parent_id: "BUG"
status: "todo"
priority: "high"
folders:
  - "[[features/bug-fixes|bug-fixes]]"
---

# BUG-130: A method's own-file arguments are re-imported as its parameter demand

## 1. Reproduction
lazynvim at the corpus pin, file `lua/lazy/manage/runner.lua`. At line 173 the checker reports
*`{ ... }` is not assignable to `LazyTask | nil`; closest match 'LazyTask': incompatible fields* at
HYPOTHESIS on `main`.

The incompatible fields are `log` and `spawn`, two methods of `LazyTask` with `---@param` tags.

**Minimal reproduction (measured, base `a60838f3`).** Two files in one light fixture:

```lua
-- task.lua
---@class Msg
---@field msg string

---@class Task
local Task = {}

---@param msg string|Msg
function Task:log(msg)
end

function Task:start()
    self:log("started")
end

function Task.new()
    local self = setmetatable({}, { __index = Task })
    return self
end

return Task
```

```lua
-- runner.lua
local Task = require("task")

---@return Task?
local function queue()
    return Task.new()
end
return queue
```

`runner.lua` reports HYPOTHESIS *`{ ... }` is not assignable to `Task | nil`; closest match 'Task':
incompatible fields* at line 4 (the function) and line 5 (`Task.new()`). Two controls report nothing:
the same files without `Task:start`, and with `Task:start` replaced by
`---@param m string|Msg function Task:relay(m) self:log(m) end`.

The ingredient earlier reductions lacked is a call in the method's own file that passes an argument
narrower than the declared parameter. The method body is not involved: in lazynvim, emptying the bodies
of `Task:log` and `Task:spawn` (keeping their tags) leaves line 173 reporting (measured).

## 2. Expected vs Actual Behavior
**Expected.** No finding: the instance's `log` is the method itself, which accepts every type its
declaration names.

**Actual.** The parameter check fails on `LazyMsg`. On `main` the finding is HYPOTHESIS only by
accident (below). BUG-96 Part 3's shared class conversion removes that accident and the same finding
becomes an ERROR on correct code.

## 3. Root cause
All file:line references are to `a60838f3`, under `src/main/kotlin/net/internetisalie/lunar/lang/psi/types/`.

**Where the method meets its declaration (measured).** In `runner.lua` the returned `{ ... }` meets
`Task | nil` in `LuaTypeGraph.checkCompatibility`'s union-demand branch, whose closest-match report is at
`LuaTypeGraph.kt:929`. The member walk is `isStructurallyCompatible` (`:1137`, field `log`), and the
failing step is the contravariant parameter check in `isFunctionCompatible`, `LuaTypeGraph.kt:1160`:
`isCompatible(useParam.node.write, valueParam.node.read, ctx)`. Traced on the fixture and on lazynvim
`runner.lua:173`: the use side writes `string | Msg` into the parameter (lazynvim
`string | string[] | LazyMsg`), and the value side's parameter reads `string` (lazynvim `string | string[]`).

**Why the method is valued as an inferred function (measured).** The method reaches `runner.lua` as a
conversion of what `task.lua` inferred, not as its declared signature:

1. `LuaTypes.putGraphMember` (`LuaTypes.kt:235`) exports the module table's `log` member as
   `graphTypeToLuaType(node.write)`: every function written to the member in `task.lua`.
2. `LuaTypes.functionToLuaType` (`LuaTypes.kt:249`–`274`) rebuilds each of them with every parameter
   typed by `p.node.write` (`:261`), the union of what was **written into** the parameter: the tag's
   declared value, every argument passed in `task.lua`, and every value the body assigns to it
   (`msg = msg.msg`, `opts = opts or {}`). It does not pass `declaredSignature`; `LuaStructuredTypes.kt:155`
   says that this rebuild "must keep the default" `false`.
3. `LuaGraphType.fromLuaType` (`LuaGraphType.kt:325`–`347`) gives an undeclared signature's parameter
   `slotNodeFor` (`:335`, `:489`), which adds a `convertedSlotUse` **demand** equal to that type
   (`:495`, `declaredDemand = false`). A value written in, re-imported as a demand: the polarity flips.
4. The `string` arm is a converted declared signature with no tag value of its own: when (a) below
   exported such parameters as their written type, the `string` demand came back marked declared, and
   exporting them as `unknown` removed it (measured). That it is the class member `task.lua` converted
   from the method's tags (`LuaTypeManagerImpl.funcTypeFromStub`, `LuaTypeManagerImpl.kt:792`), whose
   only written-in value is the argument `"started"`, is inferred.
5. In `runner.lua` the parameter nodes of the member's arms are wired into one cluster. A variable's read
   is its first demand in code order (`LuaTypeNodes.kt:326`, `:342`), and here that is the slot demand
   `string`, ahead of the arm built from the body (`Msg | string`) and the declared class member, which
   reads `undefined`.

So the demand held against the declaration is not the body's: it is the arguments `task.lua` happens to
pass, re-imported as a requirement. The method body's own demand is not the
cause: emptying the body changes nothing.

**Why `main` shows HYPOTHESIS.** In lazynvim, duplicate class copies give `log` four arms, and the
variables holding the pair have unknown writes, so BUG-441's demotion applies (BUG-96 §8.10). Why the
fixture settles at HYPOTHESIS is not established.

**The same channel enforces declared contracts across files (measured, §4).** A `---@param` tag's
declared value is part of `p.node.write`, so the flipped slot demand is also what checks an argument in
another file against a declared parameter: removing it fails 28 unit tests, most of them cross-file
declared-contract checks (measured, §4). Separately, a class
member's declared parameter type that is not a single name (`string|Msg`, `T[]`) converts to `undefined`,
because `funcTypeFromStub` wraps the raw tag text in a `LuaTypeReference` and `resolveType` resolves names
only (`LuaTypeManagerImpl.kt:147`–`151`; inferred from the code and the `undefined` reads traced in the
fixture).

## 4. Fix
**Not chosen.** Two candidate fixes were prototyped and measured against base `a60838f3`. Each clears
the fixture and lazynvim `runner.lua:173`, and each gains ERRORs on correct code, so neither is adopted.

| | (a) export a declared method as its signature | (b) no demand on an undeclared converted parameter |
|---|---|---|
| Change | `functionToLuaType`: parameters typed by their own tag value, `declaredSignature` kept; `putGraphMember` drops undeclared function arms beside a declared one; a declared parameter with no tag value of its own exports `unknown` | `fromLuaType`: an undeclared signature's parameter gets its type as a value and no demand |
| Fixture, lazynvim `runner.lua:173` | cleared, cleared | cleared, cleared |
| Unit suite, `test --rerun --no-build-cache -PwithCorpus` (base: 3 977 tests, 0 failed) | 15 failed: 3 corpus ratchets; stub callback parameters read `undefined` (`ExpectedCallbackResolverTest`, `LambdaParamInferenceTest`, `LuaIndexLookupTest`, `LuaSourceChangeTrackerTest`, `LuaMemberResolutionTest`); 2 goldens | 28 failed: cross-file declared contracts no longer enforced (`LuaCrossFileGlobalFunctionTest`, `LuaDeclaredSignatureTest` TC04/13/14/15/16, `LuaDeclaredContractErrorTest`, `TypeAuditHarnessTest` TC09/11/15/16, `Type14*`, and others); 2 goldens; `LuaPairScanTest` |
| `-PwithCorpus` findings | penlight 6 → 45, luarocks 7 → 18, luacheck 0 → 1, lazynvim 23 → 25: new *Too many/Too few arguments* and *`string` is not assignable to `union nil \| number`* on correct code | luarocks 7 → 3, zerobrane 7 → 3, all losses; no gains |
| Type-corpus digest, 2 025 cold reads vs base | ERRORs rise in 6 files (data_list 0 → 18, lang/util 0 → 8, ldoc lexer 0 → 7, utf8 0 → 6, beacon_dialog 0 → 2, gears timer 0 → 1), fall in 3 (−19); 24 files message-only, 16 lose a location, 11 change severity, 1 gains a location | ERRORs rise in druid `system/druid_instance.lua` 25 → 35 (*`druid.widget \| { ... }` is not assignable to `druid.component`*, where `druid.widget: druid.component`), fall in 7 (−10); 36 files lose a location |
| Conformance `results.json` | identical to base | identical to base |

What the measurements constrain (inferred from them):
- Removing the flipped slot demand alone (b) removes the cross-file `---@param` check that currently
  rides it.
- Passing `declaredSignature` through the export (a) makes re-exported stub and overload signatures
  arity contracts and declared demands in every importing file, which is where (a)'s new ERRORs come from.
- A fix has to give the importing file the method's declared parameter type as a declared demand without
  turning the written-in union into a demand, and without changing which re-exported signatures count
  arguments. It also has to handle the class member whose union parameter type converts to `undefined`.

## 5. Tests
Independent of the fix chosen. In a new `src/test/kotlin/net/internetisalie/lunar/lang/types/LuaMethodArgumentEchoTest.kt`
(`BasePlatformTestCase`, two files via `myFixture.addFileToProject`, findings from
`LuaTypesSnapshot.forFile(runner).getErrors()`):

1. **The fixture of §1.** `runner.lua` has no finding whose message contains `is not assignable to Task | nil`.
   Base reports two (measured).
2. **Control: an argument covering the declaration.** `Task:start` replaced by `Task:relay(m)` with
   `---@param m string|Msg`: no finding (base: none, measured).
3. **Guard: a real argument error on a method is still an ERROR.** One file: `task.lua` of §1 without
   `Msg`, with `---@param msg string`, its `return Task` replaced by `local t = Task.new()`, `t:log(42)`,
   `Task.log(t, 43)`, `return Task`. Expect ERROR *number is not assignable to string* at `42` and at
   `43`. Base, (a) and (b) all report both (measured).
4. **Guard: a cross-file argument error against a declared method parameter.** `task.lua` as in §1;
   `runner.lua`: `local t = Task.new(); t:log(42)`. Base reports HYPOTHESIS *number is not assignable to
   string*, typed by the echoed argument rather than the declaration; both prototypes report nothing
   (measured). The expected result depends on the fix: an ERROR naming the declared type `Msg | string`.

Gate: lazynvim `runner.lua:173` no longer reported, and no file gains ERRORs over all type-corpus cold
reads (the MAINT-60-03 digest with BUG-96 §8.1's error dump).

## 6. Relation to BUG-96
BUG-96 Part 3 ships without this fix. Its gate waives `runner.lua:173`'s rise from HYPOTHESIS to ERROR
as this bug (BUG-96 §8.6, waiver W1); fixing this bug removes that finding.
