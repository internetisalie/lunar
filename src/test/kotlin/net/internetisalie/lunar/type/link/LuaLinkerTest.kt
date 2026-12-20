package net.internetisalie.lunar.type.link

import com.intellij.openapi.application.runReadAction
import com.intellij.psi.PsiFile
import com.intellij.testFramework.LightVirtualFile
import com.intellij.testFramework.fixtures.BasePlatformTestCase
import com.intellij.util.indexing.FileBasedIndex
import net.internetisalie.lunar.lang.LuaFileType
import net.internetisalie.lunar.lang.psi.types.link.LuaFileSummary
import net.internetisalie.lunar.lang.psi.types.link.LuaLinkCellKind
import net.internetisalie.lunar.lang.psi.types.link.LuaLinkCells
import net.internetisalie.lunar.lang.psi.types.link.LuaLinkEntryKind
import net.internetisalie.lunar.lang.psi.types.link.LuaLinkKeys
import net.internetisalie.lunar.lang.psi.types.link.LuaLinkNames
import net.internetisalie.lunar.lang.psi.types.link.LuaLinkRendering
import net.internetisalie.lunar.lang.psi.types.link.LuaLinkSession
import net.internetisalie.lunar.lang.psi.types.link.LuaLinkTermText
import net.internetisalie.lunar.lang.psi.types.link.LuaLinkValue
import net.internetisalie.lunar.lang.psi.types.link.LuaSummaries
import net.internetisalie.lunar.lang.psi.types.link.LuaSymType

/**
 * TYPE-25-02 phase 2: the linker, through a fresh [LuaLinkSession] per query order, compared by
 * [LuaLinkRendering] (implementation plan, TYPE-25-02 tests; requirements cases 3, 4, 4b, 6 and 7).
 */
class LuaLinkerTest : BasePlatformTestCase() {
    private val caseThreeExport = "{T0{name={string};other={string};}B[]}"

    private fun add(
        path: String,
        text: String,
    ): PsiFile = myFixture.addFileToProject(path, text)

    private fun lua(vararg lines: String): String = lines.joinToString("\n", postfix = "\n")

    private fun <T> inSession(block: (LuaLinkSession) -> T): T = runReadAction { block(LuaLinkSession(project)) }

    private fun LuaLinkSession.render(value: LuaLinkValue?): String =
        LuaLinkRendering.render(requireNotNull(value), reader)

    private fun LuaLinkSession.exportOf(file: PsiFile): String = render(export(file.virtualFile))

    private fun addCaseThree(): List<PsiFile> =
        listOf(
            add("a.lua", "local b = require(\"b\")\nlocal M = { name = \"a\" }\nM.other = b.name\nreturn M\n"),
            add("b.lua", "local a = require(\"a\")\nlocal M = { name = \"b\" }\nM.other = a.name\nreturn M\n"),
        )

    /** Each file's export after querying [order] in one fresh session, keyed by file name. */
    private fun exportsAfter(
        order: List<PsiFile>,
        all: List<PsiFile>,
    ): Map<String, String> =
        inSession { session ->
            order.forEach { session.export(it.virtualFile) }
            all.associate { it.name to session.exportOf(it) }
        }

    fun testCase3CycleEitherOrder() {
        val (a, b) = addCaseThree()

        listOf(listOf(a, b), listOf(b, a)).forEach { order ->
            assertEquals(
                mapOf("a.lua" to caseThreeExport, "b.lua" to caseThreeExport),
                exportsAfter(order, listOf(a, b)),
            )
        }
    }

    fun testCase4GlobalOwners() {
        val x = add("x.lua", "return g\n")
        val y = add("y.lua", "local _ = require(\"x\")\ng = 1\n")
        add("z.lua", "g = \"s\"\n")

        assertEquals("{number|string}", exportsAfter(listOf(x), listOf(x))["x.lua"])
        assertEquals("{number|string}", exportsAfter(listOf(y, x), listOf(x))["x.lua"])
    }

    fun testCase4bPatchThroughRoot() {
        add("a.lua", "return {}\n")
        add("b.lua", "Foo = require(\"a\")\n")
        val p = add("p.lua", "Foo.x = 1\n")
        val r = add("r.lua", "return require(\"a\").x\n")
        val s = add("s.lua", "return Foo.x\n")
        val expected = mapOf("r.lua" to "{}", "s.lua" to "{number}")

        assertEquals(expected, exportsAfter(listOf(r, s), listOf(r, s)))
        assertEquals(expected, exportsAfter(listOf(p, r, s), listOf(r, s)))
    }

