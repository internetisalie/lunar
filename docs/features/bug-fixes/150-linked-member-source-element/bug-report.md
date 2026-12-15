---
id: "BUG-150"
title: "Under the linked engine a @field member has no source element and a method member's is its declaration, not its name"
type: "bug"
parent_id: "BUG"
status: "todo"
priority: "high"
folders:
  - "[[features/bug-fixes|bug-fixes]]"
---

# BUG-150: linked member source elements

## 1. Reproduction
Run with `-PlinkedEngine`:
- `LuaFieldQuickDocTest.testAFieldMemberHasADocumentationTarget` and `testTheRenderedDocCarriesTheFieldsTypeAndProse`
- `Type13MemberSourceElementTest.unionClassArmPreservesNominalFieldDeclaration`
- `LuaCatsStubAstParityTest.testSourceElementIsTagOnAstPathAndDeclOnStubPath`
- `TypeAuditHarnessTest.testTC05EveryShapeIsEmitted`, `testTC06CrossFileMethodsResolveThroughTheGlobal`,
  `testTC07LocalHostedFieldTagIsFound`

## 2. Expected vs Actual
- **Expected:** a `---@field` member's source element is its tag or its host declaration, so Quick Documentation
  shows the field's type and prose; a method member's source element lies inside its `LuaFuncName`, as with the
  recursive engine.
- **Actual (linked engine):** a field member's source element is null (*BUG-440: no documentation was produced at
  all*; *stub path: sourceElement is the host declaration, was null*). A method member's is the `LuaFuncDecl`
  (`LuaLinkedTypeConverter.sourceOf`, `:203-221`), so a consumer that requires a `LuaFuncName` ancestor finds no
  declaration (`AuditCallResolution.kt:127`, TC05 and TC06 empty).

## 3. Where
TYPE-25 risks-and-gaps Gap 2.2: the converter locates function nodes only, and returns the declaration. Found by
TYPE-25-06's switch-on suite (DR-20). Blocks TYPE-25-06 Phase 3 (DR-11).
