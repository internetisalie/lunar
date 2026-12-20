# Change Log

## [0.21] — On-demand definition libraries, and the completion fixes needed to make them work

- **A `@class` local's own table is not checked as an instance of a class** (BUG-165). The table a `---@class`
  local is declared with, as in `local a = {}`, is the class itself, but when it reached a field or variable of
  the class, as in `a.f = a` with `---@field f A`, or `return self` in a method declared `---@return A`, it was
  reported as *Missing required field 'f'*. As in LuaLS,
  that table is no longer checked for the class's fields; a table built as an instance of the class still is ([8b42ca7e](https://github.com/internetisalie/lunar/commit/8b42ca7e)).
- **A `@class` local built from another value is that class** (BUG-146). A local declared `---@class B: A` and
  initialized from a value of another type, such as `local b = a` or `local M = component.create("p")`, was typed as
  the union of that value and `B`, so `return self` in a method declared `---@return B` was reported as
  *`{ ... } | A | B` is not assignable to `B`*. As in LuaLS, such a local is now its class; a table constructor
  initializer (`local M = {}`) still supplies the class's fields ([7435c7dc](https://github.com/internetisalie/lunar/commit/7435c7dc)).
- **Debugging ends when the debuggee goes away** (BUG-157, BUG-158, BUG-169). When the debuggee closed its
  connection, the session stayed up showing *Connected*, or its last paused frames, and stepping did nothing. Now a
  program that exits ends the session with its exit code. A program that keeps running after closing its
  connection, as with `mobdebug.done()`, keeps running in the session: the console says debugging has ended, its
  output continues there, and the session ends when it exits or when you press Stop. A debuggee that never
  connected within 5 seconds was logged as an IDE internal error; the debugger now says that no debuggee connected
  to the port, and ends the session ([4eea1adf](https://github.com/internetisalie/lunar/commit/4eea1adf)).
- **The debugger shows shared tables and infinite numbers, and evaluates each watch once per pause**
  (BUG-159, BUG-160, BUG-523). A table that appeared in more than one place, such as `_ENV` in a second stack
  frame or `_G` inside `_ENV`, showed as `nil`, and `math.huge` was missing from its table. These now
  show the table itself, and `inf`, `-inf` and `nan`. Every watch was evaluated twice after each pause
  and step; it is now evaluated once, and the top frame's variables are there from the start of the pause ([a9633533](https://github.com/internetisalie/lunar/commit/a9633533)).
- **`---@field package` fields, and LuaCATS blocks after a plain comment, are read** (BUG-137, BUG-138).
  `---@field package _f number` declared a field named `package` of type `_f`; `package` is now a scope
  keyword like `private`, `protected` and `public`, and as in LuaLS a scope word followed by a single name
  (`---@field package string`) is still the field's name. A `---` block that directly followed a plain `--`
  line was treated as a plain comment, so its classes, fields, parameters and returns were ignored; it is now
  read as LuaCATS ([bef2c10c](https://github.com/internetisalie/lunar/commit/bef2c10c)).
- **Debugger frames and the current line resolve for relative paths** (DEBUG-05, BUG-463). A
  debuggee that reports its files relative to the debug base directory, such as a golua host or a
  script started by a relative name, showed every frame as `<internal C>`, and a step or pause
  left no current-line marker. Lunar now resolves stack frames and pause positions against the
  session's working directory. Frames also read the untruncated file name, so a script whose path
  is 60 characters or longer shows its frames too ([14eb4fd5](https://github.com/internetisalie/lunar/commit/14eb4fd5)).
- **A line breakpoint can be set on the first statement of any block** (BUG-485, BUG-161). The first
  statement of a file, a function body, a loop body or an `if`/`else` branch refused a Lua line
  breakpoint, and Ctrl+F8 there created a Redis Lua line breakpoint instead, which a Lua debug
  session never stops at. These lines now take a Lua line breakpoint, and Redis Lua line breakpoints
  are offered only in projects whose target is Redis or Valkey. The Breakpoints dialog also shows a
  Redis breakpoint's line number correctly, where it showed the line above ([9a248cd8](https://github.com/internetisalie/lunar/commit/9a248cd8)).
- **Debugging works in an environment Lunar provisioned** (BUG-538). The debugger needs luasocket,
  and a provisioned environment did not have it, so Debug stopped with *module 'socket' not found*.
  Provisioning an environment with LuaRocks now installs luasocket into it, and warns if that
  fails. When luasocket is missing at debug time, Lunar says so and, in an environment it
  provisioned, offers to install it; elsewhere it shows the `luarocks install luasocket` command ([97979924](https://github.com/internetisalie/lunar/commit/97979924)).
- **luacheck reads the project's `.luacheckrc`** (BUG-451). Lunar passed luacheck the target's
  `--std` on every run, which overrides `.luacheckrc` and luacheck's own defaults for rockspecs and
  busted specs, so those files reported their globals as undefined. Lunar now adds the target's
  standard only when luacheck finds no `.luacheckrc` or is run with `--no-config`, and never when the
  luacheck arguments in settings set `--std` themselves ([06dbc279](https://github.com/internetisalie/lunar/commit/06dbc279)).
- **Busted specs that call `pending(...)` show a test tree** (BUG-527). busted 2.3.0 failed to write
  its JSON report for a spec with a pending test, so the test tree stayed empty. Lunar now runs busted
  with its own output handler, which writes the same report without the values JSON cannot hold, and
  shows pending tests as ignored ([1e228a30](https://github.com/internetisalie/lunar/commit/1e228a30)).
- **luacheck findings appear for files with errors** (BUG-452). luacheck exits with code 2 when it
  reports an error, such as a syntax error, and Lunar treated that as a crash: it discarded every
  finding and showed only *luacheck exited with code 2*. Only a fatal exit (code 3) is now a
  failure ([55cce94a](https://github.com/internetisalie/lunar/commit/55cce94a)).
- **A file that annotates the same classes many times is checked in seconds, not minutes** (BUG-96).
  Each `---@type` or `---@param` naming a class built its own copy of the whole class, with every
  member of every class its signatures reach, and checking then joined those copies to one another.
  Lunar now builds each class once per file and gives every annotation a light view of it with its
  own members and declared parameters. fallo's 514-line `init.lua` is checked in about 1 s instead
  of about 80 s, and druid's `druid_instance.lua` in about 5 s instead of about 21 s. Some findings
  that repeated a class or function type once per copy now name it fewer times, and some that were
  reported as errors only because of those copies are now hypotheses ([caf54ba2](https://github.com/internetisalie/lunar/commit/caf54ba2)).
- **The gutter run button works on every test it marks** (BUG-129). A `test_` function or a
  `describe`/`it` block in a file that did not mention lunity or busted, and was not named like a test
  file, showed a run icon whose popup read *Nothing here*. It now offers Run and Debug, and a Lunity
  file is no longer run as busted because a name such as `on_exit(` contains `it(`. A configuration
  created from the gutter or the context menu also keeps the interpreter set on the Lua Test template,
  such as a project's own test runner, instead of replacing it with the project runtime ([3746a30d](https://github.com/internetisalie/lunar/commit/3746a30d)).
- **Lua run and test configurations pass the IDE's environment to the process** (BUG-128). A configuration
  created from the gutter or context menu started its program with no inherited environment, so `HOME`,
  `LANG` and the rest were unset. It now inherits the environment, as LuaRocks configurations already did,
  unless *Include system environment variables* is switched off ([9d7014a9](https://github.com/internetisalie/lunar/commit/9d7014a9)).
- **Re-checking a large file after an edit is faster** (BUG-97). The checker no
  longer re-reads everything a variable holds each time it returns to it, skips the uses a variable has
  already paired, and stops copying and hashing types and error lists to answer questions it
  could answer directly. Re-checking luals' 5 164-line `script/parser/compile.lua` after an edit takes
  about 0.7 s instead of about 1.1 s. Its findings are unchanged ([d36a1f7b](https://github.com/internetisalie/lunar/commit/d36a1f7b)).
- **An edit inside a function body no longer re-analyses every file that uses a type declared there** (MAINT-67).
  A file that used a LuaCATS class, alias or method declared in another file was re-analysed after
  any edit to that file, even one inside a function body that left the declaration as it was. Lunar
  now remembers what each declared type it read looked like, and an edit that leaves those types as
  they were no longer re-analyses the file on their account. A file that reads a value another file infers, or that
  is analysed while one of its dependencies is itself still being analysed, is still re-analysed
  after an edit to that dependency ([cd78d93c](https://github.com/internetisalie/lunar/commit/cd78d93c)).
- **Typing in one file no longer re-analyses every other file** (MAINT-69). An edit that changed what
  the project's indexes hold, such as adding a `local` inside a function, made Lunar treat every
  analysed file as out of date. Lunar now notes which global, class, alias and member names each
  file's analysis looked up, and which files declared them. An edit elsewhere now re-analyses a file
  only when one of those names gains or loses a declaring file, or when a file it depends on changes ([63755f02](https://github.com/internetisalie/lunar/commit/63755f02)).
- **Type information for files you are not editing survives memory clean-up** (BUG-105). Lunar
  kept each file's type analysis only for as long as the IDE kept the file itself loaded, and the IDE
  unloads files no editor shows at every garbage collection. An edit elsewhere then re-analysed them
  from scratch, although nothing they depend on had changed. Lunar now keeps the 256 most recently
  analysed files loaded, releasing them first if memory runs short ([9d168f45](https://github.com/internetisalie/lunar/commit/9d168f45)).
- **A file's type findings no longer depend on the order the checker reaches its code** (BUG-114). The
  checker judged each value against each use once, against whatever it had worked out by then, and
  kept the verdict, so the same file could get different findings, messages and severities depending
  on the order its parts were examined. It now builds the whole picture first and judges every value
  and use once against the final result. A false return-type mismatch in penlight's `pretty.lua` is gone ([2ce76095](https://github.com/internetisalie/lunar/commit/2ce76095)).
- **A method's arguments bind to the parameters they name** (BUG-117). A method whose `---@param` tags
  were written in a different order than its parameters bound a call's arguments to the wrong
  parameters, producing false *is not assignable* reports. Lunar now orders a method's parameters by
  its signature and matches each tag by name. Projects re-index once after updating ([d4714672](https://github.com/internetisalie/lunar/commit/d4714672)).
- **A field declared optional stays optional when code reads it** (BUG-118). A class field declared
  `---@field node? T` was treated as required once code read it, so an empty table or a partial literal
  was reported as *Missing required field*. Lunar now keeps the declared optionality ([d1a3e69c](https://github.com/internetisalie/lunar/commit/d1a3e69c)).
- **A mismatch against what the code merely uses is no longer an error because the value also reaches an unrelated
  `@param`** (BUG-116). A parameter passed to one function that declares `---@param obj Plain` had every failure of
  its own, including the fields other code reads from it, reported as an error. Only a failure of a declared
  contract is an error now; the rest stay hypotheses ([411cd844](https://github.com/internetisalie/lunar/commit/411cd844)).
- **Type checking takes a fraction of the time on a file whose tables share fields across hundreds of
  sites** (BUG-97). Variables that flow into one another both ways are now one node in the analysis,
  where each used to hold a copy of everything the others hold, so the work grew with the square of
  the group. Deciding whether a value meets a declared contract reads the variable's own constraints,
  gathering a variable's values stops once every reachable value is found, and a value/use pair
  already checked is skipped without allocating. Checking the 5 164-line parser that sets `start` and
  `finish` on hundreds of tables takes about 1 s instead of about 30 s, and it now finishes within the
  analysis time limit, so it reports the findings a longer limit always found. Each variable still
  reports at its own place. A union in a message can list its members in a different order, a mismatch
  is no longer listed once per way of writing its union, and three false errors on a generic `Result`
  return become hypotheses ([ee04d88c](https://github.com/internetisalie/lunar/commit/ee04d88c), [db80f6c0](https://github.com/internetisalie/lunar/commit/db80f6c0), [07c8b217](https://github.com/internetisalie/lunar/commit/07c8b217)).
- **Whether a type mismatch is reported no longer depends on the order variables were declared in**
  (BUG-112). A value that reaches a call through two variables, one of which may also hold something
  the analysis cannot model, was reported as a certain error or quietly dropped depending on which
  variable came first in the file. It is now treated as uncertain either way ([691d8c2a](https://github.com/internetisalie/lunar/commit/691d8c2a)).
- **The `else` of a `type(x) == "table"` check no longer still holds arrays** (BUG-111). With
  `---@param cmd string|string[]`, the `else` branch of `if type(cmd) == "table"` still treated `cmd`
  as `string | string[]`, so `self.cmd = cmd` against a `string` field was reported as not assignable.
  A table check now rules out every table-shaped member of the type: arrays, classes and table
  literals as well as plain tables ([faf4e5ac](https://github.com/internetisalie/lunar/commit/faf4e5ac)).
- **A value's inferred type no longer depends on the order the code uses it in** (BUG-110). When a
  value was used in several ways — joined with `..` in one function, measured with `#` in another —
  its type came from whichever use the analysis happened to reach first. Moving an unrelated call
  could therefore change a hover from `string` to `any[] | string | { ... }`, and the variables
  sharing a value through a call could each show a different type. The first use in the code now
  decides, wherever it is reached from. A wrong argument count at the first call of a class method
  is now reported once, on the call, rather than also on the method name ([05db859c](https://github.com/internetisalie/lunar/commit/05db859c)).
- **Type checking takes less time on a file that annotates one generic class many times** (BUG-96).
  Resolving a variable's type gathered each value reaching it once for every variable it passed
  through, and hashed a table value again each time, and checking a table against a table type
  rebuilt the table's member list once for every field the type names. Each value is now gathered
  once per resolution and each member list built once per check, with the same results. On a
  514-line file with 32 annotations of one generic class, checking takes about 475 s instead of
  870 s, which is still far too slow to use ([db15d51c](https://github.com/internetisalie/lunar/commit/db15d51c), [f41e613a](https://github.com/internetisalie/lunar/commit/f41e613a)).
- **A nested array type keeps every level** (BUG-109). `---@type string[][]` was read as
  `string[]`, so `local t = {{'a'}}` was reported as not assignable, including against a union with a
  `string[][]` arm such as `string|string[]|string[][]`. Each `[]` suffix is now one array level, at
  any depth: the type displays as `string[][]`, indexing it gives a `string[]`, and a constructor
  nested to the wrong depth or holding the wrong element type is still reported ([51dc06bb](https://github.com/internetisalie/lunar/commit/51dc06bb)).
- **A chained call has its last call's type** (BUG-100). In `a():b()`, the result was given `a()`'s
  type, so passing `getGeneric(h):resolve()` where its declared return was expected, or calling a
  method on it, was reported against the wrong class. Each call in a chain now resolves its method
  on the previous call's result, the same as `local r = a(); r:b()`, and a call whose method cannot
  be found gives an unknown result ([3c318542](https://github.com/internetisalie/lunar/commit/3c318542)).
- **A table constructor can be assigned to an array type** (BUG-481). `---@type string[]` on
  `local xs = {}` was reported as *`{ ... }` is not assignable to `string[]`*, and so was passing
  `{ 1, 2 }` to a `number[]` parameter. A constructor whose positional entries all fit the element
  type, or that has none, is now accepted, including against a union with an array arm such as
  `Foo|Foo[]`. A constructor holding an entry of the wrong type, or a value that is not a table, is
  still reported ([835e1946](https://github.com/internetisalie/lunar/commit/835e1946)).
- **A method whose `self` is a constrained generic reports only the field it lacks** (BUG-94). In
  `---@generic T: SomeClass` with `---@param self T` on a `:` method, `self` now reads as `SomeClass`:
  a field the class declares is accepted and one it does not declare is reported as undefined.
  `return self` for `---@return T` is no longer reported as a missing field or a mismatch. A
  `---@param self X` tag on any `:` method is no longer counted as an extra argument, and no longer
  types the method's first declared parameter ([ee20d284](https://github.com/internetisalie/lunar/commit/ee20d284)).
- **Assigning a wrong value to a class field is reported once, on that line** (BUG-75). With
  `---@type integer` on `m.x = 1`, a later `m.x = true` was also reported on the earlier, valid
  assignment. And `t.x = {}`, with `---@field x A`, was reported as a missing required field.
  The wrong assignment is still reported on its own line, and a table written to a class-typed
  field is no longer checked for missing fields ([c50df276](https://github.com/internetisalie/lunar/commit/c50df276)).
- **A call that passes `...` or another call's results is no longer reported as too few arguments**
  (BUG-81). `f(...)` and `f(g())` supply as many values as are available at run time, so Lunar no
  longer counts them as one argument. A `---@param b integer|nil` parameter may also be omitted,
  like `b?`. A call that really leaves a required parameter unset is still reported ([aee94e4e](https://github.com/internetisalie/lunar/commit/aee94e4e)).
- **An optional or overloaded return is no longer reported as a mismatch** (BUG-85, BUG-91). A
  function declared `---@return number?` that returns `nil`, one declared `---@return number, number?`
  that returns a single value, and one whose `---@overload` returns a different type, were all
  reported as "not assignable". They are now accepted, and a return of any other type is still reported ([96161006](https://github.com/internetisalie/lunar/commit/96161006)).
- **Type checking a large file repeats less work** (MAINT-61). Each pass of the type checker
  compared every value of a variable with every use again, even pairs it had already checked. It
  now checks only the pairs that are new since its last look at that variable. The findings it
  reports are unchanged ([d3841670](https://github.com/internetisalie/lunar/commit/d3841670)).
- **An edit rebuilds only the types it can change** (MAINT-63, BUG-108). Lunar used to discard every cached
  file's types after any edit. A file's cached types now stay valid until a file they were built
  from changes, or until an edit can change the index lookups they resolved through. Large projects
  re-check far fewer files after each edit ([8dad422c](https://github.com/internetisalie/lunar/commit/8dad422c), [d29d9e7b](https://github.com/internetisalie/lunar/commit/d29d9e7b)).
- **Analysing a very large file no longer fails intermittently** (BUG-103). A file whose types
  link a great many values together, such as the Lua language server's parser, could abort its
  analysis with a stack overflow when it was the first thing read in a fresh IDE session. The same
  analysis now completes every time ([bceb8e3e](https://github.com/internetisalie/lunar/commit/bceb8e3e)).
- **`require` of a module with no project file resolves to nothing** (BUG-102). A bare `require("checks")`, `require("log")` or similar, naming a module that has no file in the project, jumped to and took its types from an unrelated directory's `init.lua`. That also tied unrelated files into a `require` cycle, so findings in them changed with the order files were opened and after a restart. A bare name now matches `<name>.lua` or `<name>/init.lua` only ([1f5f43e4](https://github.com/internetisalie/lunar/commit/1f5f43e4)).
- **Type inference after an edit is faster** (MAINT-65). A call with no function argument no longer
  resolves the callee's type to look for a callback to seed, so it no longer builds the callee
  file's types inside the caller's. On large projects,
  types are ready sooner after an edit ([4035acf4](https://github.com/internetisalie/lunar/commit/4035acf4)).
- **`---@cast` now changes a variable's type** (BUG-99). A variable narrowed with `---@cast name T`,
  `+T`, `-T` or `-?` kept its original type for every later use, so values the cast excluded were
  still reported as "not assignable" at those uses and at the callers that passed them. The cast now
  takes effect from the next statement on, including a cast on the first line of a function body ([bf6575f9](https://github.com/internetisalie/lunar/commit/bf6575f9)).
- **A `require`d `@class` module is one class** (BUG-98). A local holding a module whose returned
  table is annotated `@class` was reported as `Class | { ... } is not assignable to { ... }` on its
  member accesses. The class annotation and the table constructor now merge into a single class, so
  both its methods and its constructor fields resolve ([ac896053](https://github.com/internetisalie/lunar/commit/ac896053)).
- **The packages browser keeps up with what you install** (BUG-64, BUG-65, BUG-66, BUG-69). The
  Installed tab lists each rock as `name  version` and refreshes after an install, update or
  uninstall. An installed rock with a newer version shows an update marker and an Update button in
  both tabs. An error replaces stale search results ([1292322e](https://github.com/internetisalie/lunar/commit/1292322e)).
- **Rocks with computed rockspecs are described** (BUG-68). A rock whose rockspec builds its fields
  from variables, such as `luacheck`, showed no license, homepage or dependencies. Its rockspec is
  now evaluated in an empty environment to read them ([1292322e](https://github.com/internetisalie/lunar/commit/1292322e)).
- **The dependency tool window is named on its stripe** (BUG-67). Until first opened, its stripe
  button read *LuaRocks*; it now reads *LuaRocks Dependencies* ([1292322e](https://github.com/internetisalie/lunar/commit/1292322e)).
- **Lua tools on your PATH are found on first use** (BUG-63). Until you clicked *Discover* in the
  Toolchain settings, Lunar acted as if no Lua was installed, even with `lua` and `luarocks` on
  `PATH`. The first time a project opens with no tools registered, Lunar now discovers them and
  says what it registered ([fe669c6a](https://github.com/internetisalie/lunar/commit/fe669c6a)).
- **`require` resolves into libraries the way Lua does** (BUG-62). A bare `require("util")` could
  resolve to a nested file inside an installed library, such as busted's `luassert/util.lua`. Inside
  any library (installed rocks, definition libraries, search-path directories, the target's
  standard library), a module now resolves only to the file at its own path ([8139001f](https://github.com/internetisalie/lunar/commit/8139001f)).
- **A broken rockspec no longer floods the IDE log** (BUG-52). Every `.rockspec` that failed to
  evaluate, test fixtures included, wrote a warning and a Lua stack trace to `idea.log`. These
  failures are now logged at debug level ([3a446f9e](https://github.com/internetisalie/lunar/commit/3a446f9e)).
- **The dependency tree knows your own rocks and the Lua runtime** (BUG-54). Each rock developed in
  the project was flagged as *required but not installed*, and its `lua >= 5.1` entry was looked up
  as an installed rock. A project rock now shows its rockspec's version and path and is never
  flagged, and the `lua` entry is checked against the configured runtime's version ([7e01f08f](https://github.com/internetisalie/lunar/commit/7e01f08f)).
- **A rock with several rockspecs is one rock** (BUG-53). A project holding a development rockspec
  beside a `rockspecs/` archive of releases showed every archived version as a separate rock, and
  derived module search roots from the archive. Lunar now keeps one rockspec per package: the
  development rockspec if there is one, otherwise the highest version ([1ab9da0a](https://github.com/internetisalie/lunar/commit/1ab9da0a)).
- **Config files are not flagged for creating globals** (BUG-57). Every field of a `.rockspec`, and the
  settings in `.luacheckrc` and `.busted`, were reported as *Global creation*. These files declare
  their content as globals, so the inspection now skips them; a misspelled rockspec field is still
  reported by the rockspec schema check ([a8c7adb8](https://github.com/internetisalie/lunar/commit/a8c7adb8)).
- **External Libraries is easier to read** (BUG-60). The standard library appeared twice, under two
  names, and the search-path directories appeared as bare, identical `5.4` folders whatever the
  project's Lua version. The standard library is now listed once, titled by the target, and each
  search-path directory is listed by its path. The default search path follows the target's version ([59f851da](https://github.com/internetisalie/lunar/commit/59f851da)).
- **Rockspecs are evaluated only in a trusted project, and only as data** (BUG-50). Lunar ran every
  `.rockspec` in a project as soon as it was opened, with the whole standard library available, so a
  rockspec could run commands or write files. It now evaluates rockspecs only after you trust the
  project, and in an empty environment, as LuaRocks itself does ([fa1e079c](https://github.com/internetisalie/lunar/commit/fa1e079c)).
- **Rock source root folders keep their names** (BUG-61). In the Project view, a folder marked as a
  rock source root showed only the gray *rock source root* tag. It now shows its name with the tag ([514b5cf7](https://github.com/internetisalie/lunar/commit/514b5cf7)).
- **Package search shows one row per package** (BUG-59). The LuaRocks Packages search listed a
  row for every published version, so a rock with many releases pushed other matches down the list.
  Each package now has one row showing its newest version, and the detail pane's version picker
  offers every version. An installed rock is marked for update when its installed version is older
  than the newest ([68e1d80d](https://github.com/internetisalie/lunar/commit/68e1d80d)).
- **Lunar has its own icons**. The placeholder rocket is gone. Lua files, the plugin logo and the
  four tool windows (LuaRocks dependencies, LuaRocks packages, Redis Functions, Lua Test Matrix) have
  New UI icons in light and dark variants, drawn at 20 px for the tool window stripe. Rockspecs,
  `.luacheckrc`, `.busted`, StyLua configs, `.luarc.json`, `.lunar-env.json` and LuaCov reports each
  get their own icon in the Project view. The run configuration types, the LuaRocks project wizard,
  package and dependency rows, and the Publish, Build Workspace, Import LuaCov Report, Lua Console
  and Run Test Matrix actions use these icons or the platform's own ([a9d31397](https://github.com/internetisalie/lunar/commit/a9d31397)).
- **The packages browser describes rocks you have not installed** (BUG-58). Selecting any rock that
  was not installed showed "Could not load metadata", with License and Homepage stuck on
  "(loading)". Lunar now downloads the rock's rockspec from the rocks server with the configured
  LuaRocks and shows its summary, description, license, homepage and dependencies. The rockspec is
  read, never run. Popular packages you already have offer Uninstall rather than Install ([afe9c550](https://github.com/internetisalie/lunar/commit/afe9c550)).
- **The packages browser opens on luarocks.org's popular packages** (BUG-56). The Marketplace tab
  with an empty search showed "Nothing to show". It now lists the week's most-downloaded rocks when
  the tool window opens, and prompts for a search when that list cannot be fetched. Installing a
  package from the popular list takes its latest version ([a02a97cb](https://github.com/internetisalie/lunar/commit/a02a97cb)).
- **The packages browser can create the project's rock tree** (BUG-55). In a project with no
  `lua_modules` or `.luarocks` tree, the *LuaRocks Packages* tool window said "No project rock tree"
  and offered no way to install anything. It now offers *Initialize LuaRocks project*, which runs
  `luarocks init` in the project root with the configured LuaRocks; the browser then installs into
  the new tree ([54d502fe](https://github.com/internetisalie/lunar/commit/54d502fe)).
- **The standard library is known on Lua 5.5** (TARGET-07). A project targeting Standard 5.5 had no
  standard library at all: `print`, `io`, `table` and the other libraries offered no completion,
  documentation or navigation, and calls into them were not type-checked. Lua 5.5 now has its own
  declarations, following the 5.5 reference manual: `table.create`, `math.frexp` and `math.ldexp`
  are declared, `coroutine.close` may be called without an argument, `utf8.offset` returns where the
  character ends as well as where it starts, `collectgarbage` accepts `"param"`, and `_VERSION` is
  `"Lua 5.5"`. `file:setvbuf`, `package.preload` and `package.config` are declared under their manual
  names ([5e3b3a1e](https://github.com/internetisalie/lunar/commit/5e3b3a1e)).
- **The standard library is known on Lua 5.2, 5.3 and 5.4** (BUG-46). On those language levels the
  `math`, `string`, `os`, `debug` and `coroutine` libraries, `utf8` on 5.3 and 5.4, and `bit32` on 5.2
  offered no completion, documentation or navigation, and calls into them were not type-checked. Each
  level now declares the functions its reference manual documents, with that version's signatures:
  for example `math.tointeger` and `string.pack` from 5.3, and `coroutine.close` and the two-part
  `math.randomseed` from 5.4. Functions a version removed, such as `string.gfind` on 5.2 or
  `math.pow` on 5.3, are not offered there; `getfenv` and `setfenv` are gone from 5.2 and 5.3, and
  `warn` is declared on 5.4 ([4cb5e7e1](https://github.com/internetisalie/lunar/commit/4cb5e7e1)).
- **Wrong argument counts are reported for functions declared in your project's other files**
  (BUG-38). A call that passed too few or too many arguments to a global function or table member
  declared with `---@param` in another of your project's files was not reported. Lunar now reports
  *Too few arguments* and *Too many arguments* there, as it does for a function in the same file.
  Functions from the bundled standard library and definition libraries, and functions with an
  `---@overload`, are not counted ([53ec4288](https://github.com/internetisalie/lunar/commit/53ec4288)).
- **Typing inside an unfinished function no longer logs an error** (BUG-36). While a `local function`
  or `function` was missing its `end`, resolving a name in it, opening the structure view or
  generating its documentation could write an internal error to the IDE log, which GoLand reported as
  a plugin exception ([9d4bf784](https://github.com/internetisalie/lunar/commit/9d4bf784)).
- **Go to Class lists a Lua class once** (BUG-35). A class whose name GoLand also knows as a Go type,
  such as `Box` or `Base`, was listed several times in Go to Class, and every entry opened the same
  declaration ([fb13889a](https://github.com/internetisalie/lunar/commit/fb13889a)).
- **Generic functions infer their result from each call, and honour their constraints** (TYPE-14, BUG-34). A
  call to a function annotated with `@generic` — a global from another file, a method, or a parameter
  written `T|nil` or `fun(a: T)` — no longer raises *string is not assignable to T*. `T` is now
  recognised inside `T[]`, `T|nil`, `fun(...)` and `table<K, V>`. A type argument can be any type:
  `table<string, Widget|nil>`, `Box<string[]>` and `table<string, table<string, number>>` are read
  whole, where an argument that was not a plain name left only the name before `<` as the type and
  the rest as description. A call to a function, in the same file or a global from another file,
  now types its result from the arguments: `first(xs)` with `xs: string[]` is a `string`, `wrap(1)`
  returning `T[]` is a `number[]`, and `get(t)` with `t: table<string, number>` returning `V` is a
  `number` (a `Widget|nil` for `t: table<string, Widget|nil>`). Each call is typed on its own, so
  `ident("x")` and `ident(1)` give `string` and `number`. A constrained parameter
  (`---@generic T : string`) checks each argument as a parameter declared with that type does, so
  `f(1)` reports *number is not assignable to string*. Inside the function, a parameter of type
  `T : Base` has `Base`'s fields, typed and offered by completion after `p.`. A parameter written
  `` `T` `` takes its type from the class name passed as a string: `new("Widget")` returns a `Widget`.
  Classes can be generic too. `---@class Box<T>` is found as `Box` by Go to Class and the
  class hierarchy, and `---@type Box<string>` gives `b.value` the type `string`.
  A class whose parent is written with type arguments (`---@class Kid : Base<string>`) now inherits
  the parent's fields, with `T` replaced, where it previously inherited nothing. A generic method
  called with `:` is typed per call like a free function (`b:echo("x")` is a `string`), and a
  function returning `Box<T>` returns a `Box<string>` when called with a string, and type inlay
  hints show it as `Box<string>`, with `string` for its `value`. A `Box<string>` can be assigned
  where a `Box` is expected ([e8fc4248](https://github.com/internetisalie/lunar/commit/e8fc4248), [26c1801c](https://github.com/internetisalie/lunar/commit/26c1801c), [451e72ef](https://github.com/internetisalie/lunar/commit/451e72ef), [3e957ef9](https://github.com/internetisalie/lunar/commit/3e957ef9), [792f2f7c](https://github.com/internetisalie/lunar/commit/792f2f7c), [4ea8a640](https://github.com/internetisalie/lunar/commit/4ea8a640)).
- **A declared parameter is checked by one rule** (MAINT-51). An argument that may be `nil` on some
  paths, or an array or record with `nil` among its element or field types, is no longer reported
  against a parameter declared as a union. A `?` parameter accepts `nil` and its declared type the same
  way for a global function, a class method and an in-file function. A `nil` that is certain is
  reported once, as *nil value is not assignable to* the declared type, whether that type is a union or not ([457212bf](https://github.com/internetisalie/lunar/commit/457212bf)).

- **An unknown type is treated the same in a union and in a demand** (MAINT-52). A table is no longer
  reported for missing a field the class declares as `any`, and an argument to an in-file function's
  `---@param o? unknown` is no longer reported as not assignable to `nil` ([d0668b6f](https://github.com/internetisalie/lunar/commit/d0668b6f)).

- **A member resolves through its receiver's type** (BUG-508, BUG-516). `M.clear()` now goes to the
  `function M.clear` of the table `M` holds, including a required module's, and no longer to every
  file's `function M.clear`, so a library's deprecated member no longer flags a project's own function.
  `io.stdout:close()` and any colon call on a typed field such as `a.b:m()` resolve to the method the
  receiver's type declares. A member of a local initialised from a table constructor matches only
  declarations in the same file; any other member whose receiver has no type resolves by name as before ([5d6f7e67](https://github.com/internetisalie/lunar/commit/5d6f7e67)).

- **A member name is never resolved as a variable** (BUG-490, BUG-512). `m` in `function t:m()` or
  `function t.m()` is no longer counted as a usage of a global function `m`. A member such as
  `config.timeout` no longer binds to a local function `timeout`, or to a global function or a
  required file's top-level name from another file, and a bare `close()` no longer resolves to a
  required module's `M:close`. Find Usages and rename no longer reach these names, and *Unused local
  variable* is reported for a local that only shares a member's name ([dccb8b18](https://github.com/internetisalie/lunar/commit/dccb8b18)).

- **A local read after an assignment in a nested block counts as used** (BUG-24). With `local x`
  followed by `x = 1` and `print(x)` inside a `do` block, *Unused local variable* was reported
  although `x` is read. Lunar now follows the read back through the assignments to the local ([7ec1adb7](https://github.com/internetisalie/lunar/commit/7ec1adb7)).

- **Class declarations ask less of tables** (BUG-555, BUG-556, BUG-557, BUG-558). `---@field u
  string?`, `---@type T?` and `---@param p T?` now admit nil, as `u?` and `p?` do. A keyed field such
  as `---@field [string] number` is not required of a table. A `@class` block above a statement no
  longer annotates a statement with its own `@type`, and the table a `@class` annotates need not
  hold the class's fields. `(A)|B` now keeps `B` ([99899d9c](https://github.com/internetisalie/lunar/commit/99899d9c)).

- **Literal types and the remaining LuaCATS forms are read as types** (BUG-22, BUG-560, BUG-561).
  `"a"|"b"`, `1|2` and `true` now read as string, number and boolean, so `io.open("x", 1)` is
  reported. `(A|B)[]` keeps its array and `fun(...any)` its vararg type. An optional parameter of
  an unknown type accepts any argument rather than only nil. The bundled stubs use these forms, so
  their signatures show `mode?` where they showed `mode` ([6b7dc397](https://github.com/internetisalie/lunar/commit/6b7dc397)).

- **Every LuaCATS tag reads the same type forms** (BUG-559, BUG-562, BUG-563). String and number
  literals, backticked generics and `fun(...)` were each accepted by some of `@param`, `@return`,
  `@field`, `@type` and `@cast` but not others. `---@param k "a"|"b"` silently lost the parameter's
  type, `---@return 1|2` was a parse error, and `---@cast x fun(...)` read as a class named `fun`.
  All of these tags now accept the same forms ([7ae18e34](https://github.com/internetisalie/lunar/commit/7ae18e34)).

- **A function-typed parameter of a global from another file is checked** (BUG-19). With
  `---@param fn fun()` on a global declared in another file or a library, `take(1)` or passing a
  function with required parameters went unreported, though the same mistake was reported in one
  file. Lunar now checks these arguments at each call ([8a10c1e9](https://github.com/internetisalie/lunar/commit/8a10c1e9)).

- **A union with an unresolved member accepts what that member might be** (BUG-16). With
  `---@param opts? Missing.Type | {buffer: boolean}` and no definition of `Missing.Type`, passing
  another table was reported as not assignable, because the unresolved member was dropped from the
  union. Lunar now treats that member as unknown and reports nothing, as it already did for a lone
  unresolved type ([c220541f](https://github.com/internetisalie/lunar/commit/c220541f)).

- **`function` means any function** (BUG-15). A value declared with the bare `function` type was
  treated as a function with no parameters. Passing a function with required parameters to a
  `---@param fn function` was reported as *Too few arguments*, and calling such a value with
  arguments as *Too many arguments*. Lunar now accepts any function there, and accepts any arguments
  when calling one, including after `type(x) == "function"`. The result of such a call is no longer
  treated as `nil`, which also stopped false reports on `coroutine.wrap` iterators. `fun()` still
  means no parameters. Diagnostics, hints and hover show these values as `function` rather than
  `fun()` ([2382558c](https://github.com/internetisalie/lunar/commit/2382558c)).

- **A method call's arguments are checked against the method's `---@param` types** (BUG-566, BUG-11). A
  call such as `c:m(1, "y")` to a class method declared in another file, in a library or inherited
  from a parent class was not reported, though the same mistake in a call to a global function
  was. A call to a method declared in the same file was reported only at the method's
  declaration. Lunar now reports each wrong argument as *… is not assignable to …* on the argument
  itself, for `:` and `.` calls alike. Passing `nil`, or nothing, for an optional parameter is
  still accepted ([0d69c425](https://github.com/internetisalie/lunar/commit/0d69c425)).

- **Passing `self` explicitly to a method lines up its arguments** (BUG-8, BUG-14). A dot call of a
  method declared with `:`, such as `Base.init(self, opts)` or `self.super.add(self, plugin)` in
  lazy.nvim, was reported as *Too many arguments*, and `self` was checked against the method's
  first `---@param`. The reverse was also reported: a `:` call of a function that declares `self`
  as its first parameter was *Too few arguments*. Lunar now counts the receiver on whichever side
  leaves it implicit, so these calls are clean, and the remaining arguments are checked against
  the right parameters. A dot call that leaves the receiver out, such as `c.add("x")`, is now
  reported as *Too few arguments* when the method has a required parameter. A method whose
  parameters are all optional can still be passed where a `function` or `fun()` is expected and
  called with no arguments ([18618d8f](https://github.com/internetisalie/lunar/commit/18618d8f), [d6bee9eb](https://github.com/internetisalie/lunar/commit/d6bee9eb)).

- **A doc comment followed by a blank line no longer documents the next declaration** (BUG-9).
  A `---@class`, `---@type`, `---@param` or other LuaCATS block separated by a blank line from the
  `local` or `function` below it was still attached to it. In lazy.nvim, `---@class ProcessOpts`
  took the members of the module table `local M = {}` that followed it, so passing a plain options
  table was reported as *Missing required field 'running'*. Lunar now matches LuaLS: a blank line
  ends the block, and a detached `---@class` is a class with only its own `@field`s. This also
  affects hover documentation, inlay and parameter hints, and *Generate doc*, which is now offered
  for such a declaration. The first time the updated plugin opens a project it rebuilds the
  project's Lua index ([2bfae0aa](https://github.com/internetisalie/lunar/commit/2bfae0aa)).

- **A string used with method calls is a string** (BUG-553). A value with no known type, such as an
  unannotated parameter or the result of an unresolved call, was treated as a table once it was
  called with `:`, so `x:sub(1, 1)` followed by `"a" .. x` was reported as *Suspicious
  concatenation*. A `..` or arithmetic use now outranks method and field uses when Lunar infers the
  value's type, so the warning no longer fires and the value is shown as `string` (or `number`) ([72cd1a99](https://github.com/internetisalie/lunar/commit/72cd1a99)).

- **Only the module name in a `require` call is a require** (BUG-550). In
  `require("lazy.stats").track("LazyDone")`, the string passed to `track` was also treated as a
  module name: Go to Declaration on `"LazyDone"` opened an unrelated `init.lua`, and the file was
  recorded as requiring `LazyDone` instead of `lazy.stats`, which affected name resolution and
  auto-import. A chain that ends in a field, such as `local t = require("x").f` or
  `print(require("x").f)`, had no navigation on `"x"` at all. Lunar now treats only the
  argument of the call made directly on `require` as a module name. The first time the updated
  plugin opens a project it rebuilds the project's Lua index ([bbbc28c1](https://github.com/internetisalie/lunar/commit/bbbc28c1)).

- **A method's optional parameter is optional** (BUG-554). A call that omitted a parameter
  declared `---@param hl? string` on a class method, such as `self:append("Tasks: ")` against
  `Text:append(str, hl?, opts?)` in lazy.nvim, was reported as *Too few arguments*. Free
  functions already handled this. Lunar now counts only a method's required parameters, whether
  the method is declared in the same file or another one. The first time the updated plugin
  opens a project it rebuilds the project's Lua index.

- **More LuaCATS annotations parse** (BUG-542–549, BUG-502, BUG-514). These forms, common in
  Neovim plugins such as lazy.nvim, no longer report a syntax error or silently fall back to
  documentation text:
  - optional table keys and `fun` parameters (`{file?: string}`, `fun(opts?: table)`);
  - numeric and optional bracket keys (`---@field [1] string`, `---@field [2]? string`, `{[1]: string, [string]: any}`);
  - optional nested types and return lists (`fun(): boolean?`, `fun(): (string?, number?)`);
  - `async fun(...)`;
  - type-only and vararg `fun` parameters (`fun(LazyPlugin)`, `fun(...: any)`, `fun(...)`);
  - string literals in `@field` and `@return` (`"lazy" | "packspec"`);
  - Vim help-tag references (`---@see |luaL_loadfile()|`).

  A `---@param opts? {indent?: number}` now declares `opts` instead of dropping it, so passing
  it is no longer *Too many arguments*. Annotations that now parse are also type-checked, which
  can surface new warnings.

- **An explicit `nil` satisfies an optional parameter** (BUG-552). A call that passed `nil` for a
  parameter declared `---@param mode? string`, such as `loadfile("x.lua", nil, env)` on LuaJIT
  2.1, was reported as *nil value is not assignable to string*. This happened whether the function
  was declared in a bundled stub, another project file or the same file. Lunar now accepts `nil`
  for a `?` parameter, as it already did when the argument was omitted. A wrong non-nil type, and
  `nil` for a required parameter, are still reported.

- **`loadstring` is no longer reported as deprecated on Lua 5.1 and LuaJIT** (BUG-551). Every
  call was flagged *Deprecated API*, although `loadstring` is the current API on those targets;
  Lua deprecated it only in 5.2. Its quick documentation also wrongly said it runs the chunk: it
  compiles the chunk and returns it as a function.

- **Neovim (`vim.*`) definition library** (TARGET-11): enable it under Settings ▸ Languages &
  Frameworks ▸ Lua ▸ Lua Project ▸ Definition Libraries to declare `vim` and its direct members.
  It registers Neovim 0.12.6's own `runtime/lua` API definitions. Members of nested namespaces
  such as `vim.api.` and `vim.fn.` do not complete yet.

- **Deeply nested expressions no longer freeze parsing** (BUG-517). Parse time grew
  exponentially with nesting: `((((((((((a))))))))))` took 11 seconds, a 6 KB LPeg grammar in
  Neovim's runtime took 8, and ten nested `f(function() … end)` callbacks took 2.2. Every edit,
  highlighting pass and index of such a file paid it again. Lunar now parses a chain of calls and
  indexes in one pass, so these files parse in milliseconds. The parse tree is unchanged; on
  broken code, some error messages list fewer expected tokens.

- **LuaJIT targets get the standard library and LuaJIT's own API** (TARGET-12). A project whose
  target was LuaJIT 2.0 or 2.1 had no bundled stubs, so `string.format` resolved to nothing and
  `jit` and `bit` were reported as undeclared. Lunar now ships the Lua 5.1 standard library with
  the 5.2/5.3 extensions LuaJIT enables, the `jit` and `bit` globals, the `ffi` module, and
  `jit.util` (both versions) plus `jit.profile`, `string.buffer`, `table.new` and `table.clear`
  (2.1 only). A bare `require("util")` no longer resolves into the nested `jit/util.lua` stub.

- **Import LuaCov Report refuses files that are not reports** (BUG-540). On GoLand 2026.2 the
  *Import LuaCov Report…* file chooser listed every file, and choosing a `.lua` file or a folder
  loaded it as coverage data. Lunar now refuses anything but a `.out` report file with an error.

- **Verifier-reported API usages** (MAINT-44). Lunar no longer uses the internal, override-only
  and non-extendable platform APIs the plugin verifier reported, except two coverage-engine
  overrides that have no public replacement.

- **No IDE error when adding an environment from the status bar** (BUG-537). Choosing *Add
  environment…* in the Lua Environment widget opened the Provision dialog but also raised an "IDE
  error occurred" balloon. The *Choose Target Project* popup in the Lua toolchain settings did the
  same when several projects were open. Both now open the dialog after the popup has closed.

- **The Lua Environment widget appears as soon as a project has an environment** (BUG-534). A
  project created with *New Project → LuaRocks* and *Provision isolated environment* showed no
  Lua Environment widget in the status bar until it was reopened. The widget now appears when a
  project gains its first environment and goes away when it loses its last one.

- **A provisioned environment no longer asks to be re-registered on every reopen** (BUG-533). The
  LuaRocks New Project wizard and *Recreate Environment* recorded the environment under one id in
  `.idea/lunar.xml` and another in `.lua/.lunar-env.json`, so every reopen offered *Re-register*,
  and clicking it did not help. Provisioning now keeps the registered environment's id, and
  *Re-register* repairs projects created before this fix.

- **Lua files no longer drop out of the stub index** (BUG-531). A `.lua` file that first appeared
  after the IDE had already indexed another language's files, such as one written by the LuaRocks
  New Project wizard, failed to index. The IDE logged errors, and Go to Symbol and other
  stub-based navigation missed the file's declarations. This affected every release on GoLand
  2026.1 and 2026.2. Lunar now registers its stub types when the index starts.

- **The LuaRocks New Project page renders again** (BUG-530). Choosing *LuaRocks* in
  *File → New → Project…* left the previous generator's page on screen and logged an IDE error,
  on GoLand 2026.1 and 2026.2 alike. The page now shows, and its *Library* / *Application*
  project-type choice allows exactly one selection.

- **No IDE error on right-click in the Project view** (BUG-528). Opening a file's context menu in
  the Project view no longer raises an "IDE error occurred" balloon from the *Publish Rock to
  LuaRocks* action. That action, *Run Test Matrix*, *Import LuaCov Report* and the Lua console
  action now update their menu state off the UI thread.

- **GoLand 2026.2 platform** (MAINT-21). Lunar is now built and tested against GoLand 2026.2, and
  still installs on 2026.1, which the plugin verifier checks on every release.

- **busted results now appear in the test tree** (BUG-526). Running busted specs used to leave the
  Run window's test tree empty, with "Test framework quit unexpectedly". Results now show under
  their spec file and `describe` block, with pass, failure and error states, assertion diffs, stack
  traces and durations, and a spec file that fails to load shows as an error. Nested `describe`
  blocks appear as a single suite named by the joined path, because busted's JSON report does not
  record the nesting. Top-level Lunity suites and tests no longer vanish from the tree either.

- **The Lua 5.1 standard library now matches Lua 5.1** (BUG-513). With a Standard Lua 5.1 target,
  `string.match`, `string.gmatch`, `os.clock`, `os.difftime`, `os.setlocale`, `os.tmpname`,
  `math.deg`, `math.rad`, `package.loaders`, `package.preload` and `debug.getupvalue`,
  `setupvalue`, `getmetatable`, `setmetatable`, `getregistry` and `debug` are now declared and
  resolve. The file method `setvbuf` is declared too. `debug.setlocal`, `sethook`, `gethook`,
  `setfenv`, `getfenv` and `traceback` resolve again: a broken parameter name in the bundled `debug`
  definitions hid them. `package.config` is declared, and so are the compatibility functions
  `gcinfo`, `newproxy`, `table.foreach`, `table.foreachi` and `table.getn`, which are marked
  deprecated. `collectgarbage`'s signatures now match Lua 5.1: the option is optional, and
  `"count"` returns a single number. Names that Lua 5.1 does not have are no longer declared for
  it, so they stop resolving: `rawlen`, `dostring`, `os.getwd`, `os.tmpfile`, `io.setvbuf`,
  `debug.getfunc`, `package.searchers`, `package.preloaded` and the file method `iseof`.

- **One deprecated function no longer flags every use of its table** (BUG-504). A
  `---@deprecated function vim.tbl_islist()` in a library made every `vim` in your code a
  *Deprecated API* warning, and also every `function M.log()` or `function Spec:log()` whose name
  matched a table holding a deprecated function. Only a reference to the deprecated member itself —
  `vim.tbl_islist` — is flagged now. In the other direction, calling a deprecated method
  (`---@deprecated function t:m()`, then `t:m()`) now warns at the call site; before, it warned only
  when the table and the method happened to share a name.

- **Indexing a heavily documented library file no longer fails** (BUG-503): a file in which many
  documented declarations share a description word, such as Neovim's `vim/_meta/vimfn.gen.lua`, made
  the description index throw `UTFDataFormatException` and reported an IDE error for that file. The
  index now stores values of any size; it is rebuilt once on upgrade.

- **A name you declare `local` is no longer treated as a global in other files** (BUG-509). A later
  `function` statement on it — `local f` … `function f()`, or `local M = {}` … `function M.x()` /
  `function M.a.b()` — made the name resolve project-wide, so an undeclared `f` or `M` read in
  another file went unreported. This also hid undeclared names behind enabled definition libraries
  such as openresty, luassert and busted, whose own `local` tables leaked as globals. You may see
  new *Undeclared variable* warnings in your code where a name was only ever declared `local`
  elsewhere: those are real, and the fix is to declare or `require` the name. A `function` before
  the `local`, and a table that is genuinely global, still count as declared.

- **A `local` class table is no longer a global in other files** (BUG-510): a `---@class K` or
  `---@alias K` tag on `local K = {}` made the variable `K` resolve in every file of the project and
  its libraries, so a bare `K` elsewhere was never reported undeclared. `K` stays a type name usable
  in any `---@type`/`---@param`; only the variable is file-local now. Expect new, correct
  *Undeclared variable* warnings where code read another file's local without `require`-ing it —
  for example openresty's `cjson` or Neovim's `uv` used as a bare name.

- **Annotated code gets the same type diagnostics in every IDE session** (BUG-501): a `---@class`
  on `local M = {}` could lose a method when another module also named its table `M` and declared a
  function or field of the same name, depending on an index order that changed with every IDE
  start, so diagnostics on calls to that method came and went between sessions. The class now takes
  its methods from its own file only, and keeps them every time.

- **The debug listener binds loopback only** (BUG-456): the port a debug session waits on is now
  bound to `127.0.0.1` instead of every network interface, so another machine can no longer connect
  to it and run Lua through the debugger's `EXEC` command.

- **Many method calls on one annotated receiver no longer make analysis quadratic** (TYPE-12).
  Every `obj:method()` call on a `---@class` receiver used to add its own copy of the same member
  demand, and the type checker compared every copy with every other. Measured on a file with 160 such
  calls, its type analysis took about 3.8 s and now takes about 50 ms, and the work grows linearly
  with the number of calls instead of with its square. The diagnostics, types and quick fixes the
  engine reports are unchanged: they were recorded as golden files before the change and are
  checked against it.

- **A colon method (`function Obj:method()`) can now be renamed — and when the rename cannot be
  proved complete, every occurrence it would leave behind is listed for you to approve before
  anything is written** (REFACT-09). Invoking Rename on a colon method previously refused outright
  with *cannot be renamed*, because the receiver's type could not be resolved for an un-annotated
  table and a best-effort rename would have silently half-applied — moving the declaration and its
  resolvable calls while leaving the rest spelling the old name. The refusal is gone. The rename now
  scans every place the method's name appears in a member position across the project — colon calls,
  `t.m` and `t["m"]` reads, `function t.m()` declarations, and `{ m = ... }` / `{ ["m"] = ... }`
  table-constructor keys — and reports each one it cannot account for as a conflict naming the file
  and the spelling, so a partial rename is a decision you make rather than something you discover
  later. Renaming onto a name the receiver already has a member for is reported the same way.
  Measured over four pinned real-world projects (941 colon-method declarations) and one heavily
  annotated one (268), the rename applies with nothing left behind for 140 of 941 and 94 of 268; the
  rest report what blocks them, and the dominant blocker is a same-named colon call on a receiver
  whose type the engine still cannot infer. This closes the colon-method gap the type-name rename
  (REFACT-08) and the member-resolution work (TYPE-13) each recorded as out of their scope.

- **A colon call now goes to the method it calls, and Find Usages on that method finds it**
  (NAV-13). `obj:method()` previously resolved to nothing, so <kbd>Ctrl+B</kbd> on the method name
  did not move and Find Usages on `function Obj:method()` returned no results at all — across every
  receiver shape, the annotated one included. `obj:m()` is sugar for `obj.m(obj)`, which makes `m` a
  table key rather than a variable, so resolution now goes through the *receiver's inferred type*: a
  plain local table, an in-file global, a `setmetatable` chain through its supertypes, and a
  `---@class`/`---@type` receiver including its aliased form `local b = Builder`, which resolves
  across files. Quick Documentation, parameter hints and the deprecation inspection all follow the
  same binding.

  **It also withdraws bindings that were wrong.** Because the member name is a table key, the
  previous lexical answer for it was unsound by the language definition — measured across four
  pinned real-world projects, 441 colon call sites resolved to a *local variable, a local function
  or an unrelated global* that the call does not invoke, one of them to the stdlib `next`. Those now
  resolve to the method or to nothing. Two consequences are deliberate and visible: <kbd>Shift+F6</kbd>
  at a colon call site no longer starts an inline rename on a same-named local, and a declaration
  kept alive only by such a call is now correctly reported unused.

  Un-annotated receivers do not
  resolve across files, and a chained call, a factory-returned table, a `self` receiver, a
  `require`d module and an aliased local remain out of scope — each resolves to nothing rather than
  to a plausible-but-wrong target.

- **Renaming a table now renames the `t` in its `function t:m()` and `function t.m()` declarations,
  and Find Usages on the table lists them** (BUG-476). The receiver of a function name reads the
  table's binding, but resolution treated it as the function naming itself, so a rename rewrote
  `local t` and every call and left `function t:m()` behind — where it silently declared the method
  on a fresh global `t`. The same mistake had two quieter forms, fixed with it: a function's own
  parameter could capture its receiver (`function t:m(t)`), and the last segment of a function name
  could bind to a same-named local, so renaming `local run` rewrote `function M.run()`. A bare
  `function f()` still names itself, so recursion resolves as before, and a receiver bound to nothing
  is still refused at its own caret.

- **Find Usages now works from a method or dotted declaration's own name** (BUG-478). Invoking it on
  `function Obj:method()` or `function M.run()` declined with *cannot search for usages from this
  location*, even though the usages existed and Find Usages from a call site listed them. The caret
  is now resolved to the declaration's own identifier, so the search starts where you asked it to.

- **Renaming a `---@class`/`---@alias` type name now works, and moves every use of it — or refuses
  and says why** (REFACT-08). A LuaCATS type name previously had no renameable symbol at all:
  invoking Rename on `---@class Widget` renamed nothing, and rewriting through the type index (the
  obvious workaround) moved the declaration while leaving every `---@type`, `---@param`,
  `---@return`, `---@field`, `---@cast`, union member, array element, `fun(...)` argument/return and
  generic type argument spelling the old name behind — a type that silently stopped resolving.
  Renaming now works from either the declaration caret or a use caret, rewrites every one of those
  spellings across every file in one undo step, and validates the new name against LuaCATS' own
  dotted/starred name grammar rather than Lua's — `parser.node` and `ffi.cdata*` are accepted.
  Renaming onto a name another declaration already uses now opens a Conflicts warning instead of
  silently merging the two types. Three shapes are refused rather than half-applied, each with its
  own message: a builtin type name (`table`, `string`, …), a parameterized declaration head
  (`---@class Box<T>`), and a name any attached library also declares — measured against the
  plugin's own bundled runtime stubs, that last refusal currently costs exactly one name, `_G`, and
  nothing else. Go to Declaration and Find Usages on a type name come from the same reference. This
  renames type *names* only: a colon method (`obj:method()`) is not renamed by this — that is
  tracked separately and is currently blocked on receiver-type inference for an un-annotated
  receiver — and neither is a table field (`t.field`).

- **A member resolved on a plain table, a global table, or a `setmetatable`-based class now carries
  its declaration — not only when the receiver has an `---@class` tag** (TYPE-13). The engine could
  previously trace a colon call like `obj:method()` back to the `function Obj:method()` that
  declares it only when `obj`'s type carried a LuaCATS annotation. The engine now
  recovers the same declaration from the code's structure instead of from a tag — for plain and
  global tables directly, and for `setmetatable`-based OO through its supertype chain, without
  changing what any inspection or diagnostic reports. This is groundwork, not a new command: it
  does not rename a colon method itself, and a `require`d module's declaration, or the second call
  in a chain like `obj:m1():m2()`, still report no declaration.

- **Renaming a `::label::` now warns you before it changes what your program does, or refuses to
  produce a file that won't compile** (REFACT-04). Lua allows the same label name to be reused in a
  nested block — and, on Lua 5.4 and later, a *rename* is the one thing that can turn that into a
  compile error (`label 'x' already defined`), or on 5.2/5.3 silently rebind a `goto` to the wrong
  target with no error at all. Renaming a label to a name already in scope now opens a Conflicts
  dialog naming exactly what would happen for your project's configured Lua version, instead of
  applying the rename and leaving you to find out from the interpreter. The search a label rename
  runs is also narrower now — it never looked outside the label's own function (Lua doesn't allow
  it to), it just used to search the whole project anyway. And the label shown in the Structure View
  can now be renamed directly from there (<kbd>Shift+F6</kbd> or *Refactor ▸ Rename…*) — it used to
  report *cannot be renamed* there even though renaming the same label from the editor always worked.

- **Renaming a Lua file no longer corrupts a `require` whose module name starts or ends with a
  quote or bracket character** (BUG-467). The plugin measured a string literal's delimiters as a run
  of characters drawn from `"'[=` — it has to include `=`, because a long bracket is `[==[` — so a
  module name whose own body began with one of those had it eaten as delimiter. `require("=m6")`
  read as module `m`, and renaming the file produced `require("=helpers66")`, a broken reference.
  Delimiters are now parsed as the grammar they are. The failure was always visible rather than
  silent — an unresolved require, not one quietly repointed at a different module — and no package
  manager produces such a name, which is why this ranked low.

- **The undo entry after an in-place rename now names the symbol** (BUG-475). Renaming a local with
  <kbd>Shift+F6</kbd> and opening *Edit* showed **"Undo Renaming Lua Name Ref Impl con…"** — the
  plugin's own PSI implementation class, de-camel-cased by the platform, in user-visible text. It now
  reads *"Undo Renaming local variable config…"*, matching the rename dialog's wording, which was
  already correct. The undo itself always worked; only its label was wrong.

- **Editing a `---@class`-annotated module no longer freezes the IDE for minutes** (BUG-473).
  A single `---@class` tag made type inference superlinear in the number of colon calls
  against that class: a file with 80 call sites took 12.8 seconds to analyse, one with 160 took
  over two minutes, and the same file with the tag removed took a fifth of a second. The failure
  got worse the more a module followed the annotation conventions the plugin exists to reward. The
  type engine re-derived each variable's resolved type from scratch on every access — 14 336 full
  graph walks for 80 call sites, half of them re-deriving an answer that had not changed — and now
  reuses a result until the graph it was computed from actually changes. Measured on the same file
  and machine, an annotated file went from 679× the cost of its unannotated control to 87×, and
  145 seconds to 21 at 160 call sites.

- **The same annotated modules are now several times faster again** (BUG-473). 160 colon
  calls against an annotated class took 27 seconds to analyse. The checker was resolving the same
  variable's type from scratch once for *every pair* of values and uses it compared — 27 372 full
  graph walks where 1 132 were needed — because it adds edges to the graph as it runs and so kept
  invalidating its own type cache. It now resolves each value once per variable
  it visits. That file takes 3.6 seconds, an 80-call one takes 0.6 (was 2.4), and the number of
  graph walks grows with the file rather than with its square. Every diagnostic the engine reported
  before, it still reports. Large
  annotated files are still slower than unannotated ones; what remains is a limitation in how method
  calls are modelled, not a defect.

- **Shift+F6 on an `M.run()` call now renames the dotted function it calls** (BUG-465). Renaming
  from a *use* rather than from the declaration is how rename works for locals, parameters, `for`
  variables, local functions and plain globals; a dotted function such as `function M.run()` was
  the one exception, and putting the caret on the `run` of `M.run()` was refused outright with
  *"Caret should be positioned at symbol to be renamed"*. It now renames the declaration and every
  call site together, exactly as the declaration caret already did. The caret on the receiver `M`
  is unaffected and still renames `M`, not `run`.

- **Alt+F7 on the `m` of `function t:m()` now finds its call sites** (BUG-478). Find Usages at a
  colon-method declaration — and at a dotted one, `function M.run()` — was refused outright with
  *"Cannot search for usages from this location."*, even though the same search from the **call
  site** returned the declaration's usages and a plain `function gfun()` declaration searched fine
  in the same file. The usage set was never the problem: a colon or dotted declaration's own name
  resolves to nothing, so the IDE ended up asking about the wrapper node around the name rather than
  the name itself, and that wrapper is not something the plugin recognises as a declaration. Both
  declaration carets now search from the same element their call sites already do. Rename, Go to
  Declaration and Quick Documentation at those carets are unchanged.

- **Shift+F6 on the `i` in `for i = 1, 10 do` now renames it** (BUG-469). With the caret on a
  numeric-`for` loop's control variable the key did nothing at all — no dialog, no error, no
  balloon, and the Rename menu item greyed out — because that variable is the one Lua declaration
  the IDE could not resolve a rename target from. Renaming it from a *use* inside the loop body
  always worked and still does; now both carets do the same thing. An in-place editing box is still
  not offered there, as noted below — Shift+F6 opens the rename dialog.

- **Renaming a `local` that shadows an earlier one of the same name now renames the one you put the
  caret on** (BUG-472, BUG-470). Given `local config = 1` followed by `local config = 2` and a
  `print(config)` that reads the second, renaming the second declaration used to rewrite the
  **first** one instead and drag `print(config)` along with it. The file stayed valid Lua and the
  refactoring reported success, so nothing announced that the program had printed `2` before and
  printed `1` after. Two things were wrong: a declaration's own name resolved outward to the
  declaration it shadows, and within a block the *earliest* declaration of a name won over the
  nearest preceding one. Both are fixed, so a usage now binds where Lua binds it. The same defect
  made renaming a `local` that shadows a **global** of the same name refuse outright with *"Cannot
  perform refactoring"*; that now renames the `local` and leaves the global alone. Go to
  Declaration and Find Usages from such a caret were equally misdirected and are corrected with it.
  `local x = x` still reads the outer `x` on the right-hand side, as Lua requires.

- **Rename a Lua local by typing in the editor — Shift+F6 no longer sends you to a dialog**
  (REFACT-07). Put the caret on a `local`, a function parameter, a generic-`for` variable or a
  `local function` name and press Shift+F6: an editing box opens around the name itself and every
  use of it in the file becomes a linked segment, so the declaration and all its usages change
  together as you type. Enter commits; Esc puts the file back exactly as it was, down to the byte.
  It works from a usage too — Shift+F6 on a read of `counter` renames the declaration and every
  other occurrence, not just the one under the caret. Renaming a parameter still moves its
  `---@param` tag; an invalid name is refused with *"Inserted identifier is not valid"* rather than
  half-applied; and a name that would capture an existing binding still raises the conflicts
  dialog, with the same rules the dialog path uses. A numeric-`for` variable such as the `i` in
  `for i = 1, 10` is not offered the template, because there is nothing in the syntax tree to
  anchor one to. Globals deliberately keep the dialog — their usages span files, and only a preview
  pane can show you that — and `::labels::` are unchanged.

- **"Search in comments and strings" in the rename dialog now works, and remembers your answer**
  (REFACT-01). Ticking either non-code-search checkbox previously searched for an internal
  debug string rather than the identifier, so it reliably found nothing — a box that appeared to work
  and did nothing. Renaming `counter` to `total` with the box ticked now rewrites
  `-- counter tracks the total` along with the code. Both checkboxes are **off by default**, because
  Lua's `_G["name"]` and module-table idioms make a string match likelier to be coincidental than in
  a statically typed language, and both choices now persist between renames — the IDE's own settings
  only ever remembered them for *file* renames. The preview pane remains the place to check a
  best-effort match before applying it.

- **Cancelling a rename no longer leaves the file half-renamed** (REFACT-01, BUG-468).
  Pressing **Stop** partway through a rename used to abandon it mid-write: some usages carried the
  new name, the declaration carried the old one, and the refactoring reported success — a broken
  file, silently, in the one situation where you had explicitly asked it to stop. Rename now resolves
  every rewrite before it writes anything and then applies them as one uninterruptible step, so Stop
  either leaves the file exactly as it was or the rename completes. The trade is deliberate and
  visible: a Stop that arrives after the last rewrite has been worked out is ignored rather than
  honoured, because an ignored Stop with a correct file beats an honoured one with a broken file, and
  either way Ctrl+Z undoes the whole rename as a single command.

- **Renaming a Lua file now rewrites its `require(...)` callers, and renaming a parameter moves its
  `---@param` tag** (REFACT-01). Quote style and long-bracket delimiters are preserved,
  and a new name that cannot form a valid string literal is refused rather than silently truncated.
  Previously, renaming a file a `require` named threw and abandoned the refactoring outright.

- **`function M.run()` renames with its call sites; `function Obj:m()` still declines, by name**
  (REFACT-01). Renaming the `run` of a dotted member function now rewrites every `M.run()`
  call site along with the declaration, leaving the receiver `M` alone. The colon form is unchanged
  and still refused: `obj:m()` calls are not resolved to `function Obj:m()`, so renaming it would
  rewrite the declaration and leave every call behind.

- **A `function M.run()` beside an `M.run = function() end` no longer loses its call sites in
  silence** (REFACT-01, BUG-466). Lua lets the same qualified name be bound as a function
  declaration in one file and as a field assignment in another; when both exist, `M.run` resolves to
  neither, so `M.run()` stops being a findable reference and a rename rewrote the two declarations
  and left every call behind — reporting success. The conflicts dialog now says `'M.run' is declared
  in 2 places` before anything is written. It reports the ambiguity rather than repairing it: the
  call sites are still not rewritten, but you see it coming and can cancel.

- **Rename warns before it changes meaning.** Renaming `x` to `y` in Lua does not *collide* the way
  it would in Java — it silently **rebinds**: the file still parses, still runs, and reads a
  different value. Lunar now reports four of those cases in the conflicts dialog before anything is
  written (REFACT-01). A usage that would be captured by a `y` already visible where it
  sits; an existing reference to `y` that the renamed declaration would shadow; a global whose new
  name another file already declares, which would merge the two into one `_ENV` entry; and a global
  declared in more than one place, where — because such a name resolves to nothing — the rename
  would rewrite the declaration you picked and leave every reader of it behind. You can still
  press Continue; the preview pane shows exactly what will change. A `do local y = 3 end` further
  down the file is *not* reported, because a new declaration shadowing the renamed one changes
  nothing that was already there.

- **Rename works.** Shift+F6 on a local, a parameter, a `for` variable, a `local function` or a
  global now rewrites the declaration **and every usage Lua's scoping rules bind to it** — in the
  file, and across the whole project for a global (all four forms: `function greet()`, `config = {}`,
  and Lua 5.5's `global x` / `global function f`). It works from a usage as well as from the
  declaration, and an inner `local x` that shadows an outer one is left alone, as are `goto` labels,
  which keep the rename they already had (REFACT-01).

  Previously, rename refused everything but a `goto` label. Where a correct rewrite still does not exist, Lunar now **declines with a
  reason** instead of half-applying — a `function Obj:method()` declaration, the receiver part of a
  `function M.run()` name, and a name whose declaration cannot be determined each explain why. One
  limit worth knowing: renaming from the caret on a numeric `for`'s own variable (`for i = 1, 3`) is
  not offered — rename from a use of `i` instead.

- **A declaration is a declaration everywhere now — `function M.run()` is findable, Lua 5.5
  `global`s resolve across files, and Safe Delete stops leaving `global  = 1` behind** (REFACT-01). Lunar models no declaration PSI — apart from `::labels::`, every declared name is just a
  name reference in a particular parent — so "is this a declaration?" was a question four subsystems
  each answered with their own copy of the rule, and two of them already disagreed. Find Usages,
  Safe Delete, reference search and the refactoring-availability check now share one classifier.
  Three user-visible consequences: **Find Usages and Safe Delete work on a dotted function name**
  (`function M.run() end`), which no copy of the old rule accepted; **a Lua 5.5 `global x = 1` or
  `global function f() end` resolves from every other file in the project**, where before it was
  invisible outside its own file and reported *Undeclared variable* at each use; and **Safe Delete
  removes the whole declaration** for those forms instead of the bare name, which used to leave the
  syntactically broken `global  = 1`. Typing an incomplete declaration — `function` or
  `local function` with the name not yet written — no longer raises an internal-error notification
  when the IDE asks whether it can be safely deleted.

- **Lua settings pages, provisioning dialogs and the test-matrix window now line up with the rest
  of the IDE** (BUG-448): columns in the Definition Libraries list and the provisioning
  dialogs stopped drifting apart (85px and 90px of stagger — a label-less Kotlin UI DSL row sizes
  itself alone unless told to share the page grid); the Redis Connections page fills its width
  instead of a third of it; the toolchain inventory and matrix results tables size their columns to
  what those columns hold, so a path is no longer elided to `/usr/loca…` while a one-character exit
  code keeps 230px; both provisioning dialogs are wide enough to show a real path, and the version
  matrix dialog is wide enough for its own title; and the matrix tool window is called *Lua Test
  Matrix* rather than `Lunar.LuaMatrix`, with run status shown as `Passed`/`Failed` plus an icon
  instead of the bare enum constant `FAIL`.
- **The four Lua run-configuration editors read like the platform's own** (BUG-448): all 27 labelled rows across the Lua, Lua Tests, LuaRocks and Redis Script editors
  now end in a colon and carry a mnemonic, matching the `Name:` row the platform draws directly
  above them in the same dialog. The Lua Tests editor no longer shows the raw stored values
  `BUSTED` and `FILE` — it renders *Busted* and *File*, while continuing to persist exactly what it
  always did. The Redis Script editor's checkboxes lost their parenthetical implementation detail
  and the bare `REPLACE` protocol keyword used as a label, which move to explanatory comments;
  `KEYS`/`ARGV` say *Space-separated* as placeholder text rather than in the label; and its
  `Connection` combo — the only control there that has to show an arbitrary name, previously 72px
  beside 360px siblings — is now as wide as the rest of the column. The environment-variables row is
  finally called the same thing in every editor.
- **Lua settings-panel labels are sentence case, and the LuaCheck arguments row has its colon
  back** (BUG-448): two checkboxes (`Enable Type Inference`,
  `Add Additional Completions`) were the only Title-Case controls on a page where every native
  comparator was sentence case; the LuaCheck arguments label was the only one on its page missing a
  colon beside `Lua:`/`StyLua:`/`Busted:`; and seven settings-panel group titles across the Project,
  Application and Toolchain pages (`Toolchain Bindings`, `Resolved Runtime`, `Platform Target`,
  `Source & Completion`, `Editor Features`, `Global Default Bindings`, and `Luacheck` itself spelled
  two different ways across two pages) now match the sentence-case form `Advanced tools` already
  used correctly on the same pages.
- **The Redis Functions and LuaRocks Dependencies tool windows use platform chrome** (BUG-448): both drove their actions from bordered Swing push-buttons —
  Refresh/Deploy/Delete on one, Refresh/Expand/Collapse on the other — which read as a foreign
  application beside the flat action gutter of the native Problems window docked next to them. Both
  now use a flat `ActionToolbar`. The dependency filter was a bare text box with no placeholder and
  no search icon, indistinguishable from a fourth, empty button; it is now a search field that says
  it filters dependencies. And the dependency inspector's empty state — previously the italic HTML
  string *"Select a dependency."*, left-aligned at the top — is now the centred, dimmed platform
  empty text, without the trailing period the platform never uses.
- **The LuaRocks Packages browser shows package details again** (BUG-449): the Marketplace tab's
  detail half had been blank since the two-tab browser shipped — both tabs were handed the same
  detail pane, and a Swing component has one parent, so the second tab silently took it. Each
  tab now has its own pane, which also makes the "No package selected" empty state visible for
  the first time.
- **Add to Watches works on debugger variables** (BUG-447): the action was offered on every
  variable and silently did nothing, because Lunar never supplied the expression the platform
  needs; watches now resolve nested members too, as `cfg["name"]` and `items[1]`
  ([af4e1bf9](https://github.com/internetisalie/lunar/commit/af4e1bf9)).
- **Jump to Source on a debugger variable no longer risks an exception or a stale result**
  (BUG-414): the lookup walked the PSI tree from a background thread without taking a read lock,
  so a concurrent edit could make it fail
  ([45fd5693](https://github.com/internetisalie/lunar/commit/45fd5693)).
- **Redis connections can be given an ephemeral server, and the settings page stops erasing one**
  (BUG-381): a Server choice offers a Docker image or a local `redis-server`/`valkey-server` binary,
  and editing any connection no longer silently rewrites every connection back to remote
  ([f0a9b6a7](https://github.com/internetisalie/lunar/commit/f0a9b6a7)).
- **Docker-provisioned Redis servers now work at all, and stop leaking containers** (BUG-446): the
  launcher read the container id from a stream the platform was already draining, and neither
  provisioning kind waited for the server to accept commands
  ([8e7c6e28](https://github.com/internetisalie/lunar/commit/8e7c6e28)).
- **Completing a `---@class`'s members no longer parses the file that declares it** (BUG-438):
  answered from the index instead, taking a 3 600-member class from 323 ms to inside the 100 ms
  budget; 73 of 75 shipped library files are no longer parsed at all
  ([dbd94bb4](https://github.com/internetisalie/lunar/commit/dbd94bb4)).
- **A reloaded toolchain no longer leaves Lua runs with a stale `PATH`** (BUG-444): opening a project,
  switching a branch or importing settings replaces the toolchain without announcing it, and the
  cached PATH prepends are now retired with it
  ([f2f4f965](https://github.com/internetisalie/lunar/commit/f2f4f965)).
- **Calling a function with fewer arguments than it names is no longer an error** (BUG-419): Lua fills
  the rest with `nil`, so arity is checked only against a signature somebody wrote — removing 629 of
  the 714 remaining type-inspection warnings across four real projects
  ([c4c958ce](https://github.com/internetisalie/lunar/commit/c4c958ce)).
- **`x and f()` / `x or default` no longer report their unused branch as a type error** (BUG-428,
  fixed by BUG-441): 89 of 100 remaining assignability and return-type warnings across four projects
  were this ([d6ce62e0](https://github.com/internetisalie/lunar/commit/d6ce62e0)).
- **A value the engine cannot fully account for is no longer reported as an error** (BUG-441): an
  unknown such as `local d = wx.thing` now widens what `d` may hold, and a later conflict reads as a
  hypothesis rather than a mistake in your code
  ([d6ce62e0](https://github.com/internetisalie/lunar/commit/d6ce62e0)).
- **Declarations in `.rockspec`, `.luacheckrc` and `.busted` files are indexed** (BUG-436): five
  indexes matched `.lua` rather than the registered file types, so anything declared in the other
  three was absent rather than stale
  ([48eabe7d](https://github.com/internetisalie/lunar/commit/48eabe7d)).
- **Quick Documentation works for a `---@field` member** (BUG-440): Ctrl+Q on a field — how most
  definition libraries declare their constants — returned "No documentation found"; it now shows the
  declared type and description ([e9f48be0](https://github.com/internetisalie/lunar/commit/e9f48be0)).
- **Indexing a large Lua file does less work** (BUG-437): the receiver-member index read each file
  seven times to collect five kinds of declaration and now reads it once, saving ~40 ms of a 67 ms
  per-file cost with a byte-identical index
  ([bdec6130](https://github.com/internetisalie/lunar/commit/bdec6130)).
- **A `type(x) == "table"` guard no longer hides the value's members** (BUG-435): narrowing a value to
  `table` removed every member it had, making completion worse inside the guard than outside it
  ([a715abf1](https://github.com/internetisalie/lunar/commit/a715abf1)).
- **A nested table's members complete** (BUG-430): `Config.db.` offered nothing at all, because
  members written through a two-segment receiver were recorded under no receiver
  ([7f3533ef](https://github.com/internetisalie/lunar/commit/7f3533ef)).
- **A global's members declared in a sibling file are offered** (BUG-439): `love.` offered its 40
  direct members and none of its 19 submodules, each assigned in a file of its own; every declaring
  file is now read ([dc712238](https://github.com/internetisalie/lunar/commit/dc712238)).
- **Member completion answered from an index** (COMP-09): a global's members are offered without
  building the declaring file's type graph first, taking the first completion against a large
  definition library from ~491 ms to ~15 ms ([d4179561](https://github.com/internetisalie/lunar/commit/d4179561)).
- **`---@field` members are offered** (COMP-09): a field declared on a `---@class` but never assigned
  now completes — including the ten Redis and Valkey script constants such as `redis.LOG_WARNING` and
  `redis.REPL_ALL` ([d4179561](https://github.com/internetisalie/lunar/commit/d4179561)).
- **A grandchild is no longer offered as a member** (BUG-430): `Shapes.nested.deep = 1` stops
  offering `deep` on `Shapes.`, where it does not exist ([d4179561](https://github.com/internetisalie/lunar/commit/d4179561)).
- **A `---@class` can declare an operator metamethod** (COMP-09, BUG-426):
  a `---@field __add fun(a: Vec, b: Vec): Vec` makes `a + b` legal on its instances as `setmetatable`
  already did, inherited metamethods included
  ([4a614d25](https://github.com/internetisalie/lunar/commit/4a614d25)).
- **`---@class` members no longer cost a project-wide scan** (COMP-09): materializing a class read
  every global-declaration key to find one receiver's methods — 4 145 keys for 50 members on the
  measured fixture. It is now a receiver-keyed lookup whose work does not grow when unrelated code is
  indexed, with the offered members unchanged ([b346f6c1](https://github.com/internetisalie/lunar/commit/b346f6c1)).
- **Dot/colon member-name collisions resolve to the first declaration** (COMP-09): where a receiver
  declares the same member name both as `function R.m` and as `function R:m`, the type shown for that
  member — and with it quick documentation, signature help and parameter info — is now always the
  declaration that comes first in file order. It previously varied: the winner was decided by index
  traversal state rather than by the source, so two receivers written identically could be answered
  differently ([b346f6c1](https://github.com/internetisalie/lunar/commit/b346f6c1)).
- **Library snapshot invalidation** (TYPE-11): library types depend on the dependency generation —
  library roots and language target — instead of every keystroke; 334 ms → ~11 ms per keystroke with
  a 123 KiB definition library ([8d536e87](https://github.com/internetisalie/lunar/commit/8d536e87)).
- **Lazy type reference escapes the recording frame** (BUG-434): a type name read before the library's
  graph was built hid the file it resolved into, leaving stale types ([e7f0ba4d](https://github.com/internetisalie/lunar/commit/e7f0ba4d)).
- **`resolveType` logs an IDE error during indexing** (BUG-432): type resolution degrades quietly
  while the indexes build ([b6cc37d3](https://github.com/internetisalie/lunar/commit/b6cc37d3)).
- **Global functions declared in another file** (BUG-427): `function count(n) end` at file scope now
  resolves across files with its annotations, and a project's own global wins over a bundled stub
  ([a40a3e19](https://github.com/internetisalie/lunar/commit/a40a3e19)).
- **Cross-file `---@param` checking** (BUG-425): a parameter type declared in one file now constrains
  calls in every other ([426ac162](https://github.com/internetisalie/lunar/commit/426ac162)).
- **`setmetatable` and operator metamethods** (BUG-426, BUG-424): a named metatable no longer infers
  `Undefined`, and `__add`/`__mul`/`__pow`/`__concat`/`__len` are modelled ([ef48c172](https://github.com/internetisalie/lunar/commit/ef48c172)).
- **String↔number coercion in operators** (BUG-423): `"10" + 5` is no longer a type error ([aa51396d](https://github.com/internetisalie/lunar/commit/aa51396d)).
- **LuaCATS extraction unification** (MAINT-34, BUG-402): annotations are read once through one
  extractor instead of three, and a keyed `---@field` renders its key rather than "Unknown"
  ([149a5144](https://github.com/internetisalie/lunar/commit/149a5144)).
- **Free globals typed for the whole engine** (BUG-397, BUG-359): free-global typing reaches
  inference, not just completion ([f08d7ca3](https://github.com/internetisalie/lunar/commit/f08d7ca3)).
- **Un-pinning a platform target** (BUG-404): returning a pinned target to Auto reflows to the runtime
  ([8f8fd0e5](https://github.com/internetisalie/lunar/commit/8f8fd0e5)).
- **LDoc `@param` descriptions** (BUG-406): an untyped LDoc `@param` is no longer read as a LuaCATS
  type ([7b3585c8](https://github.com/internetisalie/lunar/commit/7b3585c8)).
- **Documented declarations in Search Everywhere** (BUG-408): a path separator in the description
  record no longer drops the declaration from the index ([b3c9b99a](https://github.com/internetisalie/lunar/commit/b3c9b99a)).
- **LDoc prose in doc comments** (BUG-393): valid LDoc annotations no longer report syntax errors
  ([d23e0743](https://github.com/internetisalie/lunar/commit/d23e0743)).
- **On-demand LuaLS / LuaCATS definition libraries** (TARGET-08): a catalog, per-project enable list,
  fetch-on-demand and a settings page ([48aa0aaf](https://github.com/internetisalie/lunar/commit/48aa0aaf)).
- **Standard-library completion** (BUG-394): library globals are offered at a bare-identifier caret
  ([711672db](https://github.com/internetisalie/lunar/commit/711672db)).
- **Members of globals from other files** (BUG-395, BUG-398, BUG-399): members complete for globals,
  `@class` names declared apart from their local, and `@class` declarations in library files
  ([307d6e54](https://github.com/internetisalie/lunar/commit/307d6e54)).
- **Definition-libraries settings page off the EDT** (BUG-396): cache-state reads no longer stall the
  UI thread ([bd60e129](https://github.com/internetisalie/lunar/commit/bd60e129)).

## [0.20] — Terminology & settings-label polish

- **Corpus sweep regression ratchet** (MAINT-33): an opt-in `-PwithCorpus` sweep over pinned
  checkouts of luacheck, luarocks and ZeroBrane Studio — 363 files — gating parse errors, `require`
  resolution and inspection counts against committed baselines ([1bb8177c](https://github.com/internetisalie/lunar/commit/1bb8177c)).
- **Long strings opening on a blank line** (BUG-392): `[[` followed by two or more newlines lexed as
  three tokens instead of one, breaking parsing for any file containing one ([34d553b0](https://github.com/internetisalie/lunar/commit/34d553b0)).
- **Terminology unification** (BUG-378): interpreter → runtime across the UI ([7673fe25](https://github.com/internetisalie/lunar/commit/7673fe25)).
- **Clearer toolchain binding labels** (BUG-387): "No default" / "nothing bound" replace ambiguous
  empty states ([b36bbc3c](https://github.com/internetisalie/lunar/commit/b36bbc3c)).

## [0.19] — LuaRocks browser, settings restructure, bug sweep & MVP-quality wave

- **Debugger & test runner** (MAINT-24): byte-accurate DBGp framing, crash-proof payload parsing, a
  thread-safe breakpoint model, 1-based line display, a busted rerun filter and Run to Cursor ([5820e870](https://github.com/internetisalie/lunar/commit/5820e870)).
- **Type engine** (MAINT-25): removes a cross-file type leak and speeds up LuaCATS comment scanning ([e08b662e](https://github.com/internetisalie/lunar/commit/e08b662e)).
- **Luacheck** (MAINT-26): diagnostics index the live editor buffer via stdin, so ranges stay correct
  while typing ([b8beef8a](https://github.com/internetisalie/lunar/commit/b8beef8a)).
- **LuaCATS docs & lexer** (MAINT-27): lexer containment fixes for `\r\n` and Unicode identifiers, plus
  annotator dead-branch cleanup ([7fdef286](https://github.com/internetisalie/lunar/commit/7fdef286)).
- **Completion** (MAINT-28): restores silently-disabled cross-file completion and guards the
  enter-between-blocks case ([7cd472be](https://github.com/internetisalie/lunar/commit/7cd472be)).
- **Control-flow & inspections** (MAINT-29): safe integer-division and make-local quick fixes, and
  `__concat` is respected ([f532493a](https://github.com/internetisalie/lunar/commit/f532493a)).
- **Indexing & resolution** (MAINT-30): faster reference resolution and type snapshots ([0519630b](https://github.com/internetisalie/lunar/commit/0519630b)).
- **Process execution** (MAINT-32): fixes an IDE freeze caused by launching a subprocess under a lock ([8279d23d](https://github.com/internetisalie/lunar/commit/8279d23d)).
- **Dead-code sweep** (MAINT-31): ~940 lines of dead declarations removed ([f16a9c01](https://github.com/internetisalie/lunar/commit/f16a9c01)).
- **LuaRocks package browser redesign** (ROCKS-16): a Plugins-style two-tab browser, a canonical
  `--tree <project rock tree>` install target, and honest error and empty states ([5cc0c365](https://github.com/internetisalie/lunar/commit/5cc0c365)).
- **Lua settings restructure** (TOOLING-08, BUG-362, BUG-369): a discoverable platform-target control,
  a Common/Advanced bindings split with server-kind eviction, global default bindings, DSL-standardized
  panels and honest Cancel/Reset ([31d7037d](https://github.com/internetisalie/lunar/commit/31d7037d)).
- **Long-bracket annotator crash mid-typing** (BUG-386, BUG-382, BUG-383, BUG-384, BUG-385): bounds
  checks on truncated delimiters, reformat no longer forces `t[ 1 ]`, equal-version exclusive bounds
  are honoured, `LUA_CPATH` stops hardcoding `?.so` on Windows, and the scaffolder reuses the
  registered run-configuration type ([113b9ef4](https://github.com/internetisalie/lunar/commit/113b9ef4)).
- **Orphaned Lua Workspace file type** (BUG-374): dead `LuaWorkFileType` and its registration removed ([716ec91d](https://github.com/internetisalie/lunar/commit/716ec91d)).
- **lua-language-server missing from the kind registry** (BUG-373): the kind is provisionable again ([34d2daab](https://github.com/internetisalie/lunar/commit/34d2daab)).
- **Provision dialog shows raw kind ids** (BUG-370): checkboxes resolve display names ([7e8b6734](https://github.com/internetisalie/lunar/commit/7e8b6734)).
- **Change Versions dialog leaves root directory editable** (BUG-371): the field is disabled ([117eaffe](https://github.com/internetisalie/lunar/commit/117eaffe)).
- **Env status-bar widget in non-Lua projects** (BUG-375): gated on the project having a Lua env ([6206ddf3](https://github.com/internetisalie/lunar/commit/6206ddf3)).
- **App-level Provision targets the wrong project** (BUG-372): the active project is resolved correctly ([88084136](https://github.com/internetisalie/lunar/commit/88084136)).
- **Publish Rock API key unmanageable after rotation** (BUG-376): a bad key is cleared and re-prompted ([f05e51de](https://github.com/internetisalie/lunar/commit/f05e51de)).
- **Run Test Matrix covers only the first rockspec** (BUG-377): all discovered rockspecs run ([91b754fb](https://github.com/internetisalie/lunar/commit/91b754fb)).
- **`global` lexed as a hard keyword pre-5.5** (BUG-361): it lexes contextually — identifier before
  5.5, declaration from 5.5 ([0566cfbc](https://github.com/internetisalie/lunar/commit/0566cfbc)).

## [0.18] — MVP milestone & first tagged release

- **Runtime & platform support** (TARGET): project target selection with platform + version
  granularity; Standard Lua 5.1–5.5, LuaJIT, Redis 5/6/7 and Valkey 7.2/8, with scaffolding for
  Tarantool, OpenResty and Pandoc; platform-specific stdlib stubs resolved from the target; and
  `--std` follows the active target.
- **Apache-2.0 licensing**: `LICENSE`, `NOTICE` and `THIRD-PARTY.md` bundled at the plugin root in
  every zip.
- **README refresh**: accurate versions, live doc links, the full epic list and Lua 5.1–5.5.
- **LuaRocks Packages crash** (BUG-379): the package-browser debounce `Alarm` had no parent
  `Disposable` and threw on every open ([1b6a8ee2](https://github.com/internetisalie/lunar/commit/1b6a8ee2)).
- **RockspecBridge log noise** (BUG-380): the "no Lua runtime configured" message is `debug`, not
  `warn` ([bab34472](https://github.com/internetisalie/lunar/commit/bab34472)).
- **Release build**: `patchPluginXml` accepts milestone-style CHANGELOG headers, so overriding the
  plugin version no longer fails.
- **Redis sandbox false positive and quick-doc over-triggering** (REDIS-06): the sandbox inspection
  respects a shadowing local, and command docs surface only on the command-name literal ([5b7c9d0c](https://github.com/internetisalie/lunar/commit/5b7c9d0c)).
- **Parser error recovery for block constructs** (SYNTAX-18): `do`/`while`/`repeat`/function rules pin
  after their opening keyword, so a half-written block yields a partial PSI node instead of cascading
  to end of file ([5ad20590](https://github.com/internetisalie/lunar/commit/5ad20590)).
- **Typed lambda parameters from expected callback types** (TYPE-10): a lambda passed to a `fun(...)`
  parameter infers its own parameter types with no manual `---@param` ([b7c71001](https://github.com/internetisalie/lunar/commit/b7c71001)).

## [0.17] — Redis & Valkey integration (REDIS epic)

- **Connections & Script Run Configuration** (REDIS-01): RESP client + connection management.
- **LDB Debug Adapter** (REDIS-02): server-side Lua debugging.
- **Valkey Runtime Target** (REDIS-03): Valkey 7.2/8 as first-class targets with `server.*` stubs
  and a "Valkey-only API under Redis target" inspection + quick fix.
- **Language-Engine Integration** (REDIS-04): ambient `redis.*`/`KEYS`/`ARGV` typing & suppression.
- **Redis Functions Workflow** (REDIS-05): `register_function` support and the Functions panel.

## [0.16] — Editor ergonomics & structural editing (EDITOR epic)

- **Smart Typing** (EDITOR-01): auto-close and keyword-pair completion.
- **Spellchecking** (EDITOR-02): comments, strings, and declaration names.
- **TODO / FIXME Indexing** (EDITOR-03) in Lua and LuaCATS comments.
- **Smart Word Selection** (EDITOR-04): construct-aware `Ctrl+W`.
- **Surround With** (EDITOR-05) and **Unwrap / Remove** (EDITOR-06).
- **Move Statement / Element** (EDITOR-07): block-aware structural moves.
- **Smart Enter** (EDITOR-08): complete half-written blocks and calls.

## [0.15] — Unified Lua toolchain management (TOOLING epic)

- **Toolchain Model & Registry** (TOOLING-01): unified discovery + version probing.
- **Resolution, Binding & Environments** (TOOLING-02): project/global precedence + environments.
- **Execution & Environment Injection** (TOOLING-03): one PATH/`LUA_PATH`/`LUA_CPATH` service.
- **Native Provisioning Engine** (TOOLING-04): in-plugin builds, no Python/hererocks dependency.
- **Consumer Migration & Legacy Removal** (TOOLING-05): clean-break cutover.
- **Settings UI Consolidation** (TOOLING-06): a single Lua settings tree.
- **Health Monitoring & Diagnostics** (TOOLING-07).

## [0.14] — Schema-driven data files (SCHEMA epic)

- **Lua JSON-Schema Engine** (SCHEMA-01).
- **Schema Providers**: rockspec (SCHEMA-02), `.luacheckrc` (SCHEMA-03), busted config (SCHEMA-04).

## [0.13] — LuaRocks multi-rock workspaces & environment (ROCKS, reopened)

- **Multi-Rock Workspace Discovery** (ROCKS-09): index-backed, cached rockspec forest.
- **Rockspec Module Resolution** (ROCKS-05): `LUA_PATH`/`LUA_CPATH` from derived roots.
- **Project LuaRocks Environment** (ROCKS-06): per-server resolver, API-key store, server override.
- **Workspace Build Orchestration** (ROCKS-10): dependency-ordered, topo-sorted builds.
- **Makefile Task Integration** (ROCKS-11) and **Project-View Roots & Marking** (ROCKS-12).

## [0.12] — Internal & maintenance (MAINT epic)

- Test-coverage features (MAINT-10–18), Kotlin-native token holders (MAINT-19), headless
  parser/lexer generation (MAINT-20), and the DBGp transport rewrite (MAINT-22) — largely
  user-invisible.
- **Fix**: `@return` comma parsing — parse error on comma-separated types in `@return` (BUG-134).

## [0.11] — Backlog & differentiators

- **Parameter Name Hints** (COMP-05).
- **Test Runner Integration** (RUN-05).
- **StyLua Compatibility** (FORMAT-07).
- **Flow-Sensitive Analysis** (TYPE-08).
- **Full-Text Documentation Search** (DOC-06-04).
- **Lua 5.5 Support** (SYNTAX-09): `global` declarations and language-level model.

## [0.10] — Tool inventory & LuaRocks (TOOL + ROCKS epics)

- **Tool Registry & Discovery** (TOOL-01), **Project Binding & Env** (TOOL-02), **UI & Health
  Monitoring** (TOOL-03) for external Lua binaries (`luarocks`, `luacheck`, `lua-format`).
- **LuaRocks**: Task Execution & Run Configs (ROCKS-04), Dependency Resolution (ROCKS-03), Package
  Browser (ROCKS-02), Project Initialization (ROCKS-01), Publishing (ROCKS-08).

## [0.9] — Quick wins & differentiators

- **Lua Interpreter SDK** (RUN-01), **Run Configurations** (RUN-02) + **Validation** (RUN-04).
- **Interactive Console / REPL** (RUN-03): multi-line trial-parse + history.
- **Documentation Indexing** (DOC-06): stub index + type map.
- **Method Separators** (SYNTAX-05), lexer optimization (SYNTAX-15), remaining inlay hints.

## [0.8] — Refactoring & intentions

- **String Quote Conversion** (INTENT-01): `'…'` ↔ `"…"` ↔ `[[…]]`.
- **Invert `if`** (INTENT-02): negate condition + swap `then`/`else`.
- **Variable Name Suggestion** (INTENT-03): `getUser()` → `user`.
- **Rename Names Validator** (REFACT-05) and **Create-from-Usage** intentions (REFACT-06).

## [0.7] — Formatting

- **Blank-Line Management** (FORMAT-03), **Expression Wrapping** (FORMAT-04), **Alignment**
  (FORMAT-05, opt-in), **Comment Formatting** (FORMAT-06, opt-in).

## [0.6] — Completion polish

- **Cross-File Completion** (COMP-03): recursive/transitive resolution with cycle guard.
- **Postfix Templates** (COMP-06): 11 templates. **Live Templates** (COMP-07): 16 templates.
- **Block Auto-Complete** (COMP-08): balanced `end`/`until`/`}` insertion.

## [0.5] — Type-system hardening

- **External-API Stubs** (TYPE-07): cross-file `require`→stub resolution + type injection.
- **Union Distribution Hardening** (TYPE-09): canonicalization limits, memoization, member-specific
  diagnostics.

## [0.4] — Inspections

- **Global-creation inspection** (INSP-05).
- **Variable-shadowing inspection** (INSP-06).
- **Deprecated-usage inspection** (INSP-08).
- **Unused local / parameter inspection** (INSP-02).
- **Unreachable-code inspection** (INSP-04).
- **Suspicious-concatenation inspection** (INSP-07).
- **Type-mismatch inspection** (INSP-03).
- **Language-level compliance inspection** (INSP-09).

## [0.3] — Navigation dependents & refactoring

- **Read/Write Access Detector** (NAV-10).
- **Introduce Variable** (REFACT-02) and **Safe Delete** (REFACT-03).

## [0.2] — Navigation & references core

- **Find Usages** (NAV-02), **Go to Class/File/Symbol** (NAV-03), **Return Highlighter** (NAV-09).

## [0.1] — Type-system intelligence

- **Undeclared-Variable Inspection** (INSP-01), **Auto-Import Completion** (COMP-03-03).
- **Method-Chaining Inlay Hints** (SYNTAX-07-07, +large-file threshold) and **Inferred-Type
  Highlighting** (SYNTAX-17).
- **Method-Override Markers** (NAV-05) and **Type-Hierarchy View** (NAV-06).

## [0.0] — Type engine foundation

- **Union Types** (TYPE-09 P0–P4): infrastructure, flattening, compatibility limits + memoization,
  error reporting, verification & perf.
- **Type-Inferred Completion** (COMP-04): `self` / `__index` resolution.
- **Class/Table Definitions** (TYPE-02): implicit fields discovered from assignments.

### Initial Work

The base plugin, established before the first versioned milestone:

- **Lexer** and **parser / PSI** for the Lua grammar.
- **LuaCATS / LuaDoc** annotation support.
- **Syntax highlighting**.
- **Initial type engine**.
