package net.internetisalie.lunar.type.link

import com.intellij.openapi.application.WriteAction
import com.intellij.openapi.application.runReadAction
import com.intellij.openapi.roots.libraries.Library
import com.intellij.openapi.util.SimpleModificationTracker
import com.intellij.openapi.vfs.VirtualFile
import com.intellij.openapi.vfs.VirtualFileManager
import com.intellij.testFramework.IndexingTestUtil
import com.intellij.testFramework.PsiTestUtil
import net.internetisalie.lunar.lang.psi.types.LuaSourceChangeTracker
import net.internetisalie.lunar.lang.psi.types.link.LuaDropCause
import net.internetisalie.lunar.lang.psi.types.link.LuaExportKey
import net.internetisalie.lunar.lang.psi.types.link.LuaLinkCalls
import net.internetisalie.lunar.lang.psi.types.link.LuaLinkCellKind
import net.internetisalie.lunar.lang.psi.types.link.LuaLinkFile
import net.internetisalie.lunar.lang.psi.types.link.LuaLinkKeys
import net.internetisalie.lunar.lang.psi.types.link.LuaRelinkKind
import net.internetisalie.lunar.lang.psi.types.link.LuaSummaries
import net.internetisalie.lunar.lang.psi.types.link.LuaSymType
import net.internetisalie.lunar.settings.LuaProjectSettings

/**
 * TYPE-25-04 Phase 3: change detection, the relink and its drops (design §3.5), each test against a
 * from-scratch session after its edit.
 */
class LuaRelinkTest : LuaRelinkTestCase() {
    private val wrap = arrayOf("---@generic T", "---@param x T", "---@return T[]", "function wrap(x) return { x } end")

    /**
     * The settle's falsifier (implementation plan, Phase 3 and Phase 5 result): relink sweep `-PnoSettle` runs
     * lost the bare `T[]` from `vim.tbl_filter`'s result in differ's `merge/files.lua` after an export edit to
     * `git/init.lua`, which a fresh link keeps beside its instance. This is that case reduced. It goes red with
     * the SCC link's settle off (design §3.3 Settling an SCC), alone or with the relink's step 3; the relink's
     * step 3 off alone keeps it green.
     */
    fun testSettleFalsifier() {
        val git = add("differ/git/init.lua", *settleGit)
        val files =
            listOf(
                git,
                add(
                    "differ/git/rev.lua",
                    "local M = {}",
                    "function M.parse_unmerged(out)",
                    "    return M",
                    "end",
                    "return M",
                ),
                add(
                    "differ/merge/files.lua",
                    "local conflicted = require('differ.git').conflicted(s.root)",
                    "local others = vim.tbl_filter(function(p) end, conflicted)",
                ),
                add(
                    "differ/merge/init.lua",
                    "local merge_files = require('differ.merge.files')",
                    "vim.o.timeoutlen = math.max(saved_timeoutlen, 1000)",
                ),
                add(
                    "vim/_core/shared.lua",
                    "---@generic T",
                    "---@param t table<any, T>",
                    "---@return T[]",
                    "function vim.tbl_filter(fn, t)",
                    "end",
                ),
                add(
                    "vim/glob.lua",
                    "local re = vim.re",
                    "--- @type table<any,any>",
                    "local seg_grammar = { 's' }",
                    "seg_grammar.s = seg_grammar.s * t.e",
                ),
            )
        queryEveryExportAndGlobal(files)

        refreshEdit(git, lua(*settleGit.dropLast(1).toTypedArray(), "M.__t23 = 0", "return M"))

        assertEquals(LuaRelinkKind.RELINKED, lastReport().outcome)
        assertMatchesScratch(*files.toTypedArray())
    }

