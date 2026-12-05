package net.internetisalie.lunar.lang.psi.types.link

import com.intellij.openapi.progress.ProgressManager
import com.intellij.openapi.vfs.VirtualFile

/**
 * The part of the file graph reachable from one file (design §3.4): its SCCs, dependencies first, each
 * listing its members' file ids by URL.
 */
class LuaLinkGraph private constructor(
    val sccs: List<IntArray>,
    private val edges: Map<Int, IntArray>,
) {
    private val sccByFile: Map<Int, Int> =
        HashMap<Int, Int>().also { map -> sccs.forEachIndexed { scc, members -> members.forEach { map[it] = scc } } }

    /** The SCC of [fileId], or -1 when the file is outside this graph. */
    fun sccOf(fileId: Int): Int = sccByFile[fileId] ?: -1

    /** The SCCs other than [scc] with an edge into it, ascending. */
    fun dependents(scc: Int): IntArray =
        edges.entries
            .filter { (from, to) -> sccOf(from) != scc && to.any { sccOf(it) == scc } }
            .map { sccOf(it.key) }
            .distinct()
            .sorted()
            .toIntArray()

    companion object {
        /** The closure of [root] over the edges, and its SCCs; empty when [root] has no summary. */
        internal fun of(
            root: VirtualFile,
            files: LuaLinkFiles,
        ): LuaLinkGraph {
            val rootFile = files.summary(root) ?: return LuaLinkGraph(emptyList(), emptyMap())
            val edges = LuaLinkClosure(files).walk(rootFile)
            val urls = edges.keys.associateWith { id -> files.byId(id)?.url.orEmpty() }
            return LuaLinkGraph(LuaLinkTarjan(edges, urls).sccs(), edges)
        }
    }
}

/** The breadth-first closure from one file, with each reached file's edges in URL order. */
private class LuaLinkClosure(
    private val files: LuaLinkFiles,
) {
    fun walk(root: LuaLinkFile): Map<Int, IntArray> {
        val edges = LinkedHashMap<Int, IntArray>()
        val queue = ArrayDeque<LuaLinkFile>()
        edges[root.fileId] = IntArray(0)
        queue += root
        while (queue.isNotEmpty()) {
            ProgressManager.checkCanceled()
            val current = queue.removeFirst()
            val neighbours = neighboursOf(current)
            edges[current.fileId] = neighbours.map { it.fileId }.toIntArray()
            neighbours.filter { it.fileId !in edges }.forEach {
                edges[it.fileId] = IntArray(0)
                queue += it
            }
        }
        return edges
    }

    /** R1's module file for each wanted module and every owner of each wanted key, with a summary. */
    private fun neighboursOf(file: LuaLinkFile): List<LuaLinkFile> {
        val wants = LuaLinkWants.of(file.summary)
        val targets = LinkedHashSet<VirtualFile>()
        wants.modules.forEach { module -> files.module(module)?.let { targets += it } }
        wants.keys.forEach { key -> targets += files.owners(key) }
        return targets.mapNotNull { files.summary(it) }.distinctBy { it.fileId }.sortedBy { it.url }
    }
}

/** Iterative Tarjan over a closure, starting and visiting neighbours in URL order. */
private class LuaLinkTarjan(
    private val edges: Map<Int, IntArray>,
    private val urls: Map<Int, String>,
) {
    private val index = HashMap<Int, Int>()
    private val low = HashMap<Int, Int>()
    private val onStack = HashSet<Int>()
    private val stack = ArrayDeque<Int>()
    private val work = ArrayDeque<Pair<Int, Iterator<Int>>>()
    private val found = mutableListOf<IntArray>()

    fun sccs(): List<IntArray> {
        edges.keys.sortedBy { urls[it] }.forEach { start -> if (start !in index) visitFrom(start) }
        return found
    }

    private fun visitFrom(start: Int) {
        push(start)
        while (work.isNotEmpty()) {
            val (node, next) = work.last()
            if (next.hasNext()) {
                val neighbour = next.next()
                when {
                    neighbour !in index -> push(neighbour)
                    neighbour in onStack -> low[node] = minOf(lowOf(node), indexOf(neighbour))
                }
            } else {
                finish(node)
            }
        }
    }

    private fun push(node: Int) {
        val order = index.size
        index[node] = order
        low[node] = order
        stack.addLast(node)
        onStack += node
        work.addLast(node to (edges[node] ?: IntArray(0)).iterator())
    }

    private fun finish(node: Int) {
        work.removeLast()
        work.lastOrNull()?.let { (parent, _) -> low[parent] = minOf(lowOf(parent), lowOf(node)) }
        if (lowOf(node) != indexOf(node)) return
        val members = mutableListOf<Int>()
        do {
            val member = stack.removeLast()
            onStack -= member
            members += member
        } while (member != node)
        found += members.sortedBy { urls[it] }.toIntArray()
    }

    private fun indexOf(node: Int): Int = index[node] ?: 0

    private fun lowOf(node: Int): Int = low[node] ?: 0
}
