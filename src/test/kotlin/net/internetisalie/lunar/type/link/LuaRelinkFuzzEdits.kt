package net.internetisalie.lunar.type.link

import net.internetisalie.lunar.type.link.LuaFuzzText.GLOBALS
import net.internetisalie.lunar.type.link.LuaFuzzText.KEYS
import net.internetisalie.lunar.type.link.LuaFuzzText.LOCALS

private typealias LuaFuzzProgram = MutableMap<String, MutableList<LuaFuzzStmt>>

/**
 * The relink fuzzer's edit shapes, a port of DR-14's (`fine2/src/Dr13FuzzTest.kt`): a right-hand side replaced,
 * two swapped, several replaced, a statement inserted or deleted, a cycle made or broken, a required file edited,
 * two files edited, and a chain closed. Every draw goes through [gen], in DR-14's order.
 */
internal class LuaFuzzEdits(
    private val gen: LuaFuzzGen,
) {
    fun edit(before: Map<String, List<LuaFuzzStmt>>): Pair<Map<String, List<LuaFuzzStmt>>, String> {
        val p = LinkedHashMap<String, MutableList<LuaFuzzStmt>>()
        before.forEach { (k, v) -> p[k] = v.toMutableList() }
        val files = p.keys.toList()
        val shape =
            when (gen.draw(10)) {
                8, 9 -> closeChain(p)
                0 -> "rhs".also { rhs(p.getValue(gen.choose(files))) }
                1 ->
                    if (swap(
                            p.getValue(gen.choose(files)),
                        )
                    ) {
                        "swap"
                    } else {
                        "rhs".also { rhs(p.getValue(gen.choose(files))) }
                    }
                2 -> "multi".also { multi(p.getValue(gen.choose(files))) }
                3 -> "insert".also { insert(p.getValue(gen.choose(files))) }
                4 ->
                    if (delete(
                            p.getValue(gen.choose(files)),
                        )
                    ) {
                        "delete"
                    } else {
                        "rhs".also { rhs(p.getValue(gen.choose(files))) }
                    }
                5 -> cycle(p)
                6 -> required(p)
                else -> twoFiles(p)
            }
        return p to shape
    }

    private fun multi(st: MutableList<LuaFuzzStmt>) = repeat(2 + gen.draw(3)) { rhs(st) }

    private fun slots(stmts: List<LuaFuzzStmt>): List<Pair<Int, Int>> =
        stmts.indices.flatMap { i ->
            stmts[i].exprs.indices.map {
                i to
                    it
            }
        }

    private fun setExpr(
        stmts: MutableList<LuaFuzzStmt>,
        at: Pair<Int, Int>,
        e: LuaFuzzExpr,
    ) {
        val s = stmts[at.first]
        stmts[at.first] = s.copy(exprs = s.exprs.toMutableList().also { it[at.second] = e })
    }

    private fun rhs(stmts: MutableList<LuaFuzzStmt>) {
        val sl = slots(stmts)
        if (sl.isEmpty()) return
        val at = gen.choose(sl)
        setExpr(stmts, at, gen.expr(gen.ctxOf(stmts)))
    }

    private fun swap(stmts: MutableList<LuaFuzzStmt>): Boolean {
        val sl = slots(stmts)
        if (sl.size < 2) return false
        val a = gen.choose(sl)
        val others = sl.filter { it.first != a.first }
        if (others.isEmpty()) return false
        val b = gen.choose(others)
        val ea = stmts[a.first].exprs[a.second]
        val eb = stmts[b.first].exprs[b.second]
        setExpr(stmts, a, eb)
        setExpr(stmts, b, ea)
        return true
    }

    private fun insert(stmts: MutableList<LuaFuzzStmt>) {
        val lo = LuaFuzzGen.bodyStart(stmts)
        val hi = stmts.size - 1
        stmts.add(lo + gen.draw(maxOf(1, hi - lo + 1)), gen.stmt(gen.ctxOf(stmts)))
    }

    private fun delete(stmts: MutableList<LuaFuzzStmt>): Boolean {
        val cand = stmts.indices.filter { stmts[it].kind != LuaFuzzKind.RETURN }
        if (cand.isEmpty()) return false
        stmts.removeAt(gen.choose(cand))
        return true
    }

    private fun writers(stmts: List<LuaFuzzStmt>): List<Int> =
        stmts.indices.filter { stmts[it].kind == LuaFuzzKind.LOCAL || stmts[it].kind == LuaFuzzKind.ASSIGN }

    /** Close a chain: a writer of X reads a name downstream of X (reachable through `Y = X` links). */
    private fun closeChain(p: LuaFuzzProgram): String {
        val writers = p.flatMap { (f, st) -> writers(st).map { f to it } }
        val cands = writers.mapNotNull { (f, i) -> downstream(p, f, i)?.let { Triple(f, i, it) } }
        if (cands.isEmpty()) return "rhs".also { rhs(p.getValue(gen.choose(p.keys.toList()))) }
        val (f, i, down) = gen.choose(cands)
        val st = p.getValue(f)
        val z = LuaFuzzExpr.Name(gen.choose(down))
        st[i] = st[i].copy(exprs = listOf(if (gen.coin()) z else LuaFuzzExpr.Or(st[i].exprs[0], z)))
        return "chain-close"
    }

    /** The names downstream of the name statement [i] of [f] writes, sorted, when there are at least two. */
    private fun downstream(
        p: LuaFuzzProgram,
        f: String,
        i: Int,
    ): List<String>? {
        val readsOf = HashMap<String, MutableSet<String>>()
        p.values.flatten().filter { writers(listOf(it)).isNotEmpty() && it.exprs[0] is LuaFuzzExpr.Name }.forEach {
            readsOf.getOrPut((it.exprs[0] as LuaFuzzExpr.Name).name) { HashSet() } += it.names[0]
        }
        val x = p.getValue(f)[i].names[0]
        val down = HashSet<String>()
        val stack = ArrayDeque(listOf(x))
        while (stack.isNotEmpty()) readsOf[stack.removeLast()]?.forEach { if (down.add(it)) stack.addLast(it) }
        down.remove(x)
        return if (down.size >= 2) down.toList().sorted() else null
    }

    /** Create a cycle (in a file, across files through exports, or through globals) or break one. */
    private fun cycle(p: LuaFuzzProgram): String {
        val files = p.keys.toList()
        if (gen.draw(3) == 0 && cycleBreak(p.getValue(gen.choose(files)))) return "cycle-break"
        val v = gen.draw(3)
        if (v == 1 && files.size >= 2) return cycleFiles(p)
        if (v == 2 && files.size >= 2) return cycleGlobals(p)
        val st = p.getValue(gen.choose(files))
        return if (cycleLocal(st)) "cycle-local" else cycleInsert(st)
    }

    private fun cycleBreak(st: MutableList<LuaFuzzStmt>): Boolean {
        val cand = st.indices.filter { i -> st[i].exprs.any { LuaFuzzText.reads(it) } }
        if (cand.isEmpty()) return false
        val i = gen.choose(cand)
        st[i] = st[i].copy(exprs = st[i].exprs.map { if (LuaFuzzText.reads(it)) gen.literal() else it })
        return true
    }

    private fun cycleFiles(p: LuaFuzzProgram): String {
        val files = p.keys.toList()
        val a = gen.choose(files)
        val b = gen.choose(files.filter { it != a })
        listOf(a to b, b to a).forEach { (x, y) -> requireAndReturn(p.getValue(x), y) }
        return "cycle-files"
    }

    /** [st] requires [y] and its export's first field reads `y.k`. */
    private fun requireAndReturn(
        st: MutableList<LuaFuzzStmt>,
        y: String,
    ) {
        if (st.none { it.kind == LuaFuzzKind.REQUIRE && it.extra == y }) {
            st.add(0, LuaFuzzStmt(gen.nextStatementId(), LuaFuzzKind.REQUIRE, listOf(y), extra = y))
        }
        val ri = st.indexOfLast { it.kind == LuaFuzzKind.RETURN }
        val ret = st[ri]
        val old = if (ret.names.isEmpty()) null else ret.exprs[0]
        val e = if (old == null) LuaFuzzExpr.Field(y, "k") else LuaFuzzExpr.Or(old, LuaFuzzExpr.Field(y, "k"))
        st[ri] =
            if (ret.names.isEmpty()) {
                ret.copy(names = listOf("k"), exprs = listOf(e))
            } else {
                ret.copy(exprs = ret.exprs.toMutableList().also { it[0] = e })
            }
    }

    private fun cycleGlobals(p: LuaFuzzProgram): String {
        val files = p.keys.toList()
        val a = gen.choose(files)
        val b = gen.choose(files.filter { it != a })
        val g1 = gen.choose(GLOBALS)
        val g2 = gen.choose(GLOBALS.filter { it != g1 })
        p.getValue(a).let {
            it.add(
                it.size - 1,
                LuaFuzzStmt(gen.nextStatementId(), LuaFuzzKind.ASSIGN, listOf(g1), listOf(LuaFuzzExpr.Name(g2))),
            )
        }
        p.getValue(b).let {
            val e = LuaFuzzExpr.Or(LuaFuzzExpr.Name(g1), gen.literal())
            it.add(it.size - 1, LuaFuzzStmt(gen.nextStatementId(), LuaFuzzKind.ASSIGN, listOf(g2), listOf(e)))
        }
        return "cycle-globals"
    }

    private fun cycleLocal(st: MutableList<LuaFuzzStmt>): Boolean {
        val w = writers(st)
        if (w.size < 2) return false
        val i = gen.choose(w)
        val j = gen.choose(w.filter { it != i })
        val x = st[i].names[0]
        val y = st[j].names[0]
        if (x == y) return false
        st[i] = st[i].copy(exprs = listOf(LuaFuzzExpr.Or(st[i].exprs[0], LuaFuzzExpr.Name(y))))
        st[j] = st[j].copy(exprs = listOf(LuaFuzzExpr.Or(st[j].exprs[0], LuaFuzzExpr.Name(x))))
        return true
    }

    private fun cycleInsert(st: MutableList<LuaFuzzStmt>): String {
        val x = gen.choose(LOCALS)
        val y = gen.choose(LOCALS.filter { it != x })
        st.add(
            LuaFuzzGen.bodyStart(st),
            LuaFuzzStmt(gen.nextStatementId(), LuaFuzzKind.LOCAL, listOf(x), listOf(gen.literal())),
        )
        st.add(
            st.size - 1,
            LuaFuzzStmt(gen.nextStatementId(), LuaFuzzKind.ASSIGN, listOf(x), listOf(LuaFuzzExpr.Name(y))),
        )
        val e = LuaFuzzExpr.Or(LuaFuzzExpr.Name(x), gen.literal())
        st.add(st.size - 1, LuaFuzzStmt(gen.nextStatementId(), LuaFuzzKind.ASSIGN, listOf(y), listOf(e)))
        return "cycle-insert"
    }

    /** An edit of a file another file requires: its export's fields, or one file edit. */
    private fun required(p: LuaFuzzProgram): String {
        val files = p.keys.toList()
        val required =
            files.filter { f ->
                p.values.any { st -> st.any { it.kind == LuaFuzzKind.REQUIRE && it.extra == f } }
            }
        if (required.isEmpty()) return "rhs".also { rhs(p.getValue(gen.choose(files))) }
        val st = p.getValue(gen.choose(required))
        if (!gen.coin()) return "required-" + oneFileEdit(st)
        val ri = st.indexOfLast { it.kind == LuaFuzzKind.RETURN }
        if (st[ri].exprs.isNotEmpty()) {
            val ctx = gen.ctxOf(st)
            st[ri] = st[ri].copy(exprs = st[ri].exprs.toMutableList().also { it[gen.draw(it.size)] = gen.expr(ctx) })
        }
        return "required-return"
    }

    private fun twoFiles(p: LuaFuzzProgram): String {
        val files = p.keys.toList()
        if (files.size < 2) return "rhs".also { rhs(p.getValue(files[0])) }
        val a = gen.choose(files)
        val b = gen.choose(files.filter { it != a })
        return "two(" + oneFileEdit(p.getValue(a)) + "," + oneFileEdit(p.getValue(b)) + ")"
    }

    private fun oneFileEdit(st: MutableList<LuaFuzzStmt>): String =
        when (gen.draw(5)) {
            0 -> "rhs".also { rhs(st) }
            1 -> if (swap(st)) "swap" else "rhs".also { rhs(st) }
            2 -> "multi".also { multi(st) }
            3 -> "insert".also { insert(st) }
            else -> if (delete(st)) "delete" else "rhs".also { rhs(st) }
        }
}

