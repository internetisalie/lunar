---
id: "BUG-157"
title: "A debug session neither ends nor listens again when the debuggee disconnects"
type: "bug"
parent_id: "BUG"
status: "todo"
priority: "medium"
folders:
  - "[[features/bug-fixes|bug-fixes]]"
---

# BUG-157: A debug session neither ends nor listens again when the debuggee disconnects

Found 2026-12-19 in a live MobDebug session: Lunar main `c4071cd1` in GoLand 2026.2.3, debugging a loom-desktop
extension (golua, Lua 5.5) that dials in to port 8172. Traffic, logs and screenshots: `~/.cache/claude-scratch/lunar/loom-desktop-debug/`.

## Reproduction
Start a MobDebug debug session and let a debuggee attach; then close the debuggee's connection (loom-desktop:
reload extensions), once while running and once while paused.

## Expected vs actual
- **Expected:** the session ends, or returns to listening for the next connection.
- **Actual:** idea.log shows `readLoop exiting` → `Disconnected` → `close()`, which closes the `ServerSocket`. The
  session stays up showing "Connected", or, if paused, stale frames with the step buttons enabled. Stepping then does
  nothing and logs nothing, and a reconnecting debuggee gets "connection refused". On the wire: `RUN` / `200 OK`,
  debuggee FIN, IDE FIN/RST, then nothing.

## Notes
Re-listening is DEBUG-05-13 (Could). This bug is the session staying up in a dead state after the connection closes.