    fun testCase6ClassMembers() {
        add(
            "shape.lua",
            lua(
                "---@class Shape",
                "---@field id number",
                "local Shape = {}",
                "",
                "---@return string",
                "function Shape:name() return \"shape\" end",
                "",
                "return Shape",
            ),
        )
        add(
            "square.lua",
            lua(
                "local Shape = require(\"shape\")",
                "",
                "---@class Square : Shape",
                "---@field side number",
                "local Square = setmetatable({}, { __index = Shape })",
                "",
                "---@return number",
                "function Square:area() return self.side * self.side end",
                "",
                "---@return self",
                "function Square:me() return self end",
                "",
                "return Square",
            ),
        )

        inSession { session ->
            val square = requireNotNull(session.linkedClass("Square"))
            assertEquals(listOf("area", "id", "me", "name", "side"), square.members.keys.toList())
            assertEquals("{number}", session.render(square.members["id"]))
            assertEquals("{F0S()->D[{string}]I[{string}]}", session.render(square.members["name"]))
            assertEquals("{C:Square}", session.render(session.reader.call(requireNotNull(square.members["me"]), 0)))
        }
    }

    fun testCase7StringMethods() {
        add("strlib.lua", "local up = 1\n---@class string\nlocal string = {}\nfunction string.shout(s) return up end\n")
        val u = add("u.lua", "local s = \"x\"\nreturn s:shout()\n")

        inSession { session ->
            assertEquals("{number}", session.exportOf(u))
            assertEquals(0, session.offEdgeReads)
        }
    }

    /** BUG-164: a function patched onto a class another file declares is read by member name, on its edge. */
    fun testAPatchedClassFunctionIsReadThroughARequiredInstance() {
        add("widget.lua", "---@class Widget\nlocal W = {}\nreturn W\n")
        add("extra.lua", "function Widget.extra() return 1 end\n")
        val u = add("u.lua", "local W = require(\"widget\")\nreturn W.extra()\n")

        inSession { session ->
            assertEquals("{number}", session.exportOf(u))
            assertEquals(0, session.offEdgeReads)
        }
    }

    /** BUG-164: a string function in a file with no `@class string` answers a colon call, on its edge. */
    fun testAStringFunctionIsReadByName() {
        add("patch.lua", "function string.split(s) return 1 end\n")
        val u = add("u.lua", "return (\"x\"):split()\n")

        inSession { session ->
            assertEquals("{number}", session.exportOf(u))
            assertEquals(0, session.offEdgeReads)
        }
    }

    /** BUG-164: the `string` class lists a `function string.f()`, though its declaring file wants none. */
    fun testTheStringClassListsAStringFunction() {
        add("patch.lua", "function string.split(s) return 1 end\n")

        inSession { session ->
            assertTrue("split" in requireNotNull(session.linkedClass("string")).members)
            assertEquals(0, session.offEdgeReads)
        }
    }

    /** A plain table joins its writes; a class table keeps its first (BUG-162, design §3.2 I5). */
    fun testJoinKeepsOwnUnknown() {
        val l =
            add(
                "l.lua",
                lua(
                    "local L = {}",
                    "function L.init(opts)",
                    "  L.items = opts.items",
                    "  L.items = {}",
                    "end",
                    "return L",
                ),
            )

        inSession { session ->
            val export = requireNotNull(session.export(l.virtualFile))
            assertEquals("{T0{}B[]}", session.render(session.reader.member(export, "items")))
        }
    }

    /**
     * TYPE-25-04 Phase 0: the cells join by plain union, so `a.lua`'s export cell keeps `c.lua`'s
     * `Unknown`; only the read-out at `export` drops it beside the known atom.
     */
    fun testJoinAtReadOut() {
        val a = add("a.lua", "local r = g\nreturn r\n")
        add("b.lua", "g = 1\n")
        add("c.lua", "g = require(\"nosuch\")\n")

        inSession { session ->
            assertEquals("{number}", session.exportOf(a))
            val exportCell =
                session.cellValues().entries.single { (cell, _) ->
                    cell.kind == LuaLinkCellKind.EXPORT && cell.cells.file.url == a.virtualFile.url
                }
            assertEquals("{number|?require-external}", session.render(exportCell.value))
        }
    }

