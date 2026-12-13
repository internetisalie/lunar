---
id: "REDIS-08"
parent_id: "REDIS"
type: "feature"
status: "todo"
priority: "low"
folders:
  - "[[features/redis/requirements|requirements]]"
title: "REDIS-08: Local Redis Script Debug Host"
---

# REDIS-08: Local Redis Script Debug Host

**Requirement**: Let a user debug a Redis Lua script with Lunar's full debugger by running it on a
local, Lunar-shipped Redis host: a miniredis server whose Lua runtime speaks MobDebug, so the
script stops in the same debugger as a plain Lua program. It sits beside REDIS-02, which debugs on
the user's real server over the server-side Lua debugger protocol.
**Priority**: Could
**Status**: Not Implemented

## Why

The server's own debugger (REDIS-02) forks a copy of the server by default and discards the
script's writes, and its variable display and breakpoint model are coarse. Lunar's MobDebug
debugger already has conditional breakpoints, structured variables, watches and evaluate. A local
host puts a Redis script under that debugger, with no Redis server needed.

## Facts this rests on

| Fact | Source |
| :--- | :--- |
| miniredis implements about 220 commands; it leaves out cluster, server administration, `MIGRATE`, `OBJECT`, `FUNCTION`/`FCALL`, `SCRIPT DEBUG` and `SCRIPT KILL` | miniredis `README.md`, *Commands* and *Not supported* (v2.41.0, 2026-11-25) |
| miniredis is a Go library with no binary of its own; it serves RESP over TCP | miniredis repository and README |
| Scripts run on gopher-lua v1.1.1 (Lua 5.1); `cjson` is loaded through a JSON shim | miniredis `go.mod`, `cmd_scripting.go` |
| Its Lua issues (about 20, all closed) concern the Redis–Lua bridge (reply type mapping, `cjson` null, missing libraries, atomicity), none the Lua language itself | GitHub issue search, 2026-12-13 |
| miniredis and gopher-lua are MIT; the repository carries copied-in code (`gopher-json`, `fpconv`, `geohash`, `hyperloglog`, `metro`) | GitHub licence API; repository listing |
| Our golua fork has a MobDebug server over a debugger hub, but golua is a different VM (Lua 5.4) from gopher-lua | `github.com/internetisalie/golua` `debugger/`, `debugger/mobdebug/` |

## Requirements

| ID | Requirement | Priority | Status | Description |
| :--- | :--- | :---: | :--- | :--- |
| REDIS-08-01 | Debug host binary | M | Not Implemented | A Go program that starts miniredis on a port, runs scripts on gopher-lua with a MobDebug hook, and dials the IDE's MobDebug listener. |
| REDIS-08-02 | Line hook in gopher-lua | M | Not Implemented | Breakpoints, stepping, stack frames, locals and evaluate on gopher-lua, ported from the golua fork's debugger hub. |
| REDIS-08-03 | Source mapping | M | Not Implemented | A script sent by `EVAL` stops in the editor file it came from, not an anonymous chunk. |
| REDIS-08-04 | Seed data | S | Not Implemented | An optional seed file in the Redis Script run configuration: Redis commands, one per line as `redis-cli` reads them, applied after the server is ready and before the script runs, with an option to `FLUSHDB` first. It works on every local server kind (local binary, Docker, this debug host) and is refused for a remote connection. miniredis's `DUMP` handles string keys only, so seeding is by commands, not dump and restore. |
| REDIS-08-05 | Run configuration | S | Not Implemented | A REDIS-01 Redis Script configuration can target the local host as a third launch kind of `LuaRedisServerLauncher`. A debug run starts the IDE's MobDebug listener, launches the host with the listener's address, waits for readiness, applies the seed file, then runs `EVAL`. |
| REDIS-08-06 | Bridge parity | S | Not Implemented | `cmsgpack`, `bit` and `struct` available as on the server, or their absence reported clearly. |
| REDIS-08-07 | Distribution | M | Not Implemented | Built for every platform the plugin offers and published from `lua-prebuilt` (TOOLING-09), with a third-party notices file covering every linked module and every copied-in directory. |
| REDIS-08-08 | Fidelity statement | S | Not Implemented | The run configuration says the host is not the user's server: a script that passes here can still differ there. |

## Spikes before planning

| DR | Question | Fail action |
| :--- | :--- | :--- |
| DR-1 | Can gopher-lua take a per-line hook without patching its interpreter loop, and how much of the golua fork's hub carries over? | If the loop must be patched, cost the fork's upkeep against gopher-lua releases before planning. |
| DR-2 | Notices audit: run `go-licenses` on the host binary and check each copied-in directory for its own licence. | A copyleft licence anywhere in the tree stops distribution until it is replaced or cleared. |

## Depends on

- REDIS-01 (connections and run configuration, done).
- DEBUG-05's attach configuration, which accepts a debuggee that dials the IDE.
- TOOLING-09, the `lua-prebuilt` repository, for distribution.
