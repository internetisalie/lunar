package net.internetisalie.lunar.type.link

import com.intellij.openapi.vfs.VirtualFile
import net.internetisalie.lunar.lang.psi.types.link.LuaLinkCellKind
import net.internetisalie.lunar.lang.psi.types.link.LuaLinkKeys
import net.internetisalie.lunar.lang.psi.types.link.LuaLinkRanking
import net.internetisalie.lunar.lang.psi.types.link.LuaRelinkKind

/**
 * Design §3.5 Ranks: a relink orders its closure by ranks computed over the closure alone, a Tarjan over the
 * closure cells and the reads between them, roots and neighbours in key order. Each assignment `X = e` is a
 * VAR cell, in source order, that reads the VAR cells of the globals `e` names.
 */
class LuaRelinkRanksTest : LuaRelinkTestCase() {
    fun testRelinkRanksAreTheClosureTarjan() {
        val g = add("g.lua", "A = B", "B = C", "C = 1", "return {}")
        listOf("A", "B", "C").forEach { globalOf(it) }

        refreshEdit(g, lua("A = B", "B = C", "C = \"s\"", "return {}"))

        val report = lastReport()
        assertEquals(LuaRelinkKind.RELINKED, report.outcome)
        val reads = service.cellReads(idOf(g))
        assertEquals(LuaLinkRanking.of(report.closure.toList(), { reads[it] }, service.keyOrder()).rank, report.ranks)
        val (a, b, c) = (0..2).map { report.ranks.getValue(varKey(g, it)) }
        assertTrue("C's assignment ranks before B's, B's before A's: $c $b $a", c < b && b < a)
        assertMatchesScratch(g)
    }

    fun testCycleThroughClosureIsOneScc() {
        val g = add("g.lua", "A = B or C", "B = A", "C = 1", "return {}")
        listOf("A", "B", "C").forEach { globalOf(it) }

        refreshEdit(g, lua("A = B or C", "B = A", "C = \"s\"", "return {}"))

        val report = lastReport()
        assertEquals(LuaRelinkKind.RELINKED, report.outcome)
        val (a, b, c) = (0..2).map { report.ranks.getValue(varKey(g, it)) }
        assertEquals("A's and B's assignments are one SCC", a, b)
        assertTrue("C's assignment ranks before the cycle: $c $a", c < a)
        assertMatchesScratch(g)
    }

    private fun varKey(
        file: VirtualFile,
        index: Int,
    ): Long = LuaLinkKeys.cell(LuaLinkCellKind.VAR, idOf(file), index)
}
