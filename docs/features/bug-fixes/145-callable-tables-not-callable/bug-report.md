---
id: "BUG-145"
title: "A table whose metatable defines __call is not callable to the type engine"
type: "bug"
parent_id: "BUG"
status: "todo"
priority: "medium"
folders:
  - "[[features/bug-fixes|bug-fixes]]"
---

# BUG-145: callable tables are not callable

## 1. Reproduction
One file, either engine:
```lua
local mt = {}
function mt.__call(_, x) return x + 1 end
local C = setmetatable({}, mt)
local r = C(1)
```

## 2. Expected vs Actual
- **Expected:** `C(1)` is a valid call; `r` is `number` (the `__call` function's return, with `C` passed as the
  first argument).
- **Actual:** a `HYPOTHESIS` finding, *{ ... } is not assignable to fun(p)*, and `r` is `unknown`.

Executed with the default (recursive) engine during BUG-143. The linked engine gives the same finding: its linker
resolves `__call` (`LuaLinkCalls.callTable`), but a table converted for a consumer carries no call signature, so a
cross-file callable module (for example awesome's `gears.timer`, `lib/gears/timer.lua:296,302`) loses it.

## 3. Where
No production code outside `lang/psi/types/link/` reads `__call`. BUG-424 named `__call` among the unmodelled
metamethods, but its fix covered the operator metamethods only. The linked converter's limit is recorded in TYPE-25
risks-and-gaps Gap 2.11. A fix belongs in both engines. It does not block TYPE-25-06: both engines miss `__call`
the same way, so cutover changes nothing here.
