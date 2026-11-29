---
id: "BUG-127"
title: "A table built by appending to `{}` is inferred as `string[] | { … }`, not `string[]`"
type: "bug"
parent_id: "BUG"
status: "todo"
priority: "medium"
folders:
  - "[[features/bug-fixes|bug-fixes]]"
---

# BUG-127: An appended-to empty table keeps its empty shape as a second arm

## 1. Reproduction
Seen in a live IDE on a test file of a Screeps simulator project (2026-11-29). The function, as written:

```lua
--- Rooms visited by `name` over `ticks` ticks, sampled after each tick.
local function track(name, ticks)
    local rooms, crossings, last = {}, 0, nil
    for _ = 1, ticks do
        sim.tick()
        local c = sim.get(name)          -- SimCreepState|nil
        if c then
            if last and c.room ~= last then
                crossings = crossings + 1
            end
            last = c.room
            rooms[#rooms + 1] = c.room   -- c.room: string
        end
    end
    return rooms, crossings
end

local rooms = track(name, 200)           -- inlay hint: string[] | { … }
```

A smaller form, not yet confirmed to reproduce on its own:

```lua
local function collect(n)
    local out = {}
    for i = 1, n do out[#out + 1] = tostring(i) end
    return out
end
local xs = collect(3)
```

## 2. Expected vs Actual Behavior
**Expected.** `rooms` at the call site is `string[]`. The table is created empty, and every write to
it stores a `string` at `#rooms + 1`. LuaLS infers `string[]` for this shape.

**Actual.** The type hint at the call site is `string[] | { … }`. The element writes produce the
`string[]` arm, and the empty constructor `{}` survives as a separate `{ … }` arm. Code that
iterates the result with `ipairs` works, but the union is noise on every caller and can make a check
against a `string[]` demand fail on the `{ … }` arm.

## 3. Not established
- Whether the smaller form reproduces, and whether a `table.insert(rooms, c.room)` append behaves
  the same way.
- Whether this is a hint-only artefact or the inferred type itself (a hover, and a `---@param xs
  string[]` call checked against it, would tell).
- The declaration hints on the same line show `rooms : { … }` and `last : nil`. They show the type of
  each initializer only, not what the local later holds. That may be the hint's intended scope and is
  not part of this report.