    private val settleGit =
        arrayOf(
            "local rev = require('differ.git.rev')",
            "local M = {}",
            "function M.notify_conflicts(root, paths, rerouted)",
            "    if #paths == 0 then",
            "    end",
            "end",
            "function M.conflicted(root)",
            "    return out and rev.parse_unmerged(out) or {}",
            "end",
            "local function footer_label(args, reads)",
            "    return (status:gsub('# branch', function(key)",
            "        if key ~= 'oid' then",
            "        end",
            "    end))",
            "end",
            "panel = Panel.new({",
            "    on_select = function(entry)",
            "        if panel and panel:is_alive() then",
            "        end",
            "    end,",
            "}):open()",
            "return M",
        )

    private fun queryEveryExportAndGlobal(files: List<VirtualFile>) {
        runReadAction {
            files.forEach { service.export(it) }
            files
                .flatMap {
                    LuaSummaries
                        .of(it, project)
                        ?.globals
                        ?.keys
                        .orEmpty()
                }.toSortedSet()
                .forEach { service.global(it) }
        }
    }

    fun testCycleClosingRead() {
        val x = add("x.lua", "local p = 1", "local q = p", "return { p = p, q = q }")
        exportOf(x)

        refreshEdit(x, lua("local p = \"s\"", "local q = p", "p = q", "return { p = p, q = q }"))

        val export = runReadAction { service.export(x) }
        assertEquals(listOf("{string}", "{string}"), listOf(memberOf(export, "p"), memberOf(export, "q")))
        assertMatchesScratch(x)
    }

    fun testSeed123() {
        val dir = "s123"
        val m1 = add("$dir/m1.lua", "g5 = g3", "return { k = 1 }")
        val m2 = add("$dir/m2.lua", "g5 = 1", "return { k = 1 }")
        val m3 =
            add(
                "$dir/m3.lua",
                "local m1 = require('$dir.m1')",
                "g2 = m1.j()",
                "local f = 1",
                "g4 = g6",
                "g3 = g4",
                "g6 = g5",
                "return { k = 1 or b }",
            )
        queryAll(listOf(m1, m2, m3), (2..6).map { "g$it" })

        refreshMany(
            mapOf(
                m2 to lua("g5 = g4", "return { k = 1 }"),
                m3 to
                    lua(
                        "local m1 = require('$dir.m1')",
                        "g2 = true",
                        "local f = 1 or g3.f",
                        "g4 = g6",
                        "g3 = f",
                        "g6 = g5",
                        "return { k = \"x;y\" }",
                    ),
            ),
        )

        assertMatchesScratch(m1, m2, m3)
    }

    fun testSeed282() {
        val dir = "s282"
        val m1 = add("$dir/m1.lua", "local m2 = require('$dir.m2')", "c, a = e, m2.k()", "return { k = 1 }")
        val m2 = add("$dir/m2.lua", "return { k = e }")
        queryAll(listOf(m1, m2), listOf("a", "c", "e"))

        refreshEdit(m2, lua("return { k = a.f }"))

        assertMatchesScratch(m1, m2)
    }

    fun testCrossFileCycleClosed() {
        val a = add("a.lua", "A = B", "C = 1")
        val b = add("b.lua", "B = C")
        listOf("A", "B", "C").forEach { globalOf(it) }

        refreshEdit(a, lua("A = B", "C = B"))

        assertEquals(listOf("{}", "{}", "{}"), listOf("C", "B", "A").map { globalOf(it) })
        assertMatchesScratch(a, b)
    }

    fun testHoleKeySurvivesEdit() {
        val x = add("x.lua", "local function q() return d end", "a.f = q()", "b = 1", "g2.h = b", "return { k = 1 }")
        exportOf(x)

        refreshEdit(x, lua("local function q() return b end", "a.f = q()", "b = 1", "g2.h = b", "return { k = 1 }"))

        val patch = LuaLinkKeys.cell(LuaLinkCellKind.PATCH, idOf(x), 0)
        assertEquals("{number}", rendering(service.cellValues()[patch]))
        assertMatchesScratch(x)
    }

