package net.internetisalie.lunar.type.link

import com.intellij.testFramework.fixtures.BasePlatformTestCase
import net.internetisalie.lunar.lang.psi.LuaFile
import net.internetisalie.lunar.lang.psi.types.link.LuaDeclPaths
import net.internetisalie.lunar.lang.psi.types.link.LuaFileSummary
import net.internetisalie.lunar.lang.psi.types.link.LuaPatchKeys
import net.internetisalie.lunar.lang.psi.types.link.LuaSummarizer
import net.internetisalie.lunar.lang.psi.types.link.LuaSummaryPatch
import net.internetisalie.lunar.lang.psi.types.link.LuaSymFunction
import net.internetisalie.lunar.lang.psi.types.link.LuaSymTable
import net.internetisalie.lunar.lang.psi.types.link.LuaSymType

/** TYPE-25-01 phase 3: the summarizer's rules, through the engine's own comment hosting. */
class LuaSummarizerTest : BasePlatformTestCase() {
    private fun summarize(
        text: String,
        name: String = "subject.lua",
    ): LuaFileSummary = LuaSummarizer().summarize(myFixture.addFileToProject(name, text) as LuaFile)

    private fun LuaFileSummary.parts(className: String): List<LuaSymTable> =
        classParts.getValue(className).map {
            tables[it]
        }

    private fun LuaFileSummary.patchKeys(): List<String> = patches.map { keyOf(it) }

    private fun LuaFileSummary.keyOf(patch: LuaSummaryPatch): String =
        requireNotNull(
            LuaPatchKeys.keyOf(patch) {
                vars[it]
            },
        )

    private fun LuaFileSummary.declared(path: String): LuaSymType = declarations.getValue(path)

    /** The table held by the variable a declaration path names. */
    private fun LuaFileSummary.tableOfVariable(path: String): Int {
        val variable = declared(path) as LuaSymType.VarRef
        return (vars[variable.local].single() as LuaSymType.TableRef).local
    }

    fun testClassHeadAfterMethod() {
        val summary = summarize("function C:m() end\n---@class C\n")

        val part = summary.parts("C").single { it.methodPart }
        assertEquals(listOf("m"), part.fields.keys.toList())
        assertFalse(summary.patchKeys().contains("pg:C"))
    }

    fun testDeclaredAtTheWrite() {
        val summary = summarize("function C:m() end\nC = {}\n")

        assertEquals(listOf("pg:C"), summary.patchKeys())
        assertEquals(listOf("m"), summary.patches.single().path)
        val globalVariable = summary.globals.getValue("C") as LuaSymType.VarRef
        val table = summary.tables[(summary.vars[globalVariable.local].single() as LuaSymType.TableRef).local]
        assertFalse(table.fields.containsKey("m"))
    }

    fun testClassTagInsideFunction() {
        val text = "function X:m() end\nfunction M.inject(r)\n  ---@class X\n  X = r\nend\n"
        val summary = summarize(text)

        val parts = summary.parts("X")
        assertEquals(2, parts.size)
        assertEquals(
            listOf("m"),
            parts
                .single { it.methodPart }
                .fields.keys
                .toList(),
        )
        assertTrue(parts.any { !it.methodPart && it.className == "X" })
        assertFalse(summary.patchKeys().contains("pg:X"))
    }

    fun testI7() {
        val text =
            """
            ---@class C
            local C = {}
            ---@param p C
            function C.use(p)
              p.k = 1
              p.f = function() end
            end
            function C:init()
              self.x = 1
            end
            """.trimIndent() + "\n"
        val summary = summarize(text)

        val members = summary.parts("C").flatMap { it.fields.keys }.toSet()
        assertEquals(setOf("f", "init", "use", "x"), members)
        assertEquals(listOf("pc:C"), summary.patchKeys())
        assertEquals(listOf("k"), summary.patches.single().path)
    }

    fun testFirstStatementClass() {
        val summary = summarize("function M.make()\n  ---@class C\n  local C = {}\n  return C\nend\n")

        val function = summary.functions.single()
        val variable = function.inferredReturns[0] as LuaSymType.VarRef
        val held = (summary.vars[variable.local].single() as LuaSymType.TableRef).local
        assertEquals(listOf(held), summary.classParts.getValue("C"))
        assertEquals("C", summary.tables[held].className)
    }

