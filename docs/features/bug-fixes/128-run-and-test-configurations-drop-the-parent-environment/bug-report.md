---
id: "BUG-128"
title: "Lua run and test configurations start the process with no inherited environment: no HOME, no LANG"
type: "bug"
parent_id: "BUG"
status: "done"
priority: "high"
folders:
  - "[[features/bug-fixes|bug-fixes]]"
---

# BUG-128: Run and test configurations drop the parent environment

## 1. Reproduction
Create a Lua test configuration from the gutter or the context menu, or a Lua run configuration, without
opening its editor, and run a program that reads `HOME`. Seen in use on 2026-11-29: a Go-based test runner
launched by a Lua test configuration logged `Unable to set go plugins root` because `HOME` was unset.

## 2. Expected vs Actual Behavior
**Expected.** The process inherits the IDE's environment, as the platform's `EnvironmentVariablesData.DEFAULT`
and Lunar's own LuaRocks run configuration (ROCKS-04-08) do.

**Actual.** The process starts with only the variables Lunar sets itself (`LUA_PATH`, `LUA_CPATH`, `PATH`).

## 3. Root cause
`LuaRunConfigurationOptions` and `LuaTestRunConfigurationOptions` declare `environmentProcess` as
`string("")`. Both configurations' `environmentVariables` getters read it with `toBoolean()`, so an unset
value is `false`, and `EnvironmentVariablesData.configureCommandLine` then sets
`ParentEnvironmentType.NONE`. `LuaRocksRunConfiguration` already declared `string("true")`.

## 4. Fix
Both options now default `environmentProcess` to `"true"`. `BaseState` does not serialize a value equal to
its default, so a configuration saved with the old default reads as passing the parent environment; one
the user switched off explicitly keeps `"false"`.

## 5. Tests
`TestLuaRunConfiguration.testPassParentEnvDefaultsOn` and
`LuaTestRunConfigurationTest.testPassParentEnvDefaultsOn` assert a new configuration passes the parent
environment and that an explicit `false` round-trips. Both fail with the default set back to `""`.
