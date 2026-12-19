---
id: "BUG-166"
title: "A test run after a linked-engine test can have the engine switch flip and restart the daemon mid-highlighting"
type: "bug"
parent_id: "BUG"
status: "todo"
priority: "low"
folders:
  - "[[features/bug-fixes|bug-fixes]]"
---

# BUG-166: the engine switch's lazy flip detection leaks between tests

## 1. Reproduction (observed once)

Full switch-off suite with `LuaLinkedPreGateTest` ordered just before `LuaBareFunctionTypeTest` (Gradle runs
previously failed classes first): `testBareLocalMayBeCalledWithAnyArguments` failed because
`LuaTypeEngineSwitch.flipped` restarted the daemon during its highlighting. A rerun was green.

## 2. Expected vs actual

Expected: a test's result does not depend on which test ran before it. Actual: the switch's flip is detected
lazily, in the next test, and the restart lands inside that test's highlighting.

## 3. Root cause

Not traced. Suspect: the switch value a linked-engine test sets is restored in tear-down, but the flip is only
observed on the next read, which happens in the following test.

## 4. Fix strategy

Not planned. Test isolation only; no user-visible effect.