    fun testFirstStatementParam() {
        val summary = summarize("function M.outer()\n  ---@param p C\n  M.cb = function(p) p.k = 1 end\nend\n")

        assertEquals(listOf("pc:C", "pg:M", "pg:M"), summary.patchKeys().sorted())
        val classPatches = summary.patches.filter { LuaPatchKeys.keyOf(it) { id -> summary.vars[id] } == "pc:C" }
        assertEquals(listOf(listOf("k")), classPatches.map { it.path })
    }

    fun testAssignmentNearestAnnotation() {
        val summary = summarize("local z = 1\n---@class K\n\n---@type L\nx = {}\n")

        val variable = summary.globals.getValue("x") as LuaSymType.VarRef
        assertEquals("[ClassRef(\"L\", [])]", LuaSymRender.list(summary.vars[variable.local]))
        val bare = summary.classParts.getValue("K").single()
        assertTrue(summary.vars.none { writes -> writes.any { it is LuaSymType.TableRef && it.local == bare } })
    }

    fun testBlankLineRule() {
        val summary = summarize("---@class A\n\nlocal A = {}\n---@class B\n\nB = {}\n")

        val a = summary.classParts.getValue("A").single()
        assertTrue(summary.tableOfVariable("local:A#0") != a)
        assertNull(summary.tables[summary.tableOfVariable("local:A#0")].className)
        val globalB = summary.globals.getValue("B") as LuaSymType.VarRef
        val tableB = (summary.vars[globalB.local].single() as LuaSymType.TableRef).local
        assertEquals(listOf(tableB), summary.classParts.getValue("B"))
    }

    fun testPlainCommentRule() {
        val summary = summarize("---@class A\n--[[ note ]]\nlocal A = {}\n---@class B\n--[[ note ]]\nB = {}\n")

        assertEquals(listOf(summary.tableOfVariable("local:A#0")), summary.classParts.getValue("A"))
        val globalB = summary.globals.getValue("B") as LuaSymType.VarRef
        val tableB = (summary.vars[globalB.local].single() as LuaSymType.TableRef).local
        assertEquals(listOf(tableB), summary.classParts.getValue("B"))
    }

    /** BUG-137: `package` is a scope keyword, so the class part holds `_f`, not a field named `package`. */
    fun testFieldPackageScopeNamesTheFieldAfterIt() {
        val summary =
            summarize("---@class Inst\n---@field package _f number\n---@field g number\nlocal M = {}\nreturn M\n")

        assertEquals(setOf("_f", "g"), summary.parts("Inst").flatMap { it.fields.keys }.toSet())
    }

    /** BUG-138: a `---` block right after a plain `--` line is still a LuaCATS comment. */
    fun testCatsBlockAfterAPlainCommentIsAClassPart() {
        val summary =
            summarize(
                "-- a plain comment\n--- @class CTrig\n--- @field id integer\n\n--- @type CTrig\n" +
                    "local trigger = { id = -1 }\nfunction trigger.go() end\nreturn trigger\n",
            )

        assertTrue(summary.parts("CTrig").any { it.fields.containsKey("id") })
    }

    fun testMethodCallForm() {
        val summary = summarize("local o = require(\"o\"); return o:a(1):b()\n")

        val expected = "MethodCall(MethodCall(VarRef(0), \"a\", [Prim(\"number\")], 0), \"b\", [], 0)"
        assertEquals(expected, LuaSymRender.render(summary.export))
        assertEquals("[Require(\"o\")]", LuaSymRender.list(summary.vars[0]))
    }

