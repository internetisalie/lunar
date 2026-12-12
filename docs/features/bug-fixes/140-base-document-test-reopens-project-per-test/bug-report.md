---
id: "BUG-140"
title: "Every BaseDocumentTest opens a fresh light project, so the suite pays a project open per test"
type: "bug"
parent_id: "BUG"
status: "done"
priority: "medium"
folders:
  - "[[features/bug-fixes|bug-fixes]]"
---

# BUG-140: every `BaseDocumentTest` opens a fresh light project

## 1. Reproduction
Run any two tests of a `BaseDocumentTest` subclass, for example `TestLuaPosition`. Each test's
output carries its own `LuaEnvRedetectionStartup` warning, because the project's startup activities
run again for each test. A full suite run of `cce9b174` logged 604 of them.

## 2. Expected vs Actual
- **Expected:** consecutive light tests reuse one light project, as `LightPlatformTestCase` does
  when the descriptor is unchanged.
- **Actual:** every test opens a new light project.
  - On a quiet machine each test costs about 0.5 s instead of about 0.1 s.
  - On the contended libvirt builder it costs about 5 s, and 68 classes extend this fixture.

## 3. Root Cause
- `BaseDocumentTest.before` (`src/test/kotlin/net/internetisalie/lunar/BaseDocumentTest.kt`) assigns
  `myProjectDescriptor = LightProjectDescriptor()` on every test.
- `LightPlatformTestCase.doSetup` reuses the open project only when
  `ourProjectDescriptor.equals(descriptor)` (`LightPlatformTestCase.java:279` in `intellij-community`).
- `LightProjectDescriptor` does not override `equals`, so a new instance never matches, and
  `initProject` runs for every test.

## 4. Fix Strategy
- Use one `LightProjectDescriptor` for every test: a private companion `SHARED_DESCRIPTOR` that `before`
  assigns.
- Reusing the project exposed state that tests had leaked into it. `LuaProjectSettings.State` (language
  level, target and source path) outlives a test, so `BaseDocumentTest.after` resets it before tearing
  the fixture down.

## 5. Test Strategy
This is a test-fixture change with no production behaviour. The check is that the full suite stays
green with the project reused, so no test depends on a fresh project, and that the suite's test time
on CI drops below `45cabada`'s 628 s.