    fun testJoinCycleMatchesScratch() {
        val m1 = add("j1882/m1.lua", "c = 1", "return { k = 1 }")
        val m2 = add("j1882/m2.lua", "g1 = d", "g1 = 1", "return { j = 1 }")
        val m3 = add("j1882/m3.lua", "g1 = b", "return { k = 1 }")
        queryAll(listOf(m1, m2, m3), listOf("b", "c", "d", "g1"))

        refreshMany(mapOf(m1 to lua("c = g1", "return { k = 1 }"), m2 to lua("g1 = c", "g1 = 1", "return { j = 1 }")))

        assertEquals("{number}", globalOf("c"))
        val cell =
            LuaLinkKeys.cell(
                LuaLinkCellKind.GLOBAL,
                idOf(m1),
                runReadAction { scratch().recorder.names.id("c") },
            )
        assertEquals("{number|?global-external}", rendering(service.cellValues()[cell]))
        assertMatchesScratch(m1, m2, m3)
    }

    fun testGainedSummaryRemovesModulesEntry() {
        val (d, x, y) = hiddenModule()

        refreshEdit(x, lua("return 1"))
        LuaSummaries.hiddenForTest = null
        touch(d)

        assertEquals("{number}", exportOf(y))
        assertMatchesScratch(y)
    }

    fun testStructureMoveThenGain() {
        val (d, x, y) = hiddenModule()
        refreshEdit(x, lua("return 1"))

        add("z.lua", "local _ = 0")
        refreshNow()
        assertFalse(idOf(d) in service.lookups().noSummary)
        assertEquals(-1, service.lookups().module("d")?.fileId)
        LuaSummaries.hiddenForTest = null
        touch(d)

        assertEquals("{number}", exportOf(y))
        assertMatchesScratch(y)
    }

    fun testNewWantMeetsGainedModule() {
        val x = add("x.lua", "return 1")
        val d = add("d.lua", "return 1")
        LuaSummaries.hiddenForTest = { it == d.url }
        exportOf(x)
        assertEquals(-1, runReadAction { service.module("d") })
        assertEquals(-1, service.lookups().module("d")?.fileId)

        LuaSummaries.hiddenForTest = null
        refreshMany(mapOf(x to lua("return require(\"d\")"), d to textOf(d) + " "))

        assertEquals(LuaRelinkKind.REBUILT, lastReport().outcome)
        assertEquals(LuaDropCause.OWNER_OUTSIDE, lastReport().drop)
        assertMatchesScratch(x)
    }

    fun testChangedFileLeavesNoSummary() {
        val d = add("d.lua", "return 1")
        LuaSummaries.hiddenForTest = { it == d.url }
        assertEquals("null", exportOf(d))
        assertTrue(idOf(d) in service.lookups().noSummary)

        LuaSummaries.hiddenForTest = null
        touch(d)

        assertEquals("{number}", exportOf(d))
        assertMatchesScratch(d)
    }

    fun testStructureMoveEmptiesNoSummary() {
        val d = add("nosummary/d.txt", "return 1")
        assertEquals("null", exportOf(d))
        assertTrue(idOf(d) in service.lookups().noSummary)

        rename(d, "d.lua")
        assertNull(LuaSourceChangeTracker.getInstance(project).counts()[d.url])
        refreshNow()

        assertEquals("{number}", exportOf(d))
        assertMatchesScratch(d)
    }

    fun testRenameGainsSummary() {
        val d = add("gains/d.txt", "return 1")
        assertEquals("null", exportOf(d))
        val tracker = runReadAction { service.readTracker(setOf(LuaExportKey.Module(idOf(d))), service.refresh()) }
        assertTrue(tracker.modificationCount >= 0)

        rename(d, "d.lua")
        assertNull(LuaSourceChangeTracker.getInstance(project).counts()[d.url])
        refreshNow()

        assertEquals(-1L, tracker.modificationCount)
        assertEquals("{number}", exportOf(d))
        assertMatchesScratch(d)
    }

