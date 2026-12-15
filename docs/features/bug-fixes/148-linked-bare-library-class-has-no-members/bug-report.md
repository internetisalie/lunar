---
id: "BUG-148"
title: "Under the linked engine a bare stdlib @class has no members, nor does a project method on a stub class"
type: "bug"
parent_id: "BUG"
status: "todo"
priority: "high"
folders:
  - "[[features/bug-fixes|bug-fixes]]"
---

# BUG-148: a bare stdlib class has no members under the linked engine

## 1. Reproduction
Run with `-PlinkedEngine`:
- `LuaUnhostedClassResolutionTest.testStdlibClassResolvesWithItsMembers`
- `LuaUnhostedClassResolutionTest.testTypeAnnotationWithAStdlibClassCompletes`
- `TypeElevenDr01ResidualTest.testAProjectDeclaredMethodOnAStubClassTracksThatProjectFile`

## 2. Expected vs Actual
- **Expected:** `package`, declared by a bare `---@class package` in the bundled stdlib, has its members
  (`package.path`), and `---@type package` completes them; a method a project file declares on a stub-defined class
  is a member of that class. The recursive engine gives all three.
- **Actual (linked engine):** *an implicit field (`package.path = ""`) must be a member. Found: []*;
  *`---@type package` must complete the class's members. Found: []*; *a project-declared method must be a member of
  the stub-defined class; got []*.

## 3. Where
Not traced past the tests. Each class's members come from a bundled stub file that has no host declaration for the
tag, so the suspect is how such a file's tag becomes a `classParts` entry (design §3.2, I4, I5). Found by TYPE-25-06's
switch-on suite (TYPE-25 risks-and-gaps DR-20). Blocks TYPE-25-06 Phase 3 (DR-11).
