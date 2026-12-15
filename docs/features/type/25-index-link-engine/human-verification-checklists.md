---
id: "TYPE-25-CHECKLIST"
title: "Verification Checklists"
type: "qa"
parent_id: "TYPE-25"
folders:
  - "[[features/type/25-index-link-engine/requirements|requirements]]"
---

# Verification Checklists: TYPE-25 — Index-Then-Link Type Engine

TYPE-25-06 Phase 5 runs these in GoLand with the `verify-in-ide` skill, against PR 3's plugin build, for
requirement TYPE-25-R-07. Each scenario names the caret position it needs; a result counts only after the
screenshot shows the caret where the step puts it.

**Project.** A fresh project holding two files, and nothing else:

`lib.lua`:
```lua
---@class Builder
---@field name string The builder's name.
local Builder = {}

---@return Builder
function Builder.new() return setmetatable({}, { __index = Builder }) end

---@param name string
---@return Builder
function Builder:setName(name) self.name = name return self end

---@param age? number
---@return Builder
function Builder:setAge(age) return self end

return Builder
```

`use.lua`:
```lua
local Builder = require("lib")
local b = Builder.new()
local r = b:setName("x")
    :setAge()
b:setName(1)
print(b.name)
```

## 1. The engine in use

### Scenario 1.1: the switch defaults on
- **Setup**: the project above, open.
- **Steps**:
  1. Find Action, `Registry...`, filter `lunar.types.linkedEngine`.
- **Expected**: the key is listed with value `true`, not modified.
- **Result**: ⬜ Pass / ⬜ Fail

## 2. Surfaces

### Scenario 2.1: inlay hints
- **Setup**: `use.lua` open, inlay hints enabled for Lua.
- **Steps**:
  1. Look at the end of lines 3 and 4.
- **Expected**: the method-chain hint after `:setName("x")` and after `:setAge()` reads `Builder`.
- **Result**: ⬜ Pass / ⬜ Fail

### Scenario 2.2: completion
- **Setup**: `use.lua` open. Add a line 7, `b.`, with the caret after the `.`.
- **Steps**:
  1. Basic completion (Ctrl+Space).
- **Expected**: the list holds `name`, `setName` and `setAge`. Remove line 7 afterwards.
- **Result**: ⬜ Pass / ⬜ Fail

### Scenario 2.3: member navigation
- **Setup**: `use.lua` open.
- **Steps**:
  1. Ctrl+click `new` in `Builder.new()` on line 2.
- **Expected**: `lib.lua` opens with the caret on `new` in `function Builder.new()` (line 6).
- **Result**: ⬜ Pass / ⬜ Fail

### Scenario 2.4: colon-call navigation
- **Setup**: `use.lua` open.
- **Steps**:
  1. Ctrl+click `setAge` on line 4.
- **Expected**: `lib.lua` opens with the caret on `setAge` in `function Builder:setAge(age)` (line 14).
- **Result**: ⬜ Pass / ⬜ Fail

### Scenario 2.5: type inspections
- **Setup**: `use.lua` open, the default inspection profile.
- **Steps**:
  1. Hover the argument `1` on line 5.
  2. Hover `:setAge()` on line 4.
- **Expected**: step 1 shows an error that `number` is not assignable to `string`; step 2 shows no
  `Too few arguments` (the parameter is optional).
- **Result**: ⬜ Pass / ⬜ Fail

### Scenario 2.6: documentation
- **Setup**: `use.lua` open.
- **Steps**:
  1. Caret on `name` in `b.name` on line 6; Quick Documentation (Ctrl+Q).
- **Expected**: the popup shows the type `string` and the text `The builder's name.`
- **Result**: ⬜ Pass / ⬜ Fail
