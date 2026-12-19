---
id: "BUG-153"
title: "Instance colon completion offers a fun-typed field under the linked engine"
type: "bug"
parent_id: "BUG"
status: "cancelled"
priority: "high"
folders:
  - "[[features/bug-fixes|bug-fixes]]"
---

# BUG-153: instance colon completion offers a `fun`-typed field under the linked engine

## 1. Reproduction
Run `MemberEnumerationMetamethodTest.testTheOfferedSetsOfALocalDeclaredClassDoNotMove` with `-PlinkedEngine`: a local `@class` with `---@field __add fun(a: V, b: V): V` and a method `len`, completed after `v:`.

## 2. Expected vs Actual
- **Expected:** `[len]`, as with the recursive engine: a `fun`-typed field is not offered after `:`.
- **Actual (linked engine):** `[__add, len]`.

## 3. Where
Not traced past the test. Found by TYPE-25-06's switch-on suite (TYPE-25 risks-and-gaps DR-20). Blocks TYPE-25-06 Phase 3 (DR-11).

## 4. Trace
Both engines' answers, one JVM, switch off then on (a throwaway probe at `313c9571`, with the class in a project file):

| Member | Recursive engine | Linked engine |
|---|---|---|
| `---@field __add fun(a: Vec, b: Vec): Vec` | `LuaTypeReference("fun(a: Vec, b: Vec): Vec")`; graph member `Undefined` | `fun(a, b): Vec`, `declaredSignature` |
| `---@field f fun(self: G)` | `Undefined` | `fun(self)` |
| `---@field u number\|string` | `Undefined` | `number \| string` |
| `function Vec:len()` | `fun(): number`, `implicitSelf` | the same |

The completion contributor's colon filter keeps a member whose graph type is a `Function`
(`LuaCompletionContributor.kt:504`). The recursive engine reads a `@field` type as a lazy reference to its text
(`LuaTypeManagerImpl.typeOrReference`), and a type expression names no class, so it resolves to nothing
(`funcTypeFromStub`'s KDoc; risks-and-gaps Gap 2.9). `__add` is left out of `v:` because it has no type, not because
its type is not a method: a field typed `fun(self: G)` is left out too. The linked engine reads the field's type
(design §3.2, I8), so the filter keeps it, as the index arm already does for `Vec:`
(`testTheOfferedSetsOfAGlobalDeclaredClassDoNotMove`).

Parity here means dropping the declared types of compound `@field`s from the linked engine, which DR-20's golden
row already counts as the recursive engine being wrong (`fieldFunction`, `declaredFieldNil`). Not fixed: the
disposition (Phase 4 expectation update, or a colon rule for `fun`-typed fields in both engines) is a planning
decision. BUG-154 has the same cause.

## 5. Disposition
Not a linked-engine defect. The recursive engine leaves a compound `@field` type such as `fun(self: G)` untyped, and that is the only reason it leaves the field out after `v:`. The linked engine reads the declared type and offers the field, as index-based completion already does for `Vec:`. A `fun(self: …)` field is callable with `:`, so offering it is correct. The difference is an accepted change at cutover; Phase 4 updates the test's expectation.