    /**
     * `m.lua` reads a member of `mk`'s declared `table` return directly, with no join; `n.lua`
     * reads it through `extend`'s base, so its one contribution is all `Unknown` and is kept.
     */
    fun testJoinAllUnknownKept() {
        val mk = "---@return table\nlocal function mk() end\n"
        val m = add("m.lua", "${mk}local T = mk()\nreturn T.k\n")
        val n = add("n.lua", "${mk}local B = mk()\nlocal T = B:extend()\nreturn T.k\n")

        inSession { session ->
            assertEquals("{?field-of-table}", session.exportOf(m))
            assertEquals("{?field-of-table}", session.exportOf(n))
        }
    }

    /**
     * R3's recursion stack (design §3.3) is all that ends a member lookup around an inheritance
     * cycle: a table whose `__index` is itself, and two classes based on each other. Each file reads
     * the same member of the same atom twice, through two locals so the reads are two terms, not one
     * interned term with one hole: a stack entry that outlives its lookup answers the second read wrongly.
     */
    fun testInheritanceCycleTerminates() {
        val self =
            add(
                "self.lua",
                lua(
                    "local M = {}",
                    "M.hit = 1",
                    "setmetatable(M, { __index = M })",
                    "local o = {}",
                    "setmetatable(o, { __index = M })",
                    "local p = o",
                    "return { a = o.hit, b = p.hit, miss = o.miss }",
                ),
            )
        val classes =
            add(
                "classes.lua",
                lua(
                    "---@class A : B",
                    "local A = {}",
                    "A.a = 1",
                    "---@class B : A",
                    "local B = {}",
                    "B.b = \"s\"",
                    "---@type A",
                    "local x = A",
                    "local y = x",
                    "return { a = x.b, b = y.b, miss = x.miss }",
                ),
            )

        inSession { session ->
            assertEquals("{T0{a={number};b={number};miss={};}B[]}", session.exportOf(self))
            assertEquals("{T0{a={string};b={string};miss={};}B[]}", session.exportOf(classes))
        }
    }

    /** A table whose `__call` is itself (prism's `Object:adopt` under the relink sweep's swap edit) terminates. */
    fun testSelfCallTerminates() {
        val self =
            add(
                "selfcall.lua",
                lua(
                    "local t = {}",
                    "t.__call = t",
                    "local r = t()",
                    "return { r = r }",
                ),
            )

        inSession { session -> assertEquals("{T0{r={};}B[]}", session.exportOf(self)) }
    }

    fun testAliasCycle() {
        val al =
            add(
                "al.lua",
                lua(
                    "---@alias A B",
                    "---@alias B A",
                    "---@class Box<T>",
                    "local Box = {}",
                    "---@type Box<A>",
                    "local x = Box",
                    "return x",
                ),
            )

        inSession { session -> assertEquals("{C:Box<{?alias-cycle}>}", session.exportOf(al)) }
    }

    fun testHoleGuard() {
        val box =
            add(
                "box.lua",
                lua(
                    "---@class Box<T>",
                    "local Box = {}",
                    "function Box:get()",
                    "  ---@type Box<T>",
                    "  local b = self",
                    "  return b:get()",
                    "end",
                    "---@type Box<string>",
                    "local s = Box",
                    "return s:get()",
                ),
            )

        inSession { session -> assertEquals("{}", session.exportOf(box)) }
    }

    fun testPassCap() {
        val fwd = add("fwd.lua", chain(reverse = false))
        val rev = add("rev.lua", chain(reverse = true))
        val capped =
            (1..70).associate {
                "f%02d".format(it) to
                    if (it < 6) {
                        "{}"
                    } else if (it == 6) {
                        "{number}"
                    } else {
                        "{number}"
                    }
            }
        val uncapped = (1..70).associate { "f%02d".format(it) to "{number}" }

        inSession { session ->
            assertEquals(tableOf(capped), session.exportOf(fwd))
            assertEquals(64 to true, session.linkedSccs.last().let { it.passes to it.capped })
        }
        inSession { session ->
            assertEquals(tableOf(uncapped), session.exportOf(rev))
            assertEquals(2 to false, session.linkedSccs.last().let { it.passes to it.capped })
        }
    }

    private fun tableOf(fields: Map<String, String>): String =
        fields.entries.joinToString("", "{T0{", "}B[]}") {
            "${it.key}=${it.value};"
        }

