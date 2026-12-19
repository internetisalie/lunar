---
id: "BUG-137"
title: "`@field package _f number` declares a field named `package` of type `_f`"
type: "bug"
parent_id: "BUG"
status: "done"
priority: "medium"
folders:
  - "[[features/bug-fixes|bug-fixes]]"
---

# BUG-137: `@field package` is read as a field named `package`

## 1. Reproduction
One file `pkg.lua`:
```lua
---@class Inst
---@field package _f number
---@field g number
local M = {}
return M
```

## 2. Expected vs Actual
- **Expected:** `Inst` has fields `_f: number` and `g: number`; `M._f` is `number`. LuaCATS makes `package`
  a visibility keyword, like `private`, `protected` and `public`.
- **Actual:** the fields are `package: _f` and `g: number`. The engine gives `M.package = ?`, and the
  TYPE-25 summary records a class part with fields `{g, package}`.

In the corpus, every druid `@field package` member (`druid_instance.lua:17-27`) is missing this way.

## 3. Where
`LuaCatsDeclarations.fieldMember` treats `private`, `protected` and `public` as scope keywords, but not
`package`. Shared by the engine and the TYPE-25 summarizer, so it must be fixed before TYPE-25-06's parity
gate (DR-11). Found by TYPE-25 DR-09 (risks-and-gaps Gap 2.8).

## 4. Root Cause
The scope keywords were a lexer and grammar fact, not `fieldMember`'s: the LuaCATS lexer returned `KEYWORD` for
`private`, `protected` and `public` anywhere inside a `@field` tag, and `fieldScope ::= 'private' | 'protected' |
'public'` had no `package`. So `package` lexed as a `NAME` and became the field's `argName`, and `_f` its type.

Adding `package` alone would have broken the opposite case. `fieldScope` matches by token text, so a field named
`package` (the bundled rockspec stubs' `---@field package string Package name`) would also be read as a scope, as
would a type named `package` later in the tag. LuaLS (`script/parser/luadoc.lua`, `case 'field'`) reads a scope
word as the field's name when exactly one name follows it, and as a scope otherwise.

## 5. Fix
- `luacats.flex`: `@field` enters a new `TAG_FIELD_SCOPE` state. There, `private`, `protected`, `public` or
  `package` is a `KEYWORD` only when more than one lone name follows it (LuaLS's rule); anything else drops to
  `TAG_FIELD` unread. The old anywhere-in-the-tag keyword rules are gone, so a later scope word is a name.
- `luacats.bnf`: `fieldScope ::= &KEYWORD ('private' | 'protected' | 'public' | 'package')`, so the lexer's
  decision holds and a `NAME` with the same text is never taken as a scope. Parser and lexer regenerated.
- The rockspec stubs (`rockspec-v30.lua`, `rockspec-v31.lua`) write their field as `---@field public package
  string ...`, which both Lunar and LuaLS read as a field named `package`.
- The stub version (12 to 13), `LuaSummaryIndex` (6 to 7) and `LuaReceiverMemberIndex` (6 to 7) are bumped,
  since the hoisted field names change.

## 6. Verification
- `LuaCatsDeclarationsTest`: `package _f number` gives `_f`; `package string` and `private number` give fields
  named `package` and `private`; `public loaded package` keeps the type `package`; the rockspec form keeps
  `package`.
- `LuaCatsReadingTest.testFieldPackageDeclaresTheFieldAfterTheKeyword`: `M._f` read cross-file is `number` under
  both engines (was `unknown`).
- `LuaSummarizerTest.testFieldPackageScopeNamesTheFieldAfterIt`: the class part holds `{_f, g}` (was `{g,
  package}`).
- `TestLuaCatsLexer.testField`: the scope keyword is lexed in `TAG_FIELD_SCOPE`, and `package string` lexes as
  two names.
