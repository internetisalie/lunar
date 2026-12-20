package net.internetisalie.lunar.type.link

import com.intellij.openapi.application.runReadAction
import com.intellij.psi.PsiFile
import com.intellij.testFramework.fixtures.BasePlatformTestCase
import com.intellij.util.indexing.FileBasedIndex
import net.internetisalie.lunar.lang.psi.types.link.LuaLinkFiles
import net.internetisalie.lunar.lang.psi.types.link.LuaLinkGraph
import net.internetisalie.lunar.lang.psi.types.link.LuaLinkWants
import net.internetisalie.lunar.lang.psi.types.link.LuaSummaries

/** TYPE-25-02 phase 1: wants, the closure and its SCCs (design §3.4). */
class LuaLinkGraphTest : BasePlatformTestCase() {
    private fun add(
        path: String,
        text: String,
    ): PsiFile = myFixture.addFileToProject(path, text)

    private fun idOf(file: PsiFile): Int = FileBasedIndex.getFileId(file.virtualFile)

    private fun graphOf(file: PsiFile): LuaLinkGraph =
        runReadAction {
            LuaLinkGraph.of(file.virtualFile, LuaLinkFiles(project))
        }

    fun testWantsOfRequireGlobalClassAndString() {
        val file =
            add("w.lua", "local m = require(\"m\")\n---@type Box\nlocal b = m\nreturn { x = Foo.x, y = f(\"Name\") }\n")

        val wants = runReadAction { LuaLinkWants.of(requireNotNull(LuaSummaries.of(file.virtualFile, project))) }

        assertEquals(sortedSetOf("m"), wants.modules)
        assertEquals(
            sortedSetOf(
                "c:Box",
                "c:Name",
                "c:string",
                "g:Foo",
                "g:f",
                "p:m",
                "pc:Box",
                "pg:Box",
                "pg:Foo",
                "pg:Name",
                "pg:f",
                "pf:x",
            ),
            wants.keys,
        )
    }

    fun testCycleIsOneSccListedByUrl() {
        val a = add("a.lua", "local b = require(\"b\")\nlocal M = { name = \"a\" }\nM.other = b.name\nreturn M\n")
        val b = add("b.lua", "local a = require(\"a\")\nlocal M = { name = \"b\" }\nM.other = a.name\nreturn M\n")

        val fromA = graphOf(a)
        val fromB = graphOf(b)

        assertEquals(listOf(idOf(a), idOf(b)), fromA.sccs.last().toList())
        assertEquals(listOf(idOf(a), idOf(b)), fromB.sccs.last().toList())
        assertEquals(fromA.sccOf(idOf(a)), fromA.sccOf(idOf(b)))
        assertEquals(fromA.sccs.map { it.toList() }, fromB.sccs.map { it.toList() })
    }

    fun testDependenciesComeFirst() {
        val c = add("c.lua", "local d = require(\"d\"); local n = d.name\n")
        val d = add("d.lua", "local function helper() return 1 end; return { name = \"s\" }\n")

        val graph = graphOf(c)

        assertTrue(graph.sccOf(idOf(d)) in 0 until graph.sccOf(idOf(c)))
        assertEquals(listOf(idOf(c)), graph.sccs.last().toList())
        assertTrue(graph.sccOf(idOf(c)) in graph.dependents(graph.sccOf(idOf(d))).toList())
    }

    fun testStringClassOwnersAreInEveryClosure() {
        val lone = add("lone.lua", "local x = 1\n")

        val graph = graphOf(lone)
        val stringOwners = runReadAction { LuaSummaries.owners("c:string", project) }

        assertTrue(stringOwners.isNotEmpty())
        stringOwners.forEach { assertTrue(it.url, graph.sccOf(FileBasedIndex.getFileId(it)) >= 0) }
        assertEquals(-1, graph.sccOf(Int.MAX_VALUE))
    }

    private fun wantsOf(file: PsiFile): Set<String> =
        runReadAction { LuaLinkWants.of(requireNotNull(LuaSummaries.of(file.virtualFile, project))).keys }

    /** BUG-164: a file that declares `@class Box` on its own table does not want the functions patched onto `Box`. */
    fun testADeclaringSummaryDoesNotWantItsClassFunctions() {
        val wants = wantsOf(add("box.lua", "---@class Box\nlocal Box = {}\nreturn Box\n"))

        assertTrue(wants.toString(), "c:Box" in wants && "pc:Box" in wants)
        assertFalse(wants.toString(), "pg:Box" in wants)
    }

    /** BUG-164: a member read wants the functions declared under that member name, and no longer all of `string`'s. */
    fun testAMemberReadWantsTheFunctionsOfThatName() {
        val wants = wantsOf(add("reader.lua", "local s = \"a,b\"\nreturn s:split(\",\")\n"))

        assertTrue(wants.toString(), "pf:split" in wants)
        assertFalse(wants.toString(), "pg:string" in wants)
    }

    /**
     * BUG-164: a file patching `function Lib.extra()` that requires a module which requires the library declaring
     * `@class Lib` is not in one SCC with the library: the library is a sink again.
     */
    fun testALibraryIsNotInTheSccOfAFileThatPatchesIt() {
        val lib = add("lib.lua", "---@class Lib\nLib = {}\nreturn Lib\n")
        add("q.lua", "local lib = require(\"lib\")\nreturn lib\n")
        val patcher = add("patcher.lua", "local q = require(\"q\")\nfunction Lib.extra() return q end\n")

        val graph = graphOf(patcher)

        assertTrue(graph.sccOf(idOf(lib)) >= 0)
        assertFalse(graph.sccOf(idOf(lib)) == graph.sccOf(idOf(patcher)))
    }

    fun testNoSummaryIsAnEmptyGraph() {
        val text = add("n.txt", "x")

        assertTrue(graphOf(text).sccs.isEmpty())
    }
}
