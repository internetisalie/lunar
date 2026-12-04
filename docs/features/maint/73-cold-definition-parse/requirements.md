---
id: "MAINT-73"
title: "73: Cold Parse of Definition-Library Files"
type: "feature"
status: "todo"
priority: "medium"
parent_id: "MAINT"
folders:
  - "[[features/maint/requirements|maint]]"
---

# MAINT-73: Cold Parse of Definition-Library Files

## Overview
First-touch AST and LuaCATS parsing of definition-library files dominates cold visit time, and holds the cold reach misses on `uv/_meta.lua`, `vim/lsp.lua` and `ngx.lua` (MAINT-68 risks Gap 2.1).

Goal (v0.21.23): every type-corpus file's snapshot builds in under 250 ms, cold and after an edit.

## Requirements
To be written with the `plan-feature` skill, profile and prototype first.
