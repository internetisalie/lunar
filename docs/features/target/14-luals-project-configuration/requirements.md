---
id: "TARGET-14"
title: "14: LuaLS and EmmyLua Project Configuration"
type: "feature"
status: "todo"
priority: "medium"
parent_id: "TARGET"
folders:
  - "[[features/target/requirements|requirements]]"
---

# TARGET-14: LuaLS and EmmyLua Project Configuration

## Overview
Projects written for LuaLS keep their configuration in `.luarc.json` (or `.luarc.jsonc`); EmmyLua projects
use `.emmyrc.json` with largely the same keys. Lunar reads none of them: the files get only an icon
(`lang/LuaFileIconProvider.kt`) and JSON validation (SCHEMA). A project that relies on them loses its
`require` search paths, its definition libraries and its Lua version under Lunar. Parent:
[[features/target/requirements|TARGET]].

Seen on go-screeps, whose `.luarc.json` is:

```json
{
  "runtime.version": "Lua 5.4",
  "runtime.path": ["?.lua", "?/init.lua", "bots/starter/?.lua", "bots/raider/?.lua"],
  "workspace.library": ["bots/types/library"],
  "workspace.checkThirdParty": false
}
```

- `require("screeps")` does not reach `bots/types/library/screeps.lua`, so the local `screeps` has no type
  and Go to Declaration on `screeps.PART.ATTACK` goes nowhere.
- 162 of the project's 208 Luacheck warnings are on the definition stubs in `bots/types/library`
  (unused `self`, `target`, `x`, `y` in empty-bodied declarations), because nothing marks the folder as
  definitions.

## Scope

### In Scope
- Reading `.luarc.json`, `.luarc.jsonc` and `.emmyrc.json` at the project root, both the flat
  (`"runtime.path"`) and nested (`{"runtime": {"path": …}}`) key forms.
- The keys below; others are ignored without error.
- Re-reading the file when it changes.

### Out of Scope
- Diagnostics configuration (`diagnostics.*`) and formatting settings.
- Writing the file from Lunar's settings.
- `.luarc.json` files below the project root.

## Functional Requirements

| ID | Requirement | Priority | Description |
|----|-------------|----------|-------------|
| TARGET-14-01 | **Search paths** | M | `runtime.path` entries resolve `require`, in addition to Lunar's own source path. |
| TARGET-14-02 | **Library folders** | M | `workspace.library` folders are definitions: their symbols resolve and `require` searches them, and their files are not checked as project code (no Lunar inspections, no Luacheck run). |
| TARGET-14-03 | **Language level** | S | `runtime.version` (`Lua 5.1` … `Lua 5.5`, `LuaJIT`) sets the target when the project has not set one explicitly. |
| TARGET-14-04 | **Precedence** | S | An explicit Lunar project setting wins over the file; the settings page shows which values come from the file. |
| TARGET-14-05 | **Globals** | C | `diagnostics.globals` names are treated as declared globals. |

## Acceptance
On go-screeps: `require("screeps")` resolves to `bots/types/library/screeps.lua`, Go to Declaration on
`screeps.PART.ATTACK` reaches its `---@field ATTACK` line, and Inspect Code reports no findings in
`bots/types/library`.
