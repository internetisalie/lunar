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
                "pg:string",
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

    fun testNoSummaryIsAnEmptyGraph() {
        val text = add("n.txt", "x")

        assertTrue(graphOf(text).sccs.isEmpty())
    }
}