    fun testDeclarationsMatchEnumeration() {
        val text =
            "M = {}; M.f = function() M.f = 1 end; " +
                "function M.g() function M.g() return 1 end; return \"s\" end\n"
        val file = myFixture.addFileToProject("decl.lua", text) as LuaFile
        val summary = LuaSummarizer().summarize(file)

        val expectedPaths = LuaDeclPaths.declarationsOf(file).map { it.first }.sorted()
        assertEquals(listOf("field:M.f#0", "field:M.f#1", "func:M.g#0", "func:M.g#1"), expectedPaths)
        assertEquals(expectedPaths, summary.declarations.keys.toList())
        assertTrue(LuaSymRender.render(summary.declared("field:M.f#0")).startsWith("FunctionRef("))
        assertEquals("Prim(\"number\")", LuaSymRender.render(summary.declared("field:M.f#1")))
        assertEquals("Prim(\"string\")", LuaSymRender.render(returnOf(summary, "func:M.g#0")))
        assertEquals("Prim(\"number\")", LuaSymRender.render(returnOf(summary, "func:M.g#1")))
    }

    private fun returnOf(
        summary: LuaFileSummary,
        path: String,
    ): LuaSymType = summary.functions[(summary.declared(path) as LuaSymType.FunctionRef).local].inferredReturns[0]

    fun testCyclicNode() {
        val summary = summarize("local M = {}\nfunction M.f() return M end\nreturn M\n")

        assertEquals(1, summary.tables.size)
        assertEquals(1, summary.functions.size)
        assertEquals("VarRef(0)", LuaSymRender.render(summary.functions.single().inferredReturns[0]))
        assertEquals("[TableRef(0)]", LuaSymRender.list(summary.vars[0]))
    }

    fun testHalfTypedFunctionDoesNotBreakItsNeighbours() {
        val summary = summarize("local a = 1\nfunction\nreturn a\n")

        assertEquals("VarRef(0)", LuaSymRender.render(summary.export))
        assertEquals("[Prim(\"number\")]", LuaSymRender.list(summary.vars[0]))
    }

    fun testErrorInsideATableFieldKeepsTheExport() {
        val summary = summarize("return { a = 1, b = 2 + }\n")

        val table = summary.tables[(summary.export as LuaSymType.TableRef).local]
        assertEquals("Prim(\"number\")", LuaSymRender.render(table.fields.getValue("a")))
    }

    fun testErrorInsideAFunctionBodyDegradesOnlyThatUnit() {
        val text = "local M = {}\nfunction M.f()\n  local t = { a = 1, b = 2 + }\n  return t\nend\nreturn M\n"
        val summary = summarize(text)

        val function = summary.functions.single()
        val variable = function.inferredReturns[0] as LuaSymType.VarRef
        val table = summary.tables[(summary.vars[variable.local].single() as LuaSymType.TableRef).local]
        assertEquals("Prim(\"number\")", LuaSymRender.render(table.fields.getValue("a")))
    }

    fun testDeclarationPathsAgreeInAClassCall() {
        val text =
            "local Foo = Class{ init = function(self) self.x = 1 end }\n" +
                "function Foo:reset() self.x = \"s\" end\n"
        val file = myFixture.addFileToProject("class.lua", text) as LuaFile
        val summary = LuaSummarizer().summarize(file)

        assertEquals(LuaDeclPaths.declarationsOf(file).map { it.first }.sorted(), summary.declarations.keys.toList())
        assertEquals("Prim(\"number\")", LuaSymRender.render(summary.declared("field:self.x#0")))
        assertEquals("Prim(\"string\")", LuaSymRender.render(summary.declared("field:self.x#1")))
        val foo = summary.tables[summary.tableOfVariable("local:Foo#0")]
        assertEquals(listOf("init", "reset", "x"), foo.fields.keys.toList())
    }

    fun testDeclarationPathsAgreeInAFileWithAParseError() {
        val text = "function M.f() return \"a\" + end\nfunction M.f() return \"s\" end\nreturn M\n"
        val file = myFixture.addFileToProject("broken.lua", text) as LuaFile
        val summary = LuaSummarizer().summarize(file)

        assertEquals(LuaDeclPaths.declarationsOf(file).map { it.first }.sorted(), summary.declarations.keys.toList())
        assertEquals("Prim(\"string\")", LuaSymRender.render(returnOf(summary, "func:M.f#1")))
    }

