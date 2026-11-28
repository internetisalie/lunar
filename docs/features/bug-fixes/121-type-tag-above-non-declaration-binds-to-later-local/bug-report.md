---
id: "BUG-121"
title: "An `@type` tag above a statement it cannot bind to types a local further down"
type: "bug"
parent_id: "BUG"
status: "todo"
priority: "medium"
folders:
  - "[[features/bug-fixes|bug-fixes]]"
---

# BUG-121: a `---@type` with no bindable statement on the next line is carried forward

## Reproduction
Reproduced on go-screeps `bots/raider/colony.lua:271-300`. Reduced fixture of that shape, not yet run:

```lua
---@alias BodyPartType "move"|"work"|"carry"

---@return BodyPartType[]
local function build() return { "move" } end

local cond = os.time() > 0
---@type BodyPartType[]|nil
if cond then
    cond = false
end
local body = nil
if cond then
    body = build()
end
return body
```

## Expected
No findings. LuaLS binds a doc comment on its own line only to an accepted source on the next line
(`bindDocWithSources`, `script/parser/luadoc.lua` lines 2197-2199 at the corpus pin a58fc7b0; the
accepted types are `bindDocAccept`, line 2235: locals, assignments, table fields, functions,
`return`, `...`, calls). An `if` line holds none, so the tag binds to nothing and is ignored.

## Actual
In go-screeps the tag is applied to `local body`, five lines down: ten errors of the form
*nil | undefined[] | { ... } is not assignable to undefined[]* on `local body = nil` and on every
`body = ...`. The declared type also displays as `undefined[]`, although `BodyPartType` is an
`@alias` declared in the project's `bots/types/library/screeps.lua`; whether that is a second defect
is not established.

## Context
Found on go-screeps, 2026-11-28 (see BUG-120 for the related trailing-tag binding).