    fun testLookupsCarryForward() {
        val a = add("a.lua", "g = 1")
        val b = add("b.lua", "h = 1")
        val u = add("u.lua", "return { g = g, h = h }")
        exportOf(u)
        val before = requireNotNull(service.lookups().owners("g:h"))

        refreshEdit(a, lua("local _ = 1"))

        assertEquals(emptyList<Int>(), requireNotNull(service.lookups().owners("g:g")).ids.toList())
        assertSame(before, service.lookups().owners("g:h"))
        assertMatchesScratch(u, a, b)
    }

    fun testPatchKeySeedsOnlyItsReaders() {
        val v = add("v.lua", "vim.api.a = 1", "vim.fn.b = 2", "return 1")
        val r1 = add("r1.lua", "return vim.api.a")
        val r2 = add("r2.lua", "return vim.fn.b")
        exportOf(r1)
        exportOf(r2)

        refreshEdit(v, lua("vim.api.a = 1", "vim.fn.b = \"s\"", "return 1"))

        val closure = lastReport().closure.toList()
        assertTrue(closure.toString(), LuaLinkKeys.cell(LuaLinkCellKind.EXPORT, idOf(r2), 0) in closure)
        assertFalse(closure.toString(), LuaLinkKeys.cell(LuaLinkCellKind.EXPORT, idOf(r1), 0) in closure)
        assertMatchesScratch(r1, r2, v)
    }

    fun testStructItemSeedsOnlyItsReaders() {
        val x = add("x.lua", "local t = { a = 1 }", "local u = { b = 2 }", "return { t = t, u = u }")
        val y = add("y.lua", "local x = require(\"x\")", "return { a = x.t.a, b = x.u.b }")
        exportOf(y)

        refreshEdit(x, lua("local t = { a = 1 }", "local u = { b = \"s\" }", "return { t = t, u = u }"))

        val closure = lastReport().closure.toList()
        assertTrue(closure.toString(), fieldHole(y, "u", "b") in closure)
        assertFalse(closure.toString(), fieldHole(y, "t", "a") in closure)
        assertMatchesScratch(y, x)
    }

    fun testDeclarationValueEdit() {
        val d = add("d.lua", "local t = {}", "t.a = 1", "return 1")
        val path = "field:t.a#0"
        runReadAction { service.declaration(d, path) }
        val tracker =
            runReadAction { service.readTracker(setOf(LuaExportKey.Declaration(idOf(d), path)), service.refresh()) }

        refreshEdit(d, lua("local t = {}", "t.a = \"s\"", "return 1"))

        assertEquals(-1L, tracker.modificationCount)
        assertEquals("{string}", rendering(runReadAction { service.declaration(d, path) }))
        assertMatchesScratch(d)
    }

    fun testDeclarationRebound() {
        val d = add("d.lua", "local a = 1", "local b = 2", "local t = {}", "t.c = a", "return { x = a, y = b }")
        val path = "field:t.c#0"
        val key = LuaExportKey.Declaration(idOf(d), path)
        runReadAction { service.declaration(d, path) }
        assertEquals("VarRef(0)", declaredTerm(d, path))

        refreshEdit(d, lua("local a = 1", "local b = 2", "local t = {}", "t.c = a", "return { x = b, y = a }"))
        assertEquals("VarRef(1)", declaredTerm(d, path))
        val generation =
            refreshEdit(d, lua("local a = \"s\"", "local b = 2", "local t = {}", "t.c = a", "return { x = b, y = a }"))

        assertEquals("{string}", rendering(runReadAction { service.declaration(d, path) }))
        val watch = requireNotNull(service.watches()[key])
        assertEquals(generation, watch.bumpedAt)
        assertTrue(watch.digest.contentEquals(runReadAction { service.freshDigest(key) }))
        assertMatchesScratch(d)
    }