    fun testAssignmentAndSelfWritesOnAClassTaggedGlobalAreClassParts() {
        val summary = summarize("---@class Foo\nfunction Foo:init() self.x = 1 end\nFoo.VERSION = \"1\"\n")

        val members =
            summary
                .parts("Foo")
                .filter { it.methodPart }
                .flatMap { it.fields.keys }
                .toSet()
        assertEquals(setOf("init", "x", "VERSION"), members)
        assertEquals(emptyList<String>(), summary.patchKeys())
    }

    fun testTheSameWritesWithoutAClassTagArePatches() {
        val summary = summarize("function Foo:init() self.x = 1 end\nFoo.VERSION = \"1\"\n")

        assertEquals(listOf("pg:Foo", "pg:Foo", "pg:Foo"), summary.patchKeys())
        assertEquals(listOf(listOf("x"), listOf("init"), listOf("VERSION")), summary.patches.map { it.path })
        assertFalse(summary.classParts.containsKey("Foo"))
    }

    fun testWritesThroughAClassVariableKeepTheirWholePath() {
        val summary = summarize("---@param p C\nlocal function f(p) p.a.k = 1 end\n")

        assertEquals(listOf("pc:C"), summary.patchKeys())
        assertEquals(listOf("a", "k"), summary.patches.single().path)
    }

    fun testWriteThroughADeclaredGlobalIsAPatch() {
        val summary = summarize("Foo = require(\"a\")\nFoo.x = 1\n")

        assertEquals(listOf("pg:Foo"), summary.patchKeys())
        assertEquals(listOf("x"), summary.patches.single().path)
    }

    fun testAClassTagMakesThatWriteAClassPart() {
        val summary = summarize("Foo = require(\"a\")\nFoo.x = 1\n---@class Foo\n")

        assertEquals(emptyList<String>(), summary.patchKeys())
        assertEquals(
            setOf("x"),
            summary
                .parts("Foo")
                .filter { it.methodPart }
                .flatMap { it.fields.keys }
                .toSet(),
        )
    }

    fun testAFunctionIsLocatedAtItsStart() {
        val text = "-- note\nlocal function helper() return 1 end\nlocal g = function() end\n"
        val summary = summarize(text)

        assertEquals(
            listOf(text.indexOf("function()"), text.indexOf("local function")),
            summary.locations.functions.toList(),
        )
    }

    fun testReturnSelfIsTheClassWhenTheReceiverIsKnown() {
        val summary = summarize("---@return self\nfunction C:m() end\n")

        val function = summary.functions[(summary.declared("func:C:m#0") as LuaSymType.FunctionRef).local]
        assertEquals("[ClassRef(\"C\", [])]", LuaSymRender.list(requireNotNull(function.declaredReturns)))
    }

    fun testRepeatedGlobalDefaultsAreSummarizedInBoundedTime() {
        val text =
            (1..24).joinToString(
                "\n",
            ) { "Db = Db or {}\nDb.global = Db.global or {}\nDb.global.k$it = Db.global.k$it or {}" }
        val started = System.nanoTime()
        val summary = summarize(text + "\n")

        val elapsedMs = (System.nanoTime() - started) / 1_000_000
        assertTrue("took $elapsedMs ms", elapsedMs < 2_000)
        assertTrue(summary.globals.containsKey("Db"))
    }

    /** The term a variable chain ends in: a variable holding exactly one write stands for it. */
    private fun LuaFileSummary.settled(term: LuaSymType): LuaSymType =
        if (term is LuaSymType.VarRef) settled(vars[term.local].single()) else term

    private fun LuaFileSummary.functionOfField(
        table: LuaSymTable,
        name: String,
    ): LuaSymFunction = functions[(settled(table.fields.getValue(name)) as LuaSymType.FunctionRef).local]