private typealias LuaFuzzFiles = Map<String, List<LuaFuzzStmt>>

/**
 * The structure mode's edit forms (TYPE-25-04 Phase 4 follow-up), the Phase 3 invalidation rules DR-14's shapes
 * never reach: a module's summary lost or gained, a file added, deleted or renamed, a require target created with
 * its `require` in one refresh, a declaration added to a file outside the link state, and a generic function's
 * parameter type edited. Its draws are its own, so the plain and generic modes keep their programs.
 */
internal class LuaFuzzMoveEdits(
    private val gen: LuaFuzzGen,
) {
    fun edit(before: LuaFuzzFiles): LuaFuzzCase =
        when (gen.draw(5)) {
            0 -> summary(before)
            1 -> move(before)
            2 -> requireTarget(before)
            3 -> outside(before)
            else -> parameter(before)
        }

    /** A module's export made no table (the summary stays), or the file renamed off Lua (no summary); or back. */
    private fun summary(p: LuaFuzzFiles): LuaFuzzCase {
        val stem = gen.choose(p.keys.toList())
        val gain = gen.coin()
        return if (gen.coin()) exportLost(p, stem, gain) else renamedOffLua(p, stem, gain)
    }

    private fun exportLost(
        p: LuaFuzzFiles,
        stem: String,
        gain: Boolean,
    ): LuaFuzzCase {
        val variant = gen.choose(listOf("nil", "lit", "none"))
        val lost =
            p +
                (stem to p.getValue(stem).map { if (it.kind == LuaFuzzKind.RETURN) it.copy(extra = variant) else it })
        return if (gain) LuaFuzzCase(lost, p, "summary:export-gain") else LuaFuzzCase(p, lost, "summary:export-loss")
    }

    private fun renamedOffLua(
        p: LuaFuzzFiles,
        stem: String,
        gain: Boolean,
    ): LuaFuzzCase {
        val text = "$stem.txt"
        val off = renamedKey(p, stem, text)
        return if (gain) {
            LuaFuzzCase(off, p, "summary:txt-gain", LuaFuzzMoves(renamed = mapOf(text to stem)))
        } else {
            LuaFuzzCase(p, off, "summary:txt-loss", LuaFuzzMoves(renamed = mapOf(stem to text)))
        }
    }

    /** A file added (its `require` already written), deleted or renamed, each `require`d from every other file. */
    private fun move(p: LuaFuzzFiles): LuaFuzzCase {
        val files = p.keys.toList()
        val kind = gen.draw(3)
        return when {
            kind == 1 && files.size > 1 -> deleted(p, gen.choose(files))
            kind == 2 -> renamed(p, gen.choose(files))
            else -> added(p, fresh(p))
        }
    }

    private fun added(
        p: LuaFuzzFiles,
        stem: String,
    ): LuaFuzzCase {
        val before = requiring(p, stem)
        return LuaFuzzCase(before, before + (stem to gen.newFile(stem, p.keys.toList() + stem)), "move:add")
    }

    private fun deleted(
        p: LuaFuzzFiles,
        stem: String,
    ): LuaFuzzCase {
        val before = requiring(p, stem)
        return LuaFuzzCase(before, before - stem, "move:delete")
    }

    private fun renamed(
        p: LuaFuzzFiles,
        stem: String,
    ): LuaFuzzCase {
        val to = fresh(p)
        val targeted = gen.coin()
        val before = if (targeted) requiring(p, to) else p
        val shape = if (targeted) "move:rename-required" else "move:rename"
        return LuaFuzzCase(before, renamedKey(before, stem, to), shape, LuaFuzzMoves(renamed = mapOf(stem to to)))
    }

    /** A new file and a `require` of it in one refresh, or both removed; the moves before or after the texts. */
    private fun requireTarget(p: LuaFuzzFiles): LuaFuzzCase {
        val files = p.keys.toList()
        val stem = fresh(p)
        val host = gen.choose(files)
        val required = p + (stem to gen.newFile(stem, files + stem)) + (host to required(p.getValue(host), stem))
        val moves = LuaFuzzMoves(movesFirst = gen.coin())
        val order = if (moves.movesFirst) "movesFirst" else "textsFirst"
        return if (gen.coin()) {
            LuaFuzzCase(p, required, "require:create-$order", moves)
        } else {
            LuaFuzzCase(required, p, "require:delete-$order", moves)
        }
    }

    /** A file `o1` nothing requires or queries gains a global, a global's field, the class `Box` or a local. */
    private fun outside(p: LuaFuzzFiles): LuaFuzzCase {
        val locals = List(1 + gen.draw(3)) { localOf(gen.literal()) }
        val ret = LuaFuzzStmt(gen.nextStatementId(), LuaFuzzKind.RETURN)
        val (added, shape) = outsideDeclaration(p)
        val moves = LuaFuzzMoves(outside = setOf(OUTSIDE))
        return LuaFuzzCase(p + (OUTSIDE to locals + ret), p + (OUTSIDE to listOf(added) + locals + ret), shape, moves)
    }

    private fun outsideDeclaration(p: LuaFuzzFiles): Pair<LuaFuzzStmt, String> {
        val assigned =
            p.values
                .flatten()
                .filter { it.kind == LuaFuzzKind.ASSIGN }
                .flatMap { it.names }
        val global = gen.choose(GLOBALS.filter { it in assigned }.ifEmpty { GLOBALS })
        val id = gen.nextStatementId()
        return when (gen.draw(4)) {
            0 -> LuaFuzzStmt(id, LuaFuzzKind.ASSIGN, listOf(global), listOf(gen.literal())) to "outside:global"
            1 -> LuaFuzzStmt(id, LuaFuzzKind.FIELDSET, listOf(global), listOf(gen.literal()), "f") to "outside:field"
            2 -> LuaFuzzStmt(id, LuaFuzzKind.BOX) to "outside:class"
            else -> LuaFuzzStmt(id, LuaFuzzKind.LOCAL, listOf("z"), listOf(gen.literal())) to "outside:local"
        }
    }

    /** A generic declaration's parameter type changed, with a call of it beside it on both sides. */
    private fun parameter(p: LuaFuzzFiles): LuaFuzzCase {
        val declared = declared(p)
        val stem = declared.first
        val decl = declared.second.first { it.kind in LuaFuzzText.PARAMETERS }
        val types = LuaFuzzText.PARAMETERS.getValue(decl.kind)
        val from = decl.extra.toIntOrNull() ?: 0
        val to = gen.choose(types.indices.filter { it != from })
        val stmts = declared.second.toMutableList()
        stmts.add(stmts.size - 1, gen.callStatement(gen.ctxOf(stmts), LuaFuzzText.CALLABLES.getValue(decl.kind)))
        val old = p + (stem to stmts)
        val new = p + (stem to stmts.map { if (it.id == decl.id) it.copy(extra = to.toString()) else it })
        val shape = "param:${decl.kind.name.lowercase()}"
        return if (gen.coin()) LuaFuzzCase(old, new, "$shape:$from-$to") else LuaFuzzCase(new, old, "$shape:$to-$from")
    }

    /** A file and its statements holding a generic declaration: one drawn from [p]'s, or one added to a file. */
    private fun declared(p: LuaFuzzFiles): Pair<String, List<LuaFuzzStmt>> {
        val holders = p.filterValues { stmts -> stmts.any { it.kind in LuaFuzzText.PARAMETERS } }.keys.toList()
        if (holders.isNotEmpty()) return gen.choose(holders).let { it to p.getValue(it) }
        val stem = gen.choose(p.keys.toList())
        val kind = gen.choose(LuaFuzzText.PARAMETERS.keys.toList())
        return stem to listOf(LuaFuzzStmt(gen.nextStatementId(), kind)) + p.getValue(stem)
    }

    /** [p] with a `require` of [stem] in every other file, a second one in the first, each read by a global. */
    private fun requiring(
        p: LuaFuzzFiles,
        stem: String,
    ): LuaFuzzFiles {
        val hosts = p.keys.filter { it != stem }
        return p.mapValues { (name, stmts) ->
            when (name) {
                hosts.firstOrNull() -> required(required(stmts, stem), stem + "b", stem)
                in hosts -> required(stmts, stem)
                else -> stmts
            }
        }
    }

    /** [stmts] with `local <local> = require('<dir>.<stem>')` first and `<global> = <local>.k` before the return. */
    private fun required(
        stmts: List<LuaFuzzStmt>,
        local: String,
        stem: String = local,
    ): List<LuaFuzzStmt> {
        val require = LuaFuzzStmt(gen.nextStatementId(), LuaFuzzKind.REQUIRE, listOf(local), extra = stem)
        val read = LuaFuzzExpr.Field(local, gen.choose(KEYS))
        val use = LuaFuzzStmt(gen.nextStatementId(), LuaFuzzKind.ASSIGN, listOf(gen.choose(GLOBALS)), listOf(read))
        return listOf(require) + stmts.dropLast(1) + use + stmts.last()
    }

    private fun localOf(e: LuaFuzzExpr): LuaFuzzStmt =
        LuaFuzzStmt(gen.nextStatementId(), LuaFuzzKind.LOCAL, listOf(gen.choose(LOCALS)), listOf(e))

    private fun fresh(p: LuaFuzzFiles): String = generateSequence(1) { it + 1 }.map { "m$it" }.first { it !in p }

    private fun renamedKey(
        p: LuaFuzzFiles,
        from: String,
        to: String,
    ): LuaFuzzFiles = p.entries.associate { (k, v) -> (if (k == from) to else k) to v }

    private companion object {
        const val OUTSIDE = "o1"
    }
}