    private fun chain(reverse: Boolean): String {
        val lines =
            (1..70).map { i ->
                val last = if (reverse) i == 1 else i == 70
                val next = "f%02d".format(if (reverse) i - 1 else i + 1)
                "t.f%02d = ".format(i) + if (last) "1" else "t.$next"
            }
        return (listOf("local t = {}") + lines + "return t").joinToString("\n", postfix = "\n")
    }

    fun testQueryOrderDoesNotMatter() {
        val files =
            addCaseThree() + listOf(add("o1.lua", "g = 1\n"), add("o2.lua", "g = \"s\"\n"), add("r.lua", "return g\n"))
        val byName = files.associateBy { it.name }
        val url = files.sortedBy { it.virtualFile.url }
        val third = listOf("o2.lua", "r.lua", "o1.lua", "a.lua", "b.lua").map { byName.getValue(it) }
        val expected =
            mapOf(
                "a.lua" to caseThreeExport,
                "b.lua" to caseThreeExport,
                "o1.lua" to "{nil}",
                "o2.lua" to "{nil}",
                "r.lua" to "{number|string}",
            )

        listOf(url, url.reversed(), third).forEach { order -> assertEquals(expected, exportsAfter(order, files)) }
    }

    fun testGlobalJoinsOwners() {
        add("o1.lua", "g = 1\n")
        add("o2.lua", "g = \"s\"\n")
        val r = add("r.lua", "return g\n")

        inSession { session ->
            assertEquals("{number|string}", session.render(session.global("g")))
            assertEquals(session.exportOf(r), session.render(session.global("g")))
            assertEquals("{?global-external}", session.render(session.global("zz")))
        }
    }

    fun testProjectOwnersBeforeLibrary() {
        add("v.lua", "_VERSION = 1\n")
        val r = add("r.lua", "return _VERSION\n")

        inSession { session -> assertEquals("{number}", session.exportOf(r)) }
    }

    fun testLibraryOnlyGlobal() {
        val r = add("r.lua", "return _VERSION\n")

        inSession { session -> assertEquals("{string}", session.exportOf(r)) }
    }

    fun testRequireCandidatesAndExternal() {
        add("m.lua", "return 1\n")
        add("a/m.lua", "return \"s\"\n")
        val q = add("q.lua", "return { m = require(\"m\"), x = require(\"nosuch\") }\n")

        inSession { session ->
            val export = requireNotNull(session.export(q.virtualFile))
            assertEquals("{string}", session.render(session.reader.member(export, "m")))
            assertEquals("{?require-external}", session.render(session.reader.member(export, "x")))
        }
    }

    /** TYPE-25-04 Phase 1: case 3's SCC reaches an exact last pass, so the settle is skipped. */
    fun testSettleSkippedWhenExact() {
        val (a, _) = addCaseThree()

        inSession { session ->
            session.export(a.virtualFile)
            val scc = session.linkedSccs.single { it.cells.size == 2 }
            assertTrue(scc.settled)
            assertEquals(0, scc.settleRounds)
        }
    }

    /** A hole keeps its id when an inserted term renumbers the term table (design §3.5 Hole keys). */
    fun testHoleTextsSurviveInsert() {
        val first = add("a.lua", lua("local x = g2.h", "return { x = x }"))
        val second = add("b.lua", lua("local x = g2.h", "return { a = w, x = x }"))

        runReadAction {
            val names = LuaLinkNames()
            val holes = listOf(first, second).map { HoleIds(summaryOf(it), names) }
            val globals = holes.map { it.entry { term -> term is LuaSymType.Global && term.name == "g2" } }
            val fields = holes.map { it.entry { term -> term is LuaSymType.Field && term.name == "h" } }
            assertFalse("the insert renumbers g:g2", globals[0] == globals[1])
            assertEquals(holes[0].idAt(globals[0]), holes[1].idAt(globals[1]))
            assertEquals(holes[0].idAt(fields[0]), holes[1].idAt(fields[1]))
        }
    }

    /** Raw texts are length-prefixed and lists counted, so one argument never reads as two. */
    fun testHoleTextsInjective() {
        val x =
            add(
                "x.lua",
                lua("local a = f(\"a,S:b\")", "local b = f(\"a\", \"b\")", "return { a = a, b = b }"),
            )

        runReadAction {
            val holes = HoleIds(summaryOf(x), LuaLinkNames())
            val calls = holes.entries { it is LuaSymType.Call }
            assertEquals(2, calls.size)
            assertFalse(holes.idAt(calls[0]) == holes.idAt(calls[1]))
        }
    }

