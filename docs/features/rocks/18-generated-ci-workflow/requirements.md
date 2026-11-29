---
id: "ROCKS-18"
title: "18: Generated CI Workflow"
type: "feature"
status: "todo"
priority: "medium"
parent_id: "ROCKS"
folders:
  - "[[features/rocks/requirements|requirements]]"
---

# ROCKS-18: Generated CI Workflow

## Overview
The LuaRocks project generator (`LuaRocksProjectGenerator`, scaffolding in `LuaRocksScaffolder` and
`LuaRocksTemplates`) writes a rockspec, the main module, an optional busted `spec/`, a `Makefile` with
`test`, `lint` and coverage targets, `.gitignore` and `setup.lua`. It writes no CI. A new project should
be able to start with a workflow that runs those same targets on every push and pull request.

## Requirements
| ID | Requirement | Priority | Status | Description |
|---|---|---|---|---|
| ROCKS-18-01 | Wizard option | M | Not Implemented | The generator offers a *CI workflow* option, off by default, with a choice of GitHub Actions (`.github/workflows/`) or Gitea Actions (`.gitea/workflows/`). |
| ROCKS-18-02 | Workflow runs the Makefile | M | Not Implemented | The workflow sets up the selected Lua (or LuaJIT) version and LuaRocks, installs the rockspec's dependencies (`luarocks install --deps-only`), and runs the Makefile's `test` and `lint` targets. |
| ROCKS-18-03 | Version matrix | S | Not Implemented | When more than one Lua version is chosen, the workflow runs a matrix over them. |
| ROCKS-18-04 | Valid as generated | M | Not Implemented | The generated workflow passes a schema check, and a project generated with busted enabled goes green on its first run. |

## Open questions
- Which setup actions to pin (the community `leafo/gh-actions-lua` and `gh-actions-luarocks`, or a
  Lunar-published action backed by TOOLING-09's prebuilt binaries).
- Whether an existing project gets the same output from a *New → Lua CI Workflow* action.

## Dependencies
None. TOOLING-09 would let the workflow use Lunar's own binaries.
