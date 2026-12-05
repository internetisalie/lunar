---
id: TARGET
type: epic
folders:
  - "[[features]]"
title: "TARGET: Runtime Environment Configuration"
priority: high
status: done
vf_icon: ✅
---
# Target Configuration Requirements (`TARGET`)

The Target Configuration feature manages the runtime environment for Lua code, allowing users to switch between different platforms (e.g., Standard Lua, Redis, LuaJIT) and their respective versions.

| ID | Requirement | Priority | Status | Description |
| :--- | :--- | :---: | :--- | :--- |
| [`TARGET-00`](00-preparatory-activities/requirements.md) | **Preparatory Activities** | **H** | **Completed** | Complete all prerequisite work, including design sign-off and risk mitigation. |
| [`TARGET-01`](01-data-model/requirements.md) | **Target Data Model** | **M** | **Not Implemented** | Define a `Target` configuration combining a `LuaPlatform` and a platform-specific Version string. |
| [`TARGET-02`](02-implicit-level/requirements.md) | **Implicit Language Level** | **M** | **Not Implemented** | Selecting a Target must automatically set the `LuaLanguageLevel` (e.g., Redis implies Lua 5.1). |
| [`TARGET-03`](03-contextual-ui/requirements.md) | **UI Contextual Versions** | **M** | **Not Implemented** | The Project Settings panel must dynamically update the available version options based on the selected Platform. |
| [`TARGET-04`](04-library-resolution/requirements.md) | **Library Root Resolution** | **M** | **Not Implemented** | `PlatformLibraryProvider` must inject the correct standard library and SDK stubs based on the target. |
| [`TARGET-05`](05-luacheck-integration/requirements.md) | **Luacheck Integration** | **M** | **Not Implemented** | Map each Target to its corresponding luacheck `--std` argument via explicit `VersionEntry.luacheckStd` values. |
| [`TARGET-06`](06-migration/requirements.md) | **Target Migration** | **C** | **Not Implemented** | Existing projects using `LuaLanguageLevel` should gracefully migrate to the `Target` model. |
| [`TARGET-07`](07-lua-5.5-stdlib-stubs/requirements.md) | **Lua 5.5 Standard-Library Stubs** | **C** | **Full** | Bundle `runtime/standard/lua-5.5/` API stubs (the 5.4 set plus the 5.5 manual delta: `table.create`, `math.frexp`/`ldexp`, `_VERSION`, …) so the 5.5 target gets stdlib completion/type-inference. Depends on SYNTAX-09. |
| [`TARGET-08`](08-on-demand-definition-libraries/requirements.md) | **On-demand Definition Libraries** | **C** | **Full** | Consume community LuaLS/LuaCATS definition libraries (love2d, busted, luassert, …) for third-party libs, fetched & enabled on demand and registered via an `AdditionalLibraryRootsProvider`. Done 2026-08-04; TC 6 verified live. |
| [`TARGET-09`](09-addon-auto-detection/requirements.md) | **Definition-library Auto-detection** | **S** | **Not Implemented** | Suggest an applicable definition library from the upstream LuaLS addon's own `words` patterns, via a Lua-file editor banner. Never fetches without a click. Depends on TARGET-08. |
| [`TARGET-12`](12-luajit-runtime-stubs/requirements.md) | **LuaJIT Runtime Stubs** | **S** | **Full** | Bundle `runtime/luajit/luajit-2.{0,1}/`: the Lua 5.1 stdlib plus `jit`, `bit`, `ffi` and LuaJIT's extension modules, as part of the LuaJIT platform. |
| [`TARGET-11`](11-neovim-definition-library/requirements.md) | **Neovim (`vim.*`) Definition Library** | **S** | **Full** | A pinned catalog entry registering Neovim's own `runtime/lua` LuaCATS tree, so enabling it declares `vim`. Depends on TARGET-08, BUG-503, BUG-504, BUG-509 and BUG-510 (all done), and BUG-517. |
| [`TARGET-14`](14-luals-project-configuration/requirements.md) | **LuaLS/EmmyLua Project Configuration** | **M** | **Not Implemented** | Read `.luarc.json`, `.luarc.jsonc` and `.emmyrc.json`: `runtime.path` resolves `require`, `workspace.library` folders are definitions, `runtime.version` sets the target. |
| [`TARGET-15`](15-installable-platforms/requirements.md) | **Installable Platforms** | **S** | **Not Implemented** | Definition libraries carry runtime settings (addon `config.json` `settings`, scoped search roots, preloaded modules); the built-in platforms become bundled libraries. |

---

## Target Mapping Table

| Platform | Version | Implicit Language Level | Library Root |
| :--- | :--- | :--- | :--- |
| **Standard** | 5.1 | Lua 5.1 | `runtime/standard/lua-5.1/` |
| **Standard** | 5.2 | Lua 5.2 | `runtime/standard/lua-5.2/` |
| **Standard** | 5.3 | Lua 5.3 | `runtime/standard/lua-5.3/` |
| **Standard** | 5.4 | Lua 5.4 | `runtime/standard/lua-5.4/` |
| **Standard** | 5.5 | Lua 5.5 † | `runtime/standard/lua-5.5/` |
| **LuaJIT**   | 2.0 | Lua 5.1 | `runtime/luajit/luajit-2.0/` |
| **LuaJIT**   | 2.1 | Lua 5.1 | `runtime/luajit/luajit-2.1/` |
| **Redis**    | 5   | Lua 5.1 | `runtime/redis/redis-5/` |
| **Redis**    | 6   | Lua 5.1 | `runtime/redis/redis-6/` |
| **Redis**    | 7+  | Lua 5.1 | `runtime/redis/redis-7/` |
| **Tarantool**| 2.10| Lua 5.1 | `runtime/tarantool/tarantool-2.10/` |
| **OpenResty**| latest | Lua 5.1 | `runtime/ngx/ngx-latest/` |
| **Pandoc**   | latest | Lua 5.4 | `runtime/pandoc/pandoc-latest/` |

† Lua 5.5 language level (`LUA55`) shipped in SYNTAX-09; the `lua-5.5/` standard-library stub set is delivered by [`TARGET-07`](07-lua-5.5-stdlib-stubs/requirements.md).
