package net.internetisalie.lunar.lang.psi.types.link

/**
 * Design §3.5 Ranks: an iterative Tarjan over a relink's closure cells and the reads between them, roots and
 * neighbours in key order; a cell's rank is its SCC's position in completion order, so a reader ranks after
 * what it reads.
 */
internal object LuaLinkRanking {
    fun of(
        closure: Collection<Long>,
        readsOf: (Long) -> LongArray?,
        order: Comparator<Long>,
    ): LuaLinkRanks {
        val cells = closure.sortedWith(order)
        val position = indexed(cells) { it }
        val edges = Array(cells.size) { i -> neighbours(readsOf(cells[i]), position) }
        val sccOf = LuaIntTarjan(edges).sccOf()
        return LuaLinkRanks(indexed(cells) { sccOf[it] })
    }

    /** Each of [cells] mapped to [valueAt] of its position. */
    private fun indexed(
        cells: List<Long>,
        valueAt: (Int) -> Int,
    ): Map<Long, Int> {
        val map = HashMap<Long, Int>(cells.size * 2)
        cells.forEachIndexed { i, key -> map[key] = valueAt(i) }
        return map
    }

    /** The positions of the closure cells [reads] names, ascending, so in key order. */
    private fun neighbours(
        reads: LongArray?,
        position: Map<Long, Int>,
    ): IntArray =
        reads
            .orEmpty()
            .mapNotNull { position[it] }
            .distinct()
            .sorted()
            .toIntArray()

    private fun LongArray?.orEmpty(): List<Long> = this?.asList() ?: emptyList()
}

/** Iterative Tarjan over nodes `0 until edges.size`, started in node order; each node's SCC by completion. */
private class LuaIntTarjan(
    private val edges: Array<IntArray>,
) {
    private val index = IntArray(edges.size) { -1 }
    private val low = IntArray(edges.size)
    private val onStack = BooleanArray(edges.size)
    private val scc = IntArray(edges.size) { -1 }
    private val stack = ArrayDeque<Int>()
    private val work = ArrayDeque<IntArray>()
    private var visited = 0
    private var completed = 0

    fun sccOf(): IntArray {
        edges.indices.forEach { start -> if (index[start] < 0) visitFrom(start) }
        return scc
    }

    /** Each work frame is `[node, next neighbour position]`. */
    private fun visitFrom(start: Int) {
        push(start)
        while (work.isNotEmpty()) {
            val frame = work.last()
            val node = frame[0]
            val next = frame[1]
            if (next < edges[node].size) {
                frame[1] = next + 1
                val neighbour = edges[node][next]
                when {
                    index[neighbour] < 0 -> push(neighbour)
                    onStack[neighbour] -> low[node] = minOf(low[node], index[neighbour])
                }
            } else {
                finish(node)
            }
        }
    }

    private fun push(node: Int) {
        index[node] = visited
        low[node] = visited
        visited++
        stack.addLast(node)
        onStack[node] = true
        work.addLast(intArrayOf(node, 0))
    }

    private fun finish(node: Int) {
        work.removeLast()
        work.lastOrNull()?.let { parent -> low[parent[0]] = minOf(low[parent[0]], low[node]) }
        if (low[node] != index[node]) return
        do {
            val member = stack.removeLast()
            onStack[member] = false
            scc[member] = completed
        } while (member != node)
        completed++
    }
}
