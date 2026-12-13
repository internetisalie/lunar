package net.internetisalie.lunar.type.link

/**
 * The relink fuzzer's shrinker, a port of DR-13's (`fine2/src/Dr13FuzzTest.kt`): drop a file, drop a statement on
 * both sides, undo part of the edit, drop a return field, or simplify an expression; a candidate is kept when it
 * is smaller and [fails] twice.
 */
internal class LuaFuzzShrinker(
    private val fails: (LuaFuzzCase) -> Boolean,
) {
    var steps = 0
        private set
    var tries = 0
        private set

    fun shrink(start: LuaFuzzCase): LuaFuzzCase {
        var case = start
        var progress = true
        while (progress && tries < MAX_TRIES) {
            progress = false
            val next = smaller(case)
            if (next != null) {
                case = next
                steps++
                progress = true
            }
        }
        return case
    }

    private fun smaller(case: LuaFuzzCase): LuaFuzzCase? {
        for (candidate in candidates(case)) {
            if (size(candidate) >= size(case) || candidate == case) continue
            tries++
            if (tries >= MAX_TRIES) return null
            if (fails(candidate) && fails(candidate)) return candidate
        }
        return null
    }

    private fun candidates(c: LuaFuzzCase): Sequence<LuaFuzzCase> =
        sequence {
            if (c.before.size > 1) c.before.keys.forEach { f -> yield(dropped(c, f)) }
            val files = c.before.keys.filter { it in c.after }
            val ids =
                (c.before.values.flatten() + c.after.values.flatten())
                    .filter {
                        it.kind != LuaFuzzKind.RETURN
                    }.map { it.id }
                    .distinct()
            ids.forEach { id -> yield(c.copy(before = without(c.before, id), after = without(c.after, id))) }
            files.forEach { f -> yieldAll(undone(c, f)) }
            listOf(true, false).forEach { side ->
                (if (side) c.before else c.after).keys.forEach { f -> yieldAll(simplified(c, f, side)) }
            }
        }

    /** [c] without before file [f], its renamed twin, and its place among the files never queried. */
    private fun dropped(
        c: LuaFuzzCase,
        f: String,
    ): LuaFuzzCase {
        val twin = c.afterStem(f)
        val moves = c.moves.copy(renamed = c.moves.renamed - f, outside = c.moves.outside - f)
        return c.copy(before = c.before - f, after = if (twin == null) c.after else c.after - twin, moves = moves)
    }

    private fun without(
        program: Map<String, List<LuaFuzzStmt>>,
        id: Int,
    ): Map<String, List<LuaFuzzStmt>> = program.mapValues { (_, l) -> l.filter { it.id != id } }

    /** Part of the edit undone: an after statement made equal to its before twin, or the reverse. */
    private fun undone(
        c: LuaFuzzCase,
        f: String,
    ): Sequence<LuaFuzzCase> =
        sequence {
            val b = c.before.getValue(f).associateBy { it.id }
            val a = c.after.getValue(f).associateBy { it.id }
            (b.keys intersect a.keys).filter { b[it] != a[it] }.forEach { id ->
                yield(
                    c.copy(
                        after =
                            c.after + (f to c.after.getValue(f).map { if (it.id == id) b.getValue(id) else it }),
                    ),
                )
                yield(
                    c.copy(
                        before =
                            c.before + (f to c.before.getValue(f).map { if (it.id == id) a.getValue(id) else it }),
                    ),
                )
            }
        }

    /** Return fields dropped, then expressions simplified on one side ([before] or after) or on both. */
    private fun simplified(
        c: LuaFuzzCase,
        f: String,
        before: Boolean,
    ): Sequence<LuaFuzzCase> =
        sequence {
            val program = if (before) c.before else c.after
            program.getValue(f).forEachIndexed { i, s ->
                if (s.kind == LuaFuzzKind.RETURN && s.names.size > 1) {
                    s.names.indices.forEach { k ->
                        val ns =
                            s.copy(
                                names = s.names.filterIndexed { x, _ -> x != k },
                                exprs =
                                    s.exprs.filterIndexed { x, _ ->
                                        x !=
                                            k
                                    },
                            )
                        yield(replaced(c, ns))
                    }
                }
                s.exprs.indices.forEach { k ->
                    simpler(s.exprs[k]).forEach { e ->
                        val ns = s.copy(exprs = s.exprs.toMutableList().also { it[k] = e })
                        yield(replaced(c, ns))
                        yield(oneSide(c, f, before).let { side -> side(i, ns) })
                    }
                }
            }
        }

    /** [ns] in place of the statement with its id, on both sides. */
    private fun replaced(
        c: LuaFuzzCase,
        ns: LuaFuzzStmt,
    ): LuaFuzzCase {
        fun sub(p: Map<String, List<LuaFuzzStmt>>) = p.mapValues { (_, l) -> l.map { if (it.id == ns.id) ns else it } }
        return c.copy(before = sub(c.before), after = sub(c.after))
    }

    /** A function setting statement `i` of [f] on one side only. */
    private fun oneSide(
        c: LuaFuzzCase,
        f: String,
        before: Boolean,
    ): (Int, LuaFuzzStmt) -> LuaFuzzCase =
        { i, ns ->
            if (before) {
                c.copy(
                    before =
                        c.before + (
                            f to
                                c.before
                                    .getValue(f)
                                    .toMutableList()
                                    .also { it[i] = ns }
                        ),
                )
            } else {
                c.copy(
                    after =
                        c.after + (
                            f to
                                c.after
                                    .getValue(f)
                                    .toMutableList()
                                    .also { it[i] = ns }
                        ),
                )
            }
        }

    private fun simpler(e: LuaFuzzExpr): List<LuaFuzzExpr> {
        val out = ArrayList<LuaFuzzExpr>()
        if (e != LuaFuzzExpr.Lit("1")) out += LuaFuzzExpr.Lit("1")
        out += LuaFuzzText.children(e)
        when (e) {
            is LuaFuzzExpr.Or -> {
                simpler(e.left).forEach { out += LuaFuzzExpr.Or(it, e.right) }
                simpler(e.right).forEach { out += LuaFuzzExpr.Or(e.left, it) }
            }
            is LuaFuzzExpr.Call ->
                e.args.indices.forEach { i ->
                    simpler(e.args[i]).forEach { s -> out += e.copy(args = e.args.toMutableList().also { it[i] = s }) }
                }
            is LuaFuzzExpr.Table ->
                e.fields.indices.forEach { i ->
                    simpler(e.fields[i].second).forEach { s ->
                        out += LuaFuzzExpr.Table(e.fields.toMutableList().also { it[i] = it[i].first to s })
                    }
                }
            is LuaFuzzExpr.Function -> simpler(e.body).forEach { out += LuaFuzzExpr.Function(it) }
            else -> {}
        }
        return out.distinct().filter { it != e }
    }

    companion object {
        const val MAX_TRIES = 600

        fun size(c: LuaFuzzCase): Int =
            (c.before.values + c.after.values).sumOf { l ->
                l.sumOf { s ->
                    1 +
                        s.exprs.sumOf { LuaFuzzText.expr(it).length }
                }
            }
    }
}
