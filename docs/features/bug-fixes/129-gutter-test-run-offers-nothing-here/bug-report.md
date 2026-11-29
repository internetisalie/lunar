---
id: "BUG-129"
title: "The gutter run button on a Lua test offers \"Nothing here\" unless the file names lunity or busted"
type: "bug"
parent_id: "BUG"
status: "done"
priority: "high"
folders:
  - "[[features/bug-fixes|bug-fixes]]"
---

# BUG-129: The gutter test run button offers "Nothing here"

## 1. Reproduction
In a Lua file whose text contains neither `lunity` nor `busted`, and whose name does not start with
`test_` or end in `_test.lua`/`_spec.lua`, declare `function test_exits() end`. The gutter shows a run
icon beside it. Clicking it opens a popup reading *Nothing here*. Seen in use on 2026-11-29 with a
project test runner (`bin/scenario`) set as the Lua Test template's interpreter.

## 2. Expected vs Actual Behavior
**Expected.** Every line the gutter marks as a test offers *Run* and *Debug*, and the configuration it
creates uses the interpreter set on the Lua Test configuration template, falling back to the project
runtime when the template sets none.

**Actual.** The popup is empty. In files where a configuration is created, its interpreter is always
the project runtime, so a runner set on the template is ignored.

## 3. Root cause
Two disagreements in `run/test/LuaTestRunConfigurationProducer.kt`:

- **The marker and the producer use different tests for "this is a test".**
  `LuaTestRunLineMarkerProvider` marks any `test_` function and any `describe`/`it`/`context` call.
  The producer's `isTestFile` accepts only a file named `test_*`, `*_test.lua` or `*_spec.lua`, or one
  whose text contains `lunity` or `busted`. `RunLineMarkerContributor.withExecutorActions` finds no
  producer for a marked line outside those files and shows *Nothing here*. RUN-05's spec
  (`docs/features/debug/run-05-test-runner/requirements.md`, RUN-05-07) asks for AST-based detection and
  sets no file-naming rule.
- **The producer overwrote the template's interpreter.** `LazyRunConfigurationProducer` starts from a
  copy of the template, and both setup functions then assigned `LuaToolResolver.resolveRuntime(project)`
  to `configuration.interpreter` whenever a project runtime was bound.
- **The framework was chosen by substring.** `detectFramework` picked busted for any file containing
  `describe` or `it(` anywhere, so a Lunity file with `function test_role_on_exit()` (`exit(`) ran as
  busted and failed with *Busted is not configured*.

## 4. Fix Strategy
- `isTestFile` also accepts a file containing what the line marker marks: a `test_` function
  declaration or a `describe`/`it`/`context` call at the start of a line.
- `detectFramework` picks busted only for a file mentioning busted or containing a `describe`/`it`/`context`
  call at the start of a line, the same pattern `isTestFile` uses.
- Both setup functions stop assigning the interpreter. An unset interpreter already resolves to the
  project runtime when the configuration runs (`resolveInterpreter`).

## 5. Test Strategy
In `LuaTestRunConfigurationTest`:
- `testProducerAcceptsMarkedTestFunctionInAnyFile`: `exits.lua` with `test_exits` produces a configuration.
- `testProducerIgnoresFileWithoutTests`: `helpers.lua` with no test produces none.
- `testProducerDetectsLunityDespiteItSubstring`: `test_role_on_exit` produces a Lunity configuration.
- `testProducerKeepsTemplateInterpreter`: with a project runtime bound and the template's interpreter set
  to `/opt/runner/scenario`, the produced configuration keeps `/opt/runner/scenario`.

Against the original producer, all but `testProducerIgnoresFileWithoutTests` fail.
