---
id: "BUG-130"
title: "A method body's parameter demand is checked against its own declared @param, so correct narrowing code reads as incompatible"
type: "bug"
parent_id: "BUG"
status: "todo"
priority: "high"
folders:
  - "[[features/bug-fixes|bug-fixes]]"
---

# BUG-130: A method body's demand is checked against its own declaration

## 1. Reproduction
lazynvim at the corpus pin, file `lua/lazy/manage/runner.lua`. At line 173 the checker reports
*`{ ... }` is not assignable to `LazyTask | nil`; closest match 'LazyTask': incompatible fields* at
HYPOTHESIS on `main`.

The incompatible field is `log`. The value is the table `Task.new` returns
(`setmetatable({}, { __index = Task })`), whose `log` is the body of `function Task:log(msg, level)`,
typed as an inferred function. The use is the declared `LazyTask.log`, whose `---@param msg` is
`string|string[]|LazyMsg`. The body narrows before use:

```lua
if type(msg) == "table" and msg.msg then msg = msg.msg end
```

A minimal reproduction is not established: one-file and two-file reductions (a `@class` local with a
setmetatable constructor, a `---@cast`, narrowing) report nothing.

## 2. Expected vs Actual Behavior
**Expected.** No finding: the method accepts every type its declaration names, because its body
narrows `msg` first.

**Actual.** The parameter check fails on `LazyMsg`. On `main` the finding is HYPOTHESIS only by
accident (below). BUG-96 Part 3's shared class conversion removes that accident and the same finding
becomes an ERROR on correct code.

## 3. Root cause (traced, not yet located in code)
Traced on BUG-96's prototype branch, at the closest-match report in `LuaTypeGraph.checkCompatibility`
and in `LuaSeverityClaims.resolve`; detail in BUG-96 report §8.10.

- The body's demand on `msg` is flow-insensitive and reads `string | string[]`. The contravariant
  parameter check compares it with the declared `string | string[] | LazyMsg` and fails on `LazyMsg`.
- **Why `main` shows HYPOTHESIS.** Duplicate class copies give `log` four arms, and the diagnostic is
  claimed by 13 pairs. The variables holding them also hold two `undefined` writes (converted,
  undeclared class members such as `_fn`, `_on`), so BUG-441's demotion applies. With one copy the
  single claim has no unknown write and settles to ERROR.

Which code compares the inferred body against the declaration is not yet located.

## 4. Fix Strategy
To be decided by the planner, between:
- reading a method that has a `---@param` signature as its declared signature, not its inferred body; or
- not holding an inferred parameter demand against a declared parameter type.

Either changes type-check semantics corpus-wide, so it needs a sweep with the MAINT-60-03 digest. Related:
BUG-74 (a `@class` method reads as `fun(a) | fun()`).

## 5. Test Strategy
A minimal fixture reproducing the finding, which the reductions so far have not found; then the lazynvim
corpus finding gone at line 173 with no new ERROR elsewhere.

## 6. Blocks
BUG-96 Part 3: its DR-9 gate requires `runner.lua:173` not to become an ERROR.
