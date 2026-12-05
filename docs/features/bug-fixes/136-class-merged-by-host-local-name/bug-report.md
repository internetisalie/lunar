---
id: "BUG-136"
title: "A class's members are credited to another class whose host local has the same name"
type: "bug"
parent_id: "BUG"
status: "todo"
priority: "medium"
folders:
  - "[[features/bug-fixes|bug-fixes]]"
---

# BUG-136: A class is merged with another whose host local has the same name

## Reproduction
Corpus member prism. `lib/love.lua:629` declares `---@class love.Object` on a local named `Object`;
`engine/core/object.lua:5` declares prism's own `---@class Object`.

## Expected
prism's `Object` has only the members prism gives it; `love.Object`'s `release`, `type` and `typeOf`
stay on `love.Object`.

## Actual
The engine credits `love.Object`'s methods to prism's `Object`, and every prism class inherits them:
653 export paths that no prism value has ([[TYPE-25]] risks-and-gaps DR-02; all 22 sampled paths in that
cluster were engine errors). The class appears to be keyed on the host local's bare name rather than
the declared class name.

## Not established
Which lookup merges them (class-name index key, method collection by `funcName.text`, or member
materialization), and whether completion and diagnostics in the editor show the extra members.
