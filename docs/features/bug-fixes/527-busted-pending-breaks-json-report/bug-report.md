---
id: "BUG-527"
title: "A busted spec that calls `pending(...)` produces no test tree: busted 2.3.0's JSON handler fails to encode the report"
type: "bug"
parent_id: "BUG"
status: "done"
priority: "low"
folders:
  - "[[features/bug-fixes|bug-fixes]]"
---

# BUG-527: a spec with `pending(...)` produces no test tree

## 1. Reproduction

Seen on the builder with busted 2.3.0 (`/usr/local/bin/busted`) while capturing fixtures for BUG-526.

1. Create `spec/pend_spec.lua`:
   ```lua
   describe("outer group", function()
     it("passes", function()
       assert.are.equal(1, 1)
     end)
     pending("is not done yet")
   end)
   ```
2. Run `busted --output=json spec/pend_spec.lua`, or run the spec from Lunar with
   *Run 'Lua Tests: pend_spec.lua'*.

## 2. Expected vs Actual
- **Expected**: the test tree shows `passes` as passed and `is not done yet` as ignored (pending).
- **Actual**: busted prints `Failed to encode test results to json: type 'function' is not supported
  by JSON.` instead of a report, and exits 0. Without a JSON report, Lunar builds no test tree; the
  console output is all the user sees.

Reproduced with exactly this file on 2026-10-26. In the larger BUG-526 fixture spec,
`busted --output=json --filter="is not done yet"` also reproduced it on its own, so the `pending`
entry is the cause. A spec with an `it("name")` that has no function body produced a report with no entry for
that test.

## 3. Root cause

An upstream busted 2.3.0 defect, confirmed on the builder (`/usr/local/share/lua/5.1/busted/`):

- `busted/init.lua:71` registers `pending` with `busted.register('pending', pending, { default_fn =
  function() end })`, so every pending element has `element.attributes.default_fn`, a function.
- `outputHandlers/base.lua` `handler.format` copies the element with `copyElement`, which skips
  function values only at the top level. `attributes` is copied by reference, function included.
- `outputHandlers/json.lua` `suiteEnd` encodes the whole report with `pcall(json.encode, …)`
  (dkjson). dkjson rejects the function, and the handler writes `Failed to encode test results to
  json: type 'function' is not supported by JSON.` in place of the report.

A probe handler that walked the report at suite end found exactly one function value:
`pendings.1.element.attributes.default_fn`.

On the Lunar side, `LuaTestCommandLineState.buildBustedCommandLine` passed `--output=json`, and
`LuaTestOutputToEventsConverter.processBustedOutput` returns early when the output holds no JSON
object, so no tree is built. The converter already maps the `pendings` section to ignored nodes.

## 4. Fix strategy

Chosen: a small Lunar-shipped output handler shim, not the fallback message.

- `src/main/resources/lua/lunar/busted_json.lua` builds busted's own `busted.outputHandlers.json`
  handler and subscribes one `{ 'suite', 'end' }` callback ahead of it that replaces the four report
  sections with copies holding only tables, strings, numbers and booleans (with a cycle guard). The
  report keeps the shape of busted's own, so the converter is unchanged.
- It ships the way the rockspec bridge scripts already do: listed in `LuaRocksBridgeFiles.RESOURCES`
  and extracted to the IDE temp directory; `LuaRocksBridgeFiles.bustedJsonOutputHandler()` returns
  its path, and the busted command line passes `--output=<that path>`. busted loads any
  `--output` value ending in `.lua` with `dofile` (`busted/modules/output_handler_loader.lua`).
- The fallback (detecting the encoder message) was not needed: the shim is about 40 lines of Lua and
  gives the user the tree, which the message would not.

RUN-09's full handler would replace this shim; it does not depend on it.

## 5. Test strategy

- `LuaTestReportTreeTest.testPendingTestIsIgnoredNode`: a report captured from busted 2.3.0 through
  the shim (`src/test/resources/busted/pending.json`) builds `passes` as passed and
  `is not done yet` as ignored.
- `LuaTestReportTreeTest.testBustedRunWithPendingSpecBuildsTree`: runs the real `busted` with the
  extracted shim on the reproduction spec and asserts the same tree. It is skipped when `busted` is
  not on `PATH` (the CI image has no busted; the builder has 2.3.0).
- `LuaTestRunnerTest` command-line tests now expect `--output=<extracted shim path>`.

## 6. Notes

- This is likely an upstream busted defect. `outputHandlers/base.lua`'s `copyElement` drops
  function-valued fields only at the top level of the element. A nested function value in a pending
  entry would then reach `dkjson`, which rejects it. This has not been confirmed.
- A Lunar-side fix depends on the route taken. RUN-09 (a Lunar-shipped busted output handler) would
  not use busted's JSON encoder. Short of that, Lunar could detect the encoder failure message and
  tell the user why the tree is empty.
- Root cause and fix strategy are not established. Run `plan-bug` before fixing.

## Resolution

Fixed by the Lunar output handler shim described in §4. With stripping disabled in the shim, the
end-to-end test fails with busted's `Failed to encode test results to json` message and an empty
tree; with it enabled, the tree has the passed test and the pending test as ignored.
