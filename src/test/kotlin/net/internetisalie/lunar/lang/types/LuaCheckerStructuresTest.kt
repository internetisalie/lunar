package net.internetisalie.lunar.lang.types

import com.intellij.psi.PsiElement
import com.intellij.psi.util.PsiTreeUtil
import com.intellij.testFramework.fixtures.BasePlatformTestCase
import net.internetisalie.lunar.lang.psi.types.ElementError
import net.internetisalie.lunar.lang.psi.types.ErrorSeverity
import net.internetisalie.lunar.lang.psi.types.LuaCompatGuard
import net.internetisalie.lunar.lang.psi.types.LuaGraphType
import net.internetisalie.lunar.lang.psi.types.LuaPairScan
import net.internetisalie.lunar.lang.psi.types.LuaTypeGraph
import net.internetisalie.lunar.lang.psi.types.MemberLog
import net.internetisalie.lunar.lang.psi.types.OrderedSet
import net.internetisalie.lunar.lang.psi.types.PairScanMark
import net.internetisalie.lunar.lang.psi.types.TypeNode
import net.internetisalie.lunar.lang.psi.types.VariableElement
import org.junit.Test
import org.junit.runner.RunWith
import org.junit.runners.JUnit4

/**
 * BUG-97 part 4: the checker's bookkeeping structures answer exactly as the ones they replaced, so a
 * file's findings and the order they are admitted in do not move.
 */
@RunWith(JUnit4::class)
class LuaCheckerStructuresTest : BasePlatformTestCase() {
    @Test
    fun anOrderedSetIteratesAsALinkedHashSet() {
        val set = OrderedSet<Int>()
        listOf(3, 1, 3, 2).forEach { set.add(it) }
        assertEquals(listOf(3, 1, 2), set.toList())
        assertEquals(2, set[2])

        val finished = set.iterator()
        repeat(3) { finished.next() }
        set.add(4)
        assertFalse("an entry added after the last was returned is not seen", finished.hasNext())

        val midway = set.iterator()
        midway.next()
        set.add(5)
        assertTrue(midway.hasNext())
        assertThrows(ConcurrentModificationException::class.java) { midway.next() }

        val empty = OrderedSet<Int>().let { it to it.iterator() }
        empty.first.add(1)
        assertFalse("a cursor opened on an empty set stays finished", empty.second.hasNext())
    }

    @Test
    fun aResumedMemberLogListsWhatAFullWalkLists() {
        val elements = leaves(List(8) { "v$it" })
        val graph = LuaTypeGraph()
        val target = graph.variable(elements[0])
        val others = elements.drop(1).map { graph.variable(it) }
        val resumed = MemberLog()
        val walked = mutableListOf<TypeNode>()

        fun compare(step: String) {
            val upSet = target.upSet
            for (node in upSet) {
                val members = if (node is VariableElement) node.clusterMembers() else listOf(node)
                members.filter { member -> walked.none { it === member } }.forEach { walked += it }
            }
            assertEquals(step, walked, resumed.extendedBy(upSet, graph.clusterMerges))
        }

        graph.addEdge(others[0], target)
        graph.addEdge(others[1], target)
        compare("two upstream variables")
        graph.addEdge(others[2], others[0])
        compare("an upstream of an upstream")
        graph.addEdge(others[0], others[2])
        compare("a cycle merged upstream")
        graph.addEdge(others[3], others[2])
        graph.addEdge(others[2], others[3])
        compare("a cluster that gained a member")
        graph.addEdge(target, others[4])
        graph.addEdge(others[4], target)
        graph.addEdge(others[5], others[4])
        compare("the target merged, then an entry appended")
        graph.addEdge(others[6], target)
        compare("an entry appended to the merged set")
    }

    @Test
    fun anErrorIsKeptOnceAtItsFirstReport() {
        val (first, second) = leaves(listOf("a", "b"))
        val graph = LuaTypeGraph()
        val kept = ElementError(first, "m", ErrorSeverity.WARNING)
        graph.addError(kept)
        graph.addError(ElementError(second, "m"))
        graph.addError(ElementError(first, "m", ErrorSeverity.ERROR))
        graph.addError(ElementError(first, "n"))

        assertEquals(
            listOf(kept, ElementError(second, "m"), ElementError(first, "n")),
            graph.errors,
        )
    }

    @Test
    fun theCompatGuardAnswersAsAHashSetOfPairs() {
        val (element) = leaves(listOf("a"))
        val graph = LuaTypeGraph()
        val member = graph.variable(element)
        val table = { LuaGraphType.Table("C", mapOf("x" to member)) }
        val pairs =
            listOf(
                table() to LuaGraphType.String,
                table() to LuaGraphType.String,
                LuaGraphType.Number to table(),
                LuaGraphType.Number to table(),
                table() to LuaGraphType.String,
                LuaGraphType.Array(LuaGraphType.Number) to LuaGraphType.Array(LuaGraphType.Number),
            )
        val guard = LuaCompatGuard()
        val reference = HashSet<Pair<LuaGraphType, LuaGraphType>>()

        pairs.forEach { (value, use) -> assertEquals(reference.add(value to use), guard.enter(value, use)) }
    }

    @Test
    fun aVisitWithNoNewValueStartsAtItsFirstNewUse() {
        assertEquals(0, LuaPairScan.firstUseIndex(null, 4))
        assertEquals(0, LuaPairScan.firstUseIndex(PairScanMark(up = 3, down = 2), 4))
        assertEquals(2, LuaPairScan.firstUseIndex(PairScanMark(up = 4, down = 2), 4))
    }

    private fun leaves(names: List<String>): List<PsiElement> {
        val file = myFixture.configureByText("structures.lua", "local ${names.joinToString(", ")}\n")
        val found = PsiTreeUtil.collectElements(file) { it.firstChild == null && it.text in names }
        return names.map { name -> found.first { it.text == name } }
    }
}