    fun testImplicitSelf() {
        val summary =
            summarize(
                """
                local C = {}
                ---@generic T
                ---@param x T
                ---@return T
                function C:id(x) return x end
                ---@generic T
                ---@param x T
                ---@return T
                function C.id2(self, x) return x end
                return C
                """.trimIndent() + "\n",
                "c.lua",
            )

        val table = summary.tables[(summary.settled(summary.export) as LuaSymType.TableRef).local]
        assertEquals(setOf("id", "id2"), table.fields.keys)
        val id = summary.functionOfField(table, "id")
        val id2 = summary.functionOfField(table, "id2")
        assertEquals(listOf("x"), id.params.map { it.name })
        assertTrue(id.implicitSelf)
        assertEquals(listOf("self", "x"), id2.params.map { it.name })
        assertFalse(id2.implicitSelf)
    }

    /** TYPE-25-05 Phase 2: a signature is declared when some non-self parameter has a `---@param` type. */
    fun testDeclaredSignatureFromParamTags() {
        val summary =
            summarize(
                """
                local C = {}
                ---@param a number
                function C.f(a, b) end
                function C.g(a) end
                ---@param self C
                function C:m(x) end
                ---@param x number
                function C:n(x) end
                ---@param zz number
                function C.h(a) end
                return C
                """.trimIndent() + "\n",
                "c.lua",
            )

        val table = summary.tables[(summary.settled(summary.export) as LuaSymType.TableRef).local]
        val declared =
            listOf(
                "f",
                "g",
                "h",
                "m",
                "n",
            ).associateWith { summary.functionOfField(table, it).declaredSignature }
        assertEquals(mapOf("f" to true, "g" to false, "h" to false, "m" to false, "n" to true), declared)
    }

    /** BUG-142: a `...` in the parameter list is a trailing untyped `...` parameter. */
    fun testVarargIsATrailingParameter() {
        val summary =
            summarize(
                """
                local C = {}
                ---@param a number
                function C.f(a, ...) end
                function C.g(...) end
                function C.h(a) end
                return C
                """.trimIndent() + "\n",
                "c.lua",
            )

        val table = summary.tables[(summary.settled(summary.export) as LuaSymType.TableRef).local]
        val params =
            listOf("f", "g", "h").associateWith { name ->
                summary.functionOfField(table, name).params.map { it.name to (it.type != null) }
            }
        val expected =
            mapOf(
                "f" to listOf("a" to true, "..." to false),
                "g" to listOf("..." to false),
                "h" to listOf("a" to false),
            )
        assertEquals(expected, params)
        assertTrue(summary.functionOfField(table, "f").declaredSignature)
        assertFalse(summary.functionOfField(table, "g").declaredSignature)
    }

    private fun LuaFileSummary.globalFunction(name: String): LuaSymFunction =
        functions[(settled(globals.getValue(name)) as LuaSymType.FunctionRef).local]

    fun testCaptureParameter() {
        val summary =
            summarize(
                """
                ---@class Dog
                ---@field bark number
                local Dog = {}
                ---@generic T
                ---@param name `T`
                ---@return T
                function new(name) end
                ---@generic T
                ---@param name T
                ---@return T
                function plain(name) end
                return Dog
                """.trimIndent() + "\n",
                "f.lua",
            )

        assertEquals(
            "Capture(\"T\")",
            LuaSymRender.render(
                requireNotNull(
                    summary
                        .globalFunction("new")
                        .params
                        .single()
                        .type,
                ),
            ),
        )
        assertEquals(
            "Generic(\"T\")",
            LuaSymRender.render(
                requireNotNull(
                    summary
                        .globalFunction("plain")
                        .params
                        .single()
                        .type,
                ),
            ),
        )
    }

    fun testGenericScopes() {
        val summary =
            summarize(
                """
                ---@class Box<T>
                ---@field v T
                local Box = {}
                ---@generic T
                ---@param x T
                ---@return T
                local function f(x) return x end
                ---@generic T
                ---@param x T
                ---@return T
                local function g(x) return x end
                return { a = g, b = f, box = Box }
                """.trimIndent() + "\n",
                "s.lua",
            )

        val scopes = summary.functions.map { (it.params.single().type as LuaSymType.Generic).scope }
        assertEquals(listOf("f0", "f1"), scopes)
        val boxTable = summary.tables.single { it.fields.containsKey("v") }
        assertEquals("c:Box", (boxTable.fields.getValue("v") as LuaSymType.Generic).scope)
    }
}
