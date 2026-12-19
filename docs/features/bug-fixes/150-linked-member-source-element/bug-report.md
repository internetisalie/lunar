---
id: "BUG-150"
title: "Under the linked engine a @field member has no source element and a method member's is its declaration, not its name"
type: "bug"
parent_id: "BUG"
status: "done"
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

## 4. Root Cause
`LuaLinkedTypeConverter.sourceOf` located function nodes only, and returned their `LuaFuncDecl` on every route
(Gap 2.2). A summary held no offset for a `@field` tag, so a field member's source was null and nothing could find
the tag. The recursive engine anchors a member differently by route: its class door gives a method's `LuaFuncDecl`
and a field's tag (its host declaration when the class comes from a stub), and its value route (`resolveGlobal`,
the graph's `putGraphMember`) gives the method's name inside `LuaFuncName`.

## 5. Fix
- `LuaSummaryLocations.fields` (new): per table, the tag offset of each `declaredFields` name, recorded by
  `LuaSummaryAnnotations.addFields` (`LuaRawTable.declaredAt`), renumbered by `LuaCanonicalForm` and serialized after
  the function offsets, outside the digest. `LuaSummaryIndex` version 8 → 9.
- `LuaLinkedTypeConverter`: a value's table member is anchored on the method's `LuaFuncNameMethod` (else its last
  `LuaFuncNameProperty`), else the field's tag; a class door member keeps the `LuaFuncDecl`, else the tag of the
  first part declaring the field (design §3.7). `LuaLinkReader.classParts` exposes the parts to the converter.

With the switch off nothing changes: the recursive engine reads no summary, and the version bump rebuilds
`LuaSummaryIndex` once.

Residual: `LuaCatsStubAstParityTest.testSourceElementIsTagOnAstPathAndDeclOnStubPath` asserts the recursive engine's
stub path, which returns the host declaration because a stub has no tag PSI. The linked engine has no stub path; it
returns the tag on both arms, so the stub assertion still fails under the switch (Gap 2.2). That is an expectation
for TYPE-25-06 Phase 4, not a defect: the tag is what Quick Documentation, TYPE-13 and the audit harness read.

## 6. Verification
Under `-PlinkedEngine`, red at `313c9571` and green with the fix: `LuaTypeDoorReadTest` TC05, TC06 and TC07,
`LuaFieldQuickDocTest` (both), Type13's field case, and the new `LuaLinkedConversionDetailTest`
`testAFieldMemberSourceIsItsTag` and `testAMethodMemberOfAGlobalIsItsName`. `LuaLinkedTypeConverterTest`
`testFunctionMemberSource` now expects the name inside `LuaFuncName`, as the recursive value route gives.

Mutations, each restored byte-identically:
- the class door's field source dropped (`declarationOf(value)` alone): TC05, TC07, both `LuaFieldQuickDocTest`
  cases, Type13's field case and `testAFieldMemberSourceIsItsTag` go red;
- a value's method source back to the declaration (no `nameOf`): TC06, `testAMethodMemberOfAGlobalIsItsName` and
  `testFunctionMemberSource` go red.