    fun testDeclarationAdded() {
        val d = add("d.lua", "local a = 1", "return 1")
        val path = "local:c#0"
        assertNull(runReadAction { service.declaration(d, path) })
        val tracker =
            runReadAction { service.readTracker(setOf(LuaExportKey.Declaration(idOf(d), path)), service.refresh()) }

        refreshEdit(d, lua("local a = 1", "local c = true", "return 1"))

        assertEquals(-1L, tracker.modificationCount)
        assertEquals("{boolean}", rendering(runReadAction { service.declaration(d, path) }))
        assertMatchesScratch(d)
    }

    fun testDeclarationAddedInState() {
        val d = add("d.lua", "local a = 1", "return 1")
        exportOf(d)
        assertTrue(idOf(d) in service.linkedFileIds().toList())
        val path = "local:c#0"
        assertNull(runReadAction { service.declaration(d, path) })
        val tracker =
            runReadAction { service.readTracker(setOf(LuaExportKey.Declaration(idOf(d), path)), service.refresh()) }
        assertTrue(tracker.modificationCount >= 0)

        refreshEdit(d, lua("local a = 1", "local c = true", "return 1"))

        assertEquals(-1L, tracker.modificationCount)
        assertEquals("{boolean}", rendering(runReadAction { service.declaration(d, path) }))
        assertMatchesScratch(d)
    }

    fun testBinderParameterEntry() {
        val s = add("s.lua", "---@generic T", "---@param o { item: T }", "---@return T", "function item(o) end")
        val h = add("h.lua", "return item({ item = true, other = 1 })")
        exportOf(h)

        refreshEdit(s, lua("---@generic T", "---@param o { other: T }", "---@return T", "function item(o) end"))

        assertEquals("{number}", exportOf(h))
        assertMatchesScratch(h, s)
    }

    fun testBinderFunctionEntry() {
        val s = add("s.lua", "---@generic T", "---@param f fun(): T", "---@return T", "function run(f) end")
        val h = add("h.lua", "return run(function() return 1 end)")
        exportOf(h)

        refreshEdit(s, lua("---@generic T", "---@param f fun(): string, T", "---@return T", "function run(f) end"))

        assertEquals("{}", exportOf(h))
        assertMatchesScratch(h, s)
    }

    fun testModuleMemoReplayed() {
        add("src/d.lua", "return 1")
        val e = add("src/a/e.lua", "return \"s\"")
        val w = add("src/w.lua", "return require(\"a.e\")")
        val x = add("src/x.lua", "return require(\"d\")")
        exportOf(w)
        assertEquals("{number}", exportOf(x))

        rename(e, "d.lua")
        refreshNow()

        assertEquals(LuaRelinkKind.RELINKED, lastReport().outcome)
        assertEquals("{string}", exportOf(x))
        assertEquals("{?require-external}", exportOf(w))
        assertMatchesScratch(x, w)
    }

    fun testContentMoveDrops() {
        val zlib = WriteAction.computeAndWait<VirtualFile, Throwable> { tempRoot().createChildDirectory(this, "zlib") }
        val library = PsiTestUtil.addProjectLibrary(module, "zlib", listOf(zlib), listOf(zlib))
        try {
            contentMove(zlib)
        } finally {
            removeZlib(library, zlib)
        }
    }

    private fun contentMove(zlib: VirtualFile) {
        val a = add("a.lua", "return g")
        add("b.lua", "g = \"s\"")
        val c = add("c.lua", "g = 1")
        assertEquals("{number|string}", exportOf(a))

        WriteAction.runAndWait<Throwable> { c.move(this, zlib) }
        refreshNow()

        assertEquals(LuaRelinkKind.REBUILT, lastReport().outcome)
        assertEquals(LuaDropCause.CONTENT_ROOTS, lastReport().drop)
        assertEquals("{string}", exportOf(a))
        assertMatchesScratch(a)
    }

    private fun removeZlib(
        library: Library,
        zlib: VirtualFile,
    ) {
        PsiTestUtil.removeLibrary(module, library)
        WriteAction.runAndWait<Throwable> { zlib.delete(this) }
        IndexingTestUtil.waitUntilIndexesAreReady(project)
    }

