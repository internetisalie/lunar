---
id: "TARGET-15"
title: "15: Installable Platforms — Definition Libraries That Carry Runtime Settings"
type: "feature"
status: "todo"
priority: "medium"
parent_id: "TARGET"
folders:
  - "[[features/target/requirements|requirements]]"
---

# TARGET-15: Installable Platforms

## Overview
A platform (`LuaPlatform`: Standard, LuaJIT, OpenResty, Pandoc, Redis, Valkey, Tarantool) is a closed
enum compiled into Lunar. With its version it forms a `Target`, which picks the language level and the
bundled stdlib stubs under `runtime/<platform>/<version>`. It has no say in how `require` resolves:
resolution reads one project-wide `package.path` (source-path setting plus rockspec-derived patterns,
`lang/path/PathConfiguration`). Neovim's `vim.*`, by contrast, is a definition library fetched on demand
(TARGET-08/11), not a platform. Parent: [[features/target/requirements|TARGET]].

Resolution is a property of the host, and hosts differ: Neovim searches `lua/?.lua` along its runtimepath,
OpenResty uses `lua_package_path`, Redis and Valkey scripts cannot `require` at all, and an embedding
application may resolve per script directory and preload host modules.

Seen on loom-desktop (`~/Documents/src/loom/loom-desktop`), a Go application that runs Lua extensions on
golua: it preloads `loom` and `loom.ui` into `package.loaded` (`internal/ext/lua/module.go`) and replaces
the file searcher (`internal/ext/lua/lua.go`) so `require("a.b")` reads `<extension dir>/a/b.lua` — each
extension is its own root, with no `?/init.lua`. Under Lunar, `require("loom")` has nothing to resolve to,
and two extensions each holding a `util.lua` collide in the project-wide module map.

A platform is mostly data. This feature makes that data installable through the definition-library
mechanism (TARGET-08 fetch/pin/enable, TARGET-09 auto-detection) instead of compiling it in.

## Scope

### In Scope
- A definition library may declare **runtime settings**, read from its LuaLS addon `config.json`
  `settings` (TARGET-09 reads only `words` and defers the rest): `Lua.runtime.version`,
  `Lua.runtime.path`, `Lua.runtime.builtin` (stdlib modules switched off), `Lua.runtime.special`,
  `Lua.diagnostics.globals`, `Lua.workspace.library`.
- Lunar-specific keys in the same manifest, which LuaLS ignores, for what the addon format cannot say:
  **directory-scoped search roots** (a pattern applies only to `require`s from files under its root),
  **preloaded modules** (a module name answered by a `---@meta` file, never by the search path), and
  `require` not available.
- A library that declares runtime settings is a **platform library**. At most one is active per project;
  any number of type-only libraries may be active beside it.
- The built-in platforms become bundled platform libraries. Code-backed features (Redis/Valkey
  inspections, documentation providers, the Redis server launcher) stay in Lunar and key off the platform
  id the active library declares.
- One settings reader shared with TARGET-14; a project's `.luarc.json` overrides the library.
- loom-desktop as the live fixture: a platform library with `loom`/`loom.ui` stubs and per-extension roots.

### Out of Scope
- New syntax from a library: the language level stays the closed set 5.1–5.5 plus LuaJIT (TARGET-13).
- Generating stubs from a host's source (e.g. from loom-desktop's Go API); that is the host's tooling.
- Publishing a loom-desktop library to the catalog.

## Requirements
| ID | Requirement | Priority | Status | Description |
|----|-------------|----------|--------|-------------|
| TARGET-15-01 | Runtime settings from the addon manifest | M | Not Implemented | An enabled library's `config.json` `settings` set the language level, search patterns, switched-off stdlib modules and extra globals. |
| TARGET-15-02 | Scoped search roots | M | Not Implemented | A search pattern may be scoped to a directory; a `require` resolves only through patterns whose root contains the requiring file, plus unscoped ones. |
| TARGET-15-03 | Preloaded modules | M | Not Implemented | A library may name modules it preloads; `require` of such a name resolves to the library's `---@meta` declaration and is never reported unresolved. |
| TARGET-15-04 | One platform library per project | M | Not Implemented | Enabling a second runtime-declaring library replaces the first; type-only libraries are unaffected. |
| TARGET-15-05 | Built-in platforms as bundled libraries | S | Not Implemented | Standard, LuaJIT, OpenResty, Pandoc, Redis, Valkey and Tarantool are bundled platform libraries; platform-specific inspections keep working. |
| TARGET-15-06 | Project configuration overrides | S | Not Implemented | With TARGET-14, a project's `.luarc.json`/`.emmyrc.json` overrides the active library's settings, through one shared reader. |
| TARGET-15-07 | `require` unavailable | C | Not Implemented | A platform library can declare that `require` does not exist (Redis/Valkey); a call to it is reported. |

## Acceptance
On loom-desktop with its platform library enabled: `require("loom")` in `examples/extensions/hello/init.lua`
resolves, `loom.session()` completes and navigates to its stub, and with a `util.lua` in two extensions
each `require("util")` goes to its own extension's file.
