---
id: "BUG-155"
title: "An empty-bodied method shows a nil return hint under the linked engine"
type: "bug"
parent_id: "BUG"
status: "done"
priority: "high"
folders:
  - "[[features/bug-fixes|bug-fixes]]"
---

# BUG-155: an empty-bodied method shows a `: nil` return hint under the linked engine

## 1. Reproduction
Run `LuaParameterInlayHintsTest.testUnionMethodParameterHints` with `-PlinkedEngine`.

## 2. Expected vs Actual
- **Expected:** `function Handler:move(posX, posY) end` gets no return-type hint, as with the recursive engine.
- **Actual (linked engine):** an extra `/*<# : nil #>*/` hint after the parameter list.

## 3. Where
Not traced past the test. Found by TYPE-25-06's switch-on suite (TYPE-25 risks-and-gaps DR-20). Blocks TYPE-25-06 Phase 3 (DR-11).

## 4. Root Cause
`LuaLinkedTypeConverter.functionType` gave a function with no return `LuaPrimitiveType.VOID` whether it declared
none (`fun()`) or declared and inferred none (`function Handler:move(posX, posY) end`). The class door's `move`
member was then `fun(posX, posY): void`, and `VOID` converts to the graph's `Nil`. The member's declared type is a
demand on the in-file declaration (`LuaGraphType.overlayClass` adds `convertedMemberUse`), so the declaration's return
node read `Nil`, and `LuaTypeInlayHintProvider.collectReturnTypeHints` falls back to that read when the node has no
write. The recursive engine's member is `fun(posX, posY): unknown` (`LuaTypeManagerImpl.methodType`: no `---@return`
is `UNKNOWN`), and its in-file return slot is `Undefined`, so it shows no hint.

## 5. Fix
`LuaLinkedTypeConverter.returnType`: the first declared return, else the first inferred one; with none, `VOID` when
the function declares its returns (`declaredReturns` non-null: a `fun()` signature, which `TypeParser` also reads as
`VOID`) and `UNKNOWN` when it declares nothing (`declaredReturns` null). Design §3.7's Conversion rule says so.
No summary-format change. With the switch off nothing changes: the converter runs only under the linked engine.

## 6. Verification
- `LuaLinkedReturnHintTest.testAnEmptyMethodHasNoReturnHint` (switch on) and
  `LuaLinkedTypeConverterTest.testReturnSlots` (`none` is `unknown`, a `---@type fun()` local is `void`) were red
  before the fix and green after; `LuaLinkedReturnHintTest.testAMethodThatReturnsAValueKeepsItsHint` is the control.
- `LuaParameterInlayHintsTest.testUnionMethodParameterHints` passes under `-PlinkedEngine`.
- Mutation: `UNKNOWN` replaced by `VOID` in `returnType`'s last line turns both red.
