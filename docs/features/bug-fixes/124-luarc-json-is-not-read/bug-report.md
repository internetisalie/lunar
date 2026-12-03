---
id: "BUG-124"
title: "A LuaLS project's `.luarc.json` is ignored: its search paths, libraries and Lua version have no effect"
type: "bug"
parent_id: "BUG"
status: "cancelled"
priority: "medium"
folders:
  - "[[features/bug-fixes|bug-fixes]]"
---

# BUG-124: `.luarc.json` is not read

## Reproduction
go-screeps' `.luarc.json`:

```json
{
  "runtime.version": "Lua 5.4",
  "runtime.path": ["?.lua", "?/init.lua", "bots/starter/?.lua", "bots/raider/?.lua"],
  "workspace.library": ["bots/types/library"],
  "workspace.checkThirdParty": false
}
```

Open the project with Lunar and run Inspect Code.

## Expected
A project written for LuaLS behaves under Lunar as its `.luarc.json` describes:
- `runtime.path` entries resolve `require`;
- `workspace.library` folders are definitions: their symbols resolve, and their files are not
  checked as project code;
- `runtime.version` sets the language level.

## Actual
Nothing reads the file; `.luarc.json` appears in `src/main` only as a file icon
(`lang/LuaFileIconProvider.kt`). On go-screeps the definitions resolved only because the library
folder is inside the project, and **162 of the 208 Luacheck warnings are on those definition stubs**
(`bots/types/library`: unused `self`, `target`, `x`, `y` in empty-bodied declarations).

## Context
Found 2026-11-28. Projects written for LuaLS keep their configuration in `.luarc.json`. The SCHEMA
epic already validates the file's JSON (`docs/features/schema/requirements.md`). Supporting the file
is feature-sized; this report records the gap.

## Resolution
Reclassified as a feature: supporting the file is new functionality, not a defect. Tracked as
[TARGET-14](../../target/14-luals-project-configuration/requirements.md).
