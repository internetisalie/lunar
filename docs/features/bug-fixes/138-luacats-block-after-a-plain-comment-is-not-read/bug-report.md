---
id: "BUG-138"
title: "A LuaCATS block directly after a plain `--` comment line is not read"
type: "bug"
parent_id: "BUG"
status: "todo"
priority: "medium"
folders:
  - "[[features/bug-fixes|bug-fixes]]"
---

# BUG-138: a LuaCATS block after a plain `--` line is not read

## 1. Reproduction
One file `al3.lua`:
```lua
-- a plain comment
--- @class CTrig
--- @field id integer

--- @type CTrig
local trigger = { id = -1 }
function trigger.go() end
return trigger
```

## 2. Expected vs Actual
- **Expected:** class `CTrig` with field `id: integer`; `trigger.id` is `integer`.
- **Actual:** no LuaCATS comment is found at offset 0, so `CTrig` is never declared with its fields. The
  TYPE-25 summary's only class part for `CTrig` is the method part holding `go`, and the engine types
  `trigger` as a plain table. Without the `-- a plain comment` line, the block is read correctly.

In the corpus this drops every `@field` of blink.cmp's `blink.cmp.CompletionTrigger`
(`completion/trigger/init.lua:3-21`), whose `@class` follows plain `--` lines.

## 3. Where
The LuaCATS comment is not recognised when its first `---` line directly follows a `--` line; likely in the
lexer's comment merging or the `LuaCatsComment` detection. Shared by the engine and the TYPE-25
summarizer, so it must be fixed before TYPE-25-06's parity gate (DR-11). Found by TYPE-25 DR-09
(risks-and-gaps Gap 2.8).
