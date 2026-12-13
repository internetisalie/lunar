package net.internetisalie.lunar.type.link

import net.internetisalie.lunar.type.link.LuaFuzzText.FIELDS
import net.internetisalie.lunar.type.link.LuaFuzzText.GLOBALS
import net.internetisalie.lunar.type.link.LuaFuzzText.KEYS
import net.internetisalie.lunar.type.link.LuaFuzzText.LITS
import net.internetisalie.lunar.type.link.LuaFuzzText.LOCALS
import kotlin.random.Random

/** What a file's statements so far offer an expression: required modules, generic callables and local functions. */
internal class LuaFuzzContext(
    val mods: MutableList<String>,
    val callables: MutableList<String>,
    val fns: MutableList<String>,
)

/**
 * The relink fuzzer's generator, a port of DR-14's widened generator (`fine2/src/Dr13FuzzTest.kt`, `dr13.wide`):
 * programs biased toward names read and written in several places, and toward cycles. With [generic] false it
 * draws exactly DR-14's random sequence, so a pinned seed keeps its program; [generic] adds the four declarations
 * of [LuaFuzzKind], each one more callable beside `id`.
 */
internal class LuaFuzzGen(
    private val rnd: Random,
    private val generic: Boolean,
) {
    private var nextId = 0

    private fun id() = nextId++

    private fun <T> pick(list: List<T>): T = list[rnd.nextInt(list.size)]

    private fun name(): String = if (rnd.nextInt(10) < 7) pick(LOCALS) else pick(GLOBALS)

    private fun lit(): LuaFuzzExpr = LuaFuzzExpr.Lit(pick(LITS))

    private fun base(ctx: LuaFuzzContext): String {
        val pool = ArrayList<String>()
        pool += "t"
        pool += GLOBALS
        pool += LOCALS.take(2)
        repeat(2) { pool += ctx.mods }
        return pick(pool)
    }

    fun expr(
        ctx: LuaFuzzContext,
        depth: Int = 0,
    ): LuaFuzzExpr {
        val k = rnd.nextInt(100)
        if (depth >= 2) return if (k < 40) lit() else LuaFuzzExpr.Name(name())
        return when {
            k < 20 -> lit()
            k < 55 -> LuaFuzzExpr.Name(name())
            k < 70 -> LuaFuzzExpr.Or(expr(ctx, depth + 1), expr(ctx, depth + 1))
            k < 85 -> {
                val b = base(ctx)
                LuaFuzzExpr.Field(b, if (b in ctx.mods) pick(KEYS) else pick(FIELDS))
            }
            k < 95 -> call(ctx, depth)
            else -> LuaFuzzExpr.Table(listOf(pick(FIELDS) to expr(ctx, depth + 1)))
        }
    }

    private fun call(
        ctx: LuaFuzzContext,
        depth: Int,
    ): LuaFuzzExpr {
        val opts = ArrayList<() -> LuaFuzzExpr>()
        if (ctx.fns.isNotEmpty()) opts += { LuaFuzzExpr.Call(pick(ctx.fns), emptyList()) }
        if ("id" in ctx.callables) opts += { callOf(ctx, "id", depth + 1) }
        if (ctx.mods.isNotEmpty()) opts += { LuaFuzzExpr.Call("${pick(ctx.mods)}.${pick(KEYS)}", emptyList()) }
        ctx.callables.filter { it != "id" }.forEach { callee -> opts += { callOf(ctx, callee, depth + 1) } }
        return if (opts.isEmpty()) LuaFuzzExpr.Name(name()) else pick(opts)()
    }

    /** A call of generic [callee]: `item` takes `{ item = <expr> }`, `run` takes `function() return <expr> end`. */
    private fun callOf(
        ctx: LuaFuzzContext,
        callee: String,
        argDepth: Int,
    ): LuaFuzzExpr {
        val arg = expr(ctx, argDepth)
        val wrapped =
            when (callee) {
                "item" -> LuaFuzzExpr.Table(listOf("item" to arg))
                "run" -> LuaFuzzExpr.Function(arg)
                else -> arg
            }
        return LuaFuzzExpr.Call(callee, listOf(wrapped))
    }

    fun stmt(ctx: LuaFuzzContext): LuaFuzzStmt {
        val k = rnd.nextInt(100)
        return when {
            k < 22 -> LuaFuzzStmt(id(), LuaFuzzKind.LOCAL, listOf(pick(LOCALS)), listOf(expr(ctx)))
            k < 47 -> LuaFuzzStmt(id(), LuaFuzzKind.ASSIGN, listOf(name()), listOf(expr(ctx)))
            k < 59 -> LuaFuzzStmt(id(), LuaFuzzKind.ASSIGN, listOf(pick(GLOBALS)), listOf(expr(ctx)))
            k < 72 -> fieldSet(ctx)
            k < 81 -> localFunction(ctx)
            k < 88 -> multi(ctx)
            ctx.callables.isNotEmpty() -> genericLocal(ctx)
            else -> LuaFuzzStmt(id(), LuaFuzzKind.LOCAL, listOf(pick(LOCALS)), listOf(expr(ctx)))
        }
    }

    private fun fieldSet(ctx: LuaFuzzContext): LuaFuzzStmt {
        val b = base(ctx)
        return LuaFuzzStmt(
            id(),
            LuaFuzzKind.FIELDSET,
            listOf(b),
            listOf(expr(ctx)),
            if (b in
                ctx.mods
            ) {
                pick(KEYS)
            } else {
                pick(FIELDS)
            },
        )
    }

    private fun localFunction(ctx: LuaFuzzContext): LuaFuzzStmt {
        val f = pick(listOf("p", "q"))
        if (f !in ctx.fns) ctx.fns += f
        return LuaFuzzStmt(id(), LuaFuzzKind.LOCALFN, listOf(f), listOf(expr(ctx)))
    }

    private fun multi(ctx: LuaFuzzContext): LuaFuzzStmt {
        val a = name()
        var b = name()
        if (a == b) b = if (a == "a") "b" else "a"
        return LuaFuzzStmt(id(), LuaFuzzKind.MULTI, listOf(a, b), listOf(expr(ctx), expr(ctx)))
    }

    /** `local x = <callee>(...)`; with one callable (always so outside the generic mode) no draw picks it. */
    private fun genericLocal(ctx: LuaFuzzContext): LuaFuzzStmt {
        val statementId = id()
        val local = pick(LOCALS)
        val callee = if (ctx.callables.size == 1) ctx.callables[0] else pick(ctx.callables)
        return LuaFuzzStmt(statementId, LuaFuzzKind.LOCAL, listOf(local), listOf(callOf(ctx, callee, 1)))
    }

    private fun ret(ctx: LuaFuzzContext): LuaFuzzStmt {
        val n = 1 + rnd.nextInt(2)
        return LuaFuzzStmt(id(), LuaFuzzKind.RETURN, KEYS.take(n), List(n) { expr(ctx) })
    }

    fun program(): Map<String, List<LuaFuzzStmt>> {
        val n = 1 + rnd.nextInt(3)
        val names = (1..n).map { "m$it" }
        val out = LinkedHashMap<String, List<LuaFuzzStmt>>()
        names.forEach { file -> out[file] = file(file, names) }
        repeat(1 + rnd.nextInt(2)) { chain(out) }
        return out
    }

    private fun file(
        file: String,
        names: List<String>,
    ): List<LuaFuzzStmt> {
        val stmts = ArrayList<LuaFuzzStmt>()
        val ctx = LuaFuzzContext(ArrayList(), ArrayList(), ArrayList())
        names.filter { it != file && rnd.nextInt(10) < 6 }.forEach {
            stmts += LuaFuzzStmt(id(), LuaFuzzKind.REQUIRE, listOf(it), extra = it)
            ctx.mods += it
        }
        if (rnd.nextInt(4) == 0) declare(stmts, ctx, LuaFuzzKind.GENERIC)
        if (generic) GENERIC_KINDS.forEach { kind -> if (rnd.nextInt(3) == 0) declare(stmts, ctx, kind) }
        if (rnd.nextBoolean()) stmts += LuaFuzzStmt(id(), LuaFuzzKind.LOCAL, listOf("t"), listOf(LuaFuzzExpr.Lit("{}")))
        repeat(3 + rnd.nextInt(8)) { stmts += stmt(ctx) }
        stmts += ret(ctx)
        return stmts
    }

    private fun declare(
        stmts: MutableList<LuaFuzzStmt>,
        ctx: LuaFuzzContext,
        kind: LuaFuzzKind,
    ) {
        stmts += LuaFuzzStmt(id(), kind)
        ctx.callables += LuaFuzzText.CALLABLES.getValue(kind)
    }

    /** A chain `n1 = lit; n2 = n1; ...; nk = n(k-1)`, k in 3..5; globals-only chains spread over files. */
    private fun chain(out: LinkedHashMap<String, List<LuaFuzzStmt>>) {
        val k = 3 + rnd.nextInt(3)
        val globalsOnly = out.size > 1 && rnd.nextBoolean()
        val names = (if (globalsOnly) GLOBALS else LOCALS + GLOBALS).shuffled(rnd).take(k)
        val files = out.keys.toList()
        val home = pick(files)
        names.forEachIndexed { i, n ->
            val f = if (globalsOnly) pick(files) else home
            val st = out.getValue(f).toMutableList()
            val e = if (i == 0) lit() else LuaFuzzExpr.Name(names[i - 1])
            val at = if (i == 0) bodyStart(st) else st.size - 1
            st.add(at, LuaFuzzStmt(id(), LuaFuzzKind.ASSIGN, listOf(n), listOf(e)))
            out[f] = st
        }
    }

    fun ctxOf(stmts: List<LuaFuzzStmt>): LuaFuzzContext =
        LuaFuzzContext(
            stmts.filter { it.kind == LuaFuzzKind.REQUIRE }.map { it.names[0] }.toMutableList(),
            stmts.mapNotNull { LuaFuzzText.CALLABLES[it.kind] }.toMutableList(),
            stmts.filter { it.kind == LuaFuzzKind.LOCALFN }.map { it.names[0] }.toMutableList(),
        )

    // ---- edits ------------------------------------------------------------------------------------------------

    private val edits = LuaFuzzEdits(this)

    internal fun <T> choose(list: List<T>): T = pick(list)

    internal fun draw(bound: Int): Int = rnd.nextInt(bound)

    internal fun coin(): Boolean = rnd.nextBoolean()

    internal fun nextStatementId(): Int = id()

    internal fun literal(): LuaFuzzExpr = lit()

    /** The edited program and the edit's shape, drawn as DR-14's `edit`. */
    fun edit(before: Map<String, List<LuaFuzzStmt>>): Pair<Map<String, List<LuaFuzzStmt>>, String> = edits.edit(before)

    /** A new file [stem] of a program whose files are [names], drawn as [program] draws each of its files. */
    internal fun newFile(
        stem: String,
        names: List<String>,
    ): List<LuaFuzzStmt> = file(stem, names)

    /** `local <x> = <callee>(...)`, a call of generic [callee] with an argument drawn in [ctx]. */
    internal fun callStatement(
        ctx: LuaFuzzContext,
        callee: String,
    ): LuaFuzzStmt = LuaFuzzStmt(id(), LuaFuzzKind.LOCAL, listOf(pick(LOCALS)), listOf(callOf(ctx, callee, 1)))

    /** The structure mode's case from [before]: one of [LuaFuzzMoveEdits]' forms. */
    fun move(before: Map<String, List<LuaFuzzStmt>>): LuaFuzzCase = LuaFuzzMoveEdits(this).edit(before)

    companion object {
        val GENERIC_KINDS = listOf(LuaFuzzKind.ITEM, LuaFuzzKind.RUN, LuaFuzzKind.WRAP, LuaFuzzKind.BOX)

        /** The first statement after the requires and generic declarations. */
        fun bodyStart(stmts: List<LuaFuzzStmt>): Int =
            stmts
                .indexOfFirst { it.kind != LuaFuzzKind.REQUIRE && it.kind !in LuaFuzzText.CALLABLES }
                .let { if (it < 0) 0 else it }
    }
}