    /** Fine STRUCT, PATCH_KEY and MODULE entries are recorded by the cells that read them (design §3.5). */
    fun testFineEntriesRecorded() {
        val x = add("x.lua", lua("local t = { a = 1 }", "vim.api.k = 1", "return { t = t }"))
        val y =
            add(
                "y.lua",
                lua("local x = require(\"x\")", "local p = vim.api.k", "return { a = x.t.a, p = p }"),
            )

        runReadAction {
            val names = LuaLinkNames()
            val session = LuaLinkSession(project, names)
            session.export(y.virtualFile)
            val xId = FileBasedIndex.getFileId(x.virtualFile)
            val table = summaryOf(x).tables.single { "a" in it.fields }.local
            val patchKey = names.id("pg:vim|api.k")
            assertTrue("t's table id is not 0", table != 0)
            assertTrue("the patch key's id is not 0", patchKey != 0)
            val reads = session.linkedSccs.flatMap { scc -> scc.reads.values.flatMap { it.toList() } }.toSet()
            assertTrue(LuaLinkKeys.entry(LuaLinkEntryKind.STRUCT_TABLE, xId, table) in reads)
            assertTrue(LuaLinkKeys.entry(LuaLinkEntryKind.PATCH_KEY, xId, patchKey) in reads)
            assertTrue(LuaLinkKeys.entry(LuaLinkEntryKind.MODULE, 0, names.id("x")) in reads)
        }
    }

    /** A file the index does not number has no summary, so neither query has an answer, and neither throws. */
    fun testNonIdFileHasNoAnswer() {
        val light = LightVirtualFile("light.lua", LuaFileType, lua("local x = 1", "return x"))

        inSession { session ->
            assertNull(session.export(light))
            assertNull(session.declaration(light, "local:x#0"))
        }
    }

    /**
     * Phase 1 advisory: the binder's mention cache replays the STRUCT reads of its walk on a hit, so the second
     * call of one generic function, a cell of its own, still records the returned table's STRUCT_TABLE entry.
     */
    fun testMentionCacheReplaysReads() {
        val w =
            add(
                "w.lua",
                lua(
                    "---@generic T",
                    "---@param x T",
                    "---@return T[]",
                    "local function wrap(x) end",
                    "local a = wrap(1)",
                    "local b = wrap(\"s\")",
                    "return { a = a, b = b }",
                ),
            )

        runReadAction {
            val names = LuaLinkNames()
            val session = LuaLinkSession(project, names)
            session.export(w.virtualFile)
            val returned =
                summaryOf(w)
                    .functions
                    .single()
                    .declaredReturns
                    ?.single() as LuaSymType.TableRef
            val wId = FileBasedIndex.getFileId(w.virtualFile)
            val struct = LuaLinkKeys.entry(LuaLinkEntryKind.STRUCT_TABLE, wId, returned.local)
            val scc = session.linkedSccs.single { linked -> linked.cells.any { it.file.fileId == wId } }
            val calls =
                scc.cells.single().cellsOf().filter {
                    it.kind == LuaLinkCellKind.HOLE && it.cells.file.summary.terms[it.index] is LuaSymType.Call
                }
            assertEquals(2, calls.size)
            calls.forEach { call ->
                val reads = scc.reads[LuaLinkCells.keyOf(call, names)]?.toList().orEmpty()
                assertTrue("call hole ${call.index} records the returned table: $reads", struct in reads)
            }
        }
    }

    private fun summaryOf(file: PsiFile): LuaFileSummary = requireNotNull(LuaSummaries.of(file.virtualFile, project))

    /** One summary's hole ids under [names], and the entries whose terms match. */
    private class HoleIds(
        private val summary: LuaFileSummary,
        names: LuaLinkNames,
    ) {
        private val ids = LuaLinkTermText.holeIds(summary, names)

        fun entries(matches: (LuaSymType) -> Boolean): List<Int> =
            summary.terms.indices.filter { matches(summary.terms[it]) }

        fun entry(matches: (LuaSymType) -> Boolean): Int = entries(matches).single()

        fun idAt(entry: Int): Int = ids[entry]
    }
}