    private fun tempRoot(): VirtualFile = requireNotNull(VirtualFileManager.getInstance().findFileByUrl("temp:///"))

    fun testSummaryLost() {
        val d = add("d.lua", "return 1")
        val c = add("c.lua", "return require(\"d\")")
        assertEquals("{number}", exportOf(c))

        LuaSummaries.hiddenForTest = { it == d.url }
        touch(d)
        assertEquals(LuaRelinkKind.RELINKED, lastReport().outcome)
        assertEquals("{?require-external}", exportOf(c))
        assertMatchesScratch(c)

        LuaSummaries.hiddenForTest = null
        touch(d)
        assertEquals(LuaRelinkKind.REBUILT, lastReport().outcome)
        assertEquals(LuaDropCause.OWNER_OUTSIDE, lastReport().drop)
        assertEquals("{number}", exportOf(c))
        assertMatchesScratch(c)
    }

    fun testSummaryMovesModule() {
        val first = add("src/a/d.lua", "return \"s\"")
        val later = add("src/d.lua", "return 1")
        val x = add("src/x.lua", "return require(\"d\")")
        assertEquals("{string}", exportOf(x))
        assertFalse(idOf(later) in service.linkedFileIds().toList())

        LuaSummaries.hiddenForTest = { it == first.url }
        touch(first)

        assertEquals(LuaRelinkKind.REBUILT, lastReport().outcome)
        assertEquals(LuaDropCause.OWNER_OUTSIDE, lastReport().drop)
        assertEquals("{number}", exportOf(x))
        assertMatchesScratch(x)
    }

    fun testLinkInputsDrop() {
        val (c, d) = addCaseFive()
        exportOf(c)
        exportOf(d)

        (LuaProjectSettings.getInstance(project).state.targetModificationTracker as SimpleModificationTracker)
            .incModificationCount()
        refreshNow()

        assertEquals(LuaRelinkKind.REBUILT, lastReport().outcome)
        assertEquals(LuaDropCause.INPUTS, lastReport().drop)
        assertEquals(emptyList<Int>(), service.linkedFileIds().toList())
        assertMatchesScratch(c, d)
    }

    fun testCombinationCapDrops() {
        LuaLinkCalls.combinationCap = 2
        add("wrap.lua", *wrap)
        val h = add("h.lua", "local v = 1", "return { w = wrap(v) }")
        exportOf(h)

        refreshEdit(h, lua("local v = 1", "v = \"s\"", "v = true", "return { w = wrap(v) }"))

        assertEquals(LuaRelinkKind.REBUILT, lastReport().outcome)
        assertEquals(LuaDropCause.COMBINATION_CAP, lastReport().drop)
        assertMatchesScratch(h)
    }

    fun testUnqueriedFileGainsOwner() {
        val y = add("y.lua", "n = 1")
        val h = add("h.lua", "local _ = 0")
        globalOf("n")
        val tracker = runReadAction { service.readTracker(setOf(LuaExportKey.Global("n")), service.refresh()) }

        refreshEdit(h, lua("n = \"s\""))

        assertEquals(LuaRelinkKind.NONE, lastReport().outcome)
        assertEquals(-1L, tracker.modificationCount)
        assertEquals("{number|string}", globalOf("n"))
        assertMatchesScratch(y, h)
    }

    fun testBumpDuringBuild() {
        val (_, d) = addCaseFive()
        val path = "local:helper#0"
        val key = setOf(LuaExportKey.Declaration(idOf(d), path))
        runReadAction { service.declaration(d, path) }
        val generation = runReadAction { service.refresh() }

        val next = refreshEdit(d, textOf(d).replace("return 1", "return \"x\""))

        assertEquals(-1L, service.readTracker(key, generation).modificationCount)
        val current = service.readTracker(key, next)
        assertEquals(current.modificationCount, current.modificationCount)
        assertTrue(current.modificationCount >= 0)
        assertMatchesScratch(d)
    }

