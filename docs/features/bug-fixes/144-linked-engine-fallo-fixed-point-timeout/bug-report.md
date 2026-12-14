---
id: "BUG-144"
title: "Under the linked engine fallo's init.lua never finishes its type check"
type: "bug"
parent_id: "BUG"
status: "done"
priority: "high"
folders:
  - "[[features/bug-fixes|bug-fixes]]"
---

# BUG-144: a file's fixed point does not finish with linked inputs

## 1. Reproduction
Switch `lunar.types.linkedEngine` on and build the snapshot of the type corpus's `fallo` member,
`lua/fallo/init.lua` (MAINT-60 sweep, or open the file).

## 2. Expected vs Actual
- **Expected:** a cold read close to the recursive engine's 1.4 s.
- **Actual:** the cold read times out at 60 s, every time, with and without source location.

## 3. Where
Thread samples at 10, 25 and 45 s are all in the root file's own build, never in the linker or a door:
`LuaLinkedSnapshots.result` → `LuaTypesVisitor.buildSnapshot` → `LuaTypeGraph.checkTypes` → `runFixedPoint` →
`runFixedPointPass` → `checkNodePairs` → `wirePair` → `checkCompatibility` / `wireFunction` / `alignedParams` /
`informativeArms` / `isCompatible`. Which linked-converted inputs drive the extra work is not established.
Possibly related to BUG-142 (fixed-arity conversions of vararg functions). Found by TYPE-25-05 Phase 5's switch-on
sweep. Blocks planning TYPE-25-06.

## 4. Root Cause
The fixed point is not at fault: it was handed a much larger graph. Re-measured at `59f086f5`, with BUG-142 in,
the cold read still timed out (60 954 ms on; 2 180 ms off). The root file's first check pass started with 29 501
nodes against the recursive engine's 12 490. Its second pass grew the graph to 152 795 nodes and 5.4 M checked
pairs, and took 59 s; the recursive engine converges in five passes and 270 836 pair attempts. Two linked inputs
drive the growth, and each blows past the fixed point's 5 s cap on its own:

- **One class, many instances.** `LuaGraphType.canonicalClass` builds a class's shared table once per
  `LuaClassType` *instance* (an identity map), and design §3.7 relies on every reference to class `n` resolving to
  one instance. The conversion cache keeps that only within one published state. But every door miss publishes a
  new state, and a new state's cache starts empty. One build of fallo crossed 25 states and converted
  `Class(Result)` 12 times, so the graph held 9 canonical `Result` tables, 9 `Result<unknown, unknown>`, 17
  `ResultConfig` and more, 35 members each, all wired to each other.
- **Generic class arguments lost.** `LuaLinkedTypeConverter.termType` evaluated a `ClassRef` term such as
  `Result<U, E>` in a method signature. Its unbound arguments evaluate to `unknown`, and R5's instantiation emits
  the bare class next to it, so `---@return Result<U, E>` became `Result | Result<unknown, unknown>`. Every
  method then carried a second instantiation family into the graph. The recursive engine keeps
  `Result<U, E>` with generic arguments.

## 5. Fix
- `LuaLinkedTypes.withinBuild`, called from `LuaLinkedSnapshots.result`, keeps every door answer for the build;
  the rule and its reason live in TYPE-25 design §3.7, Conversion cache.
- `termType` converts a `ClassRef` with arguments term-wise, as it already did a union: a
  `LuaParameterizedType` over the class reference, each argument through `termType`, so an unbound generic stays
  generic.

Both are link-side, so behaviour with the switch off is unchanged. With both fixes, fallo's cold read is ok in
3 143 ms (switch off: 1 839 ms) and its check stays under the cap. Either fix alone still hits the cap: 10.4 s
with only the per-build answers, 15.0 s with only the converter change.

## 6. Verification
`LuaLinkedGenericClassTest` is a fallo-shaped generic class with 8 methods:
- the linked check makes at most 100 000 pair attempts. That is about twice the switch-off engine's 51 725; it was
  251 935 before the fix. It is a fixed bound because under `-PlinkedEngine` the switch cannot be turned off in-test;
- a method's `Result<U, E>` return converts with generic arguments;
- inside one build, `Result` read before and after a door miss is one instance, and outside a build it is not.

