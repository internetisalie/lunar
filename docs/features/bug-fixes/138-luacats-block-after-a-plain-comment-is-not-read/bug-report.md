---
id: "BUG-138"
title: "A LuaCATS block directly after a plain `--` comment line is not read"
type: "bug"
parent_id: "BUG"
status: "done"
priority: "medium"
folders:
  - "[[features/bug-fixes|bug-fixes]]"
---

# BUG-138: a LuaCATS block after a plain `--` line is not read

## 1. Reproduction
One file `al3.lua`:
```lua
-- a plain comment
--- @class CTrig
--- @field id integer

--- @type CTrig
local trigger = { id = -1 }
function trigger.go() end
return trigger
```

## 2. Expected vs Actual
- **Expected:** class `CTrig` with field `id: integer`; `trigger.id` is `integer`.
- **Actual:** no LuaCATS comment is found at offset 0, so `CTrig` is never declared with its fields. The
  TYPE-25 summary's only class part for `CTrig` is the method part holding `go`, and the engine types
  `trigger` as a plain table. Without the `-- a plain comment` line, the block is read correctly.

In the corpus this drops every `@field` of blink.cmp's `blink.cmp.CompletionTrigger`
(`completion/trigger/init.lua:3-21`), whose `@class` follows plain `--` lines.

## 3. Where
The LuaCATS comment is not recognised when its first `---` line directly follows a `--` line; likely in the
lexer's comment merging or the `LuaCatsComment` detection. Shared by the engine and the TYPE-25
summarizer, so it must be fixed before TYPE-25-06's parity gate (DR-11). Found by TYPE-25 DR-09
(risks-and-gaps Gap 2.8).

## 4. Root Cause
`LuaLexer`'s `MultiLineMergingLexerAdapter` joins consecutive short-comment lines into one `SHORTCOMMENT` token,
and `LuaLexer.getTokenType` turns that token into a `LUACATS_COMMENT` only when every line starts with `---`. A
plain `--` line is lexed as its own run, and the merge carried on into the `---` block after it, so the merged
token started with `-- a plain comment` and the whole block stayed a plain comment. Neither the type engine nor
the summarizer saw a LuaCATS comment at all. The flex lexer already lexes a `---` line, with the `--` lines after
it, as one token; only the merge crossed from a plain run into it.

## 5. Fix
`MultiLineMergingLexerAdapter` stops a run before a line that starts with `---`, so that line opens its own token
and is read as LuaCATS when it qualifies. The plain lines before it stay a plain comment, which both comment
hosting walks (`LuaPsiImplUtil.getCatsComment`, `LuaCatsHosting.getAllCatsComments`) already step over. A `---`
block followed by `--` lines is unchanged. The stub version, `LuaSummaryIndex`, `LuaCatsTypeNameIndex` (3 to 4),
`LuaDescriptionIndex` (6 to 7) and `LuaReceiverMemberIndex` are bumped, since a persisted index would keep missing
these blocks.

## 6. Verification
- `TestLuaLexer`'s `luacats comments`: two plain lines then a `---` block lex as `SHORTCOMMENT`, whitespace,
  `LUACATS_COMMENT`.
- `LuaSummarizerTest.testCatsBlockAfterAPlainCommentIsAClassPart`: `CTrig` has a class part with `id`.
- `LuaCatsReadingTest.testBlockAfterAPlainCommentDeclaresItsFields`: `CTrig`'s member `id` is `integer` under both
  engines (was no member). `trigger.id` read as a value is `number` with and without the plain line, under both
  engines, so the report's `integer` expectation for it does not hold, and the test reads the class member.