    /**
     * BUG-147: an edit that only makes a parameter optional moves the export's watch. Its STRUCT_FUNCTION rendering
     * carries the `?`, so the entry is dirty and the watch is answered again.
     */
    fun testOptionalParameterEditMovesTheWatch() {
        assertStructEditMovesTheExport(
            lua("local M = {}", "---@param x number", "function M.f(x) end", "return M"),
            lua("local M = {}", "---@param x? number", "function M.f(x) end", "return M"),
        )
    }

    /** BUG-147: an `---@overload` added to a `---@param`-tagged function changes only its `paramTagged`. */
    fun testParamTaggedEditMovesTheWatch() {
        assertStructEditMovesTheExport(
            lua("local M = {}", "---@param x number", "function M.f(x) end", "return M"),
            lua("local M = {}", "---@param x number", "---@overload fun()", "function M.f(x) end", "return M"),
        )
    }

    /** BUG-147: a `---@type` added to a field write changes only the table's declared fields. */
    fun testDeclaredFieldEditMovesTheWatch() {
        assertStructEditMovesTheExport(
            lua("local M = {}", "M.x = 1", "return M"),
            lua("local M = {}", "---@type number", "M.x = 1", "return M"),
        )
    }

    /** [before] linked and its export watched; after the edit to [after], the export's read tracker is stale. */
    private fun assertStructEditMovesTheExport(
        before: String,
        after: String,
    ) {
        val d = add("d.lua", before)
        val key = setOf(LuaExportKey.Module(idOf(d)))
        val rendered = exportOf(d)
        val tracker = runReadAction { service.readTracker(key, service.refresh()) }
        assertTrue(tracker.modificationCount >= 0)

        refreshEdit(d, after)

        assertEquals(-1L, tracker.modificationCount)
        assertFalse("the edit must change the export: $rendered", rendered == exportOf(d))
        assertMatchesScratch(d)
    }

    /** `d.lua` hidden by the seam; `x.lua` and `y.lua` each `require("d")`; `export(x.lua)` queried. */
    private fun hiddenModule(): Triple<VirtualFile, VirtualFile, VirtualFile> {
        val d = add("d.lua", "return 1")
        val x = add("x.lua", "return require(\"d\")")
        val y = add("y.lua", "return require(\"d\")")
        LuaSummaries.hiddenForTest = { it == d.url }
        assertEquals("{?require-external}", exportOf(x))
        assertEquals(-1, service.lookups().module("d")?.fileId)
        return Triple(d, x, y)
    }

    private fun addCaseFive(): Pair<VirtualFile, VirtualFile> =
        add("c.lua", "local d = require(\"d\"); local n = d.name") to
            add("d.lua", "local function helper() return 1 end; return { name = \"s\" }")

    private fun queryAll(
        files: List<VirtualFile>,
        globals: List<String>,
    ) {
        files.forEach { exportOf(it) }
        globals.forEach { globalOf(it) }
    }

    private fun declaredTerm(
        file: VirtualFile,
        path: String,
    ): String =
        runReadAction {
            LuaSymRender.render(requireNotNull(LuaSummaries.of(file, project)?.declarations?.get(path)))
        }

    /** The HOLE key of `x.<table>.<field>` in [file]'s summary, under the service's names. */
    private fun fieldHole(
        file: VirtualFile,
        table: String,
        field: String,
    ): Long =
        runReadAction {
            val summary = requireNotNull(LuaSummaries.of(file, project))
            val entry =
                summary.terms.indexOfFirst { term ->
                    term is LuaSymType.Field && term.name == field && (term.base as? LuaSymType.Field)?.name == table
                }
            val names = service.freshSession().recorder.names
            val id = LuaLinkFile(idOf(file), file.url, summary).holeIds(names)[entry]
            LuaLinkKeys.cell(LuaLinkCellKind.HOLE, idOf(file), id)
        }
}
