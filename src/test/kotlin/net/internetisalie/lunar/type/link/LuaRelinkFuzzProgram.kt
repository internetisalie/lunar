package net.internetisalie.lunar.type.link

/** An expression of the relink fuzzer's programs (DR-13's generator, `fine2/src/Dr13FuzzTest.kt`). */
internal sealed class LuaFuzzExpr {
    data class Lit(
        val text: String,
    ) : LuaFuzzExpr()

    data class Name(
        val name: String,
    ) : LuaFuzzExpr()

    data class Or(
        val left: LuaFuzzExpr,
        val right: LuaFuzzExpr,
    ) : LuaFuzzExpr()

    data class Field(
        val base: String,
        val field: String,
    ) : LuaFuzzExpr()

    data class Call(
        val callee: String,
        val args: List<LuaFuzzExpr>,
    ) : LuaFuzzExpr()

    data class Table(
        val fields: List<Pair<String, LuaFuzzExpr>>,
    ) : LuaFuzzExpr()

    /** `function() return <body> end`, the argument of the generic mode's `run`. */
    data class Function(
        val body: LuaFuzzExpr,
    ) : LuaFuzzExpr()
}

/**
 * A statement's kind. The last four are the generic mode's declarations (TYPE-25-04 Phase 4): `item` matches a
 * parameter table, `run` a parameter function, `wrap` has no `---@return`, and `box` returns the generic class
 * `Box<T>`.
 */
internal enum class LuaFuzzKind {
    LOCAL,
    ASSIGN,
    MULTI,
    FIELDSET,
    LOCALFN,
    REQUIRE,
    GENERIC,
    RETURN,
    ITEM,
    RUN,
    WRAP,
    BOX,
}

internal data class LuaFuzzStmt(
    val id: Int,
    val kind: LuaFuzzKind,
    val names: List<String> = emptyList(),
    val exprs: List<LuaFuzzExpr> = emptyList(),
    val extra: String = "",
)

/**
 * A case's structure moves: files renamed (before stem to after stem), files never queried, and whether the moves
 * run before the text edits in the refresh's one write command. A stem on one side only is a file created or
 * deleted.
 */
internal data class LuaFuzzMoves(
    val renamed: Map<String, String> = emptyMap(),
    val outside: Set<String> = emptySet(),
    val movesFirst: Boolean = true,
)

/** One case: each file's statements (the RETURN last) before and after the edit, the edit's shape, and its moves. */
internal data class LuaFuzzCase(
    val before: Map<String, List<LuaFuzzStmt>>,
    val after: Map<String, List<LuaFuzzStmt>>,
    val shape: String,
    val moves: LuaFuzzMoves = LuaFuzzMoves(),
) {
    fun created(): Set<String> = after.keys - before.keys - moves.renamed.values.toSet()

    fun deleted(): Set<String> = before.keys - after.keys - moves.renamed.keys

    /** The stem a before file has after the edit, or null when the edit deletes it. */
    fun afterStem(stem: String): String? = moves.renamed[stem] ?: stem.takeIf { it in after }
}

/** The generator's name pools (DR-14's widened pool) and the programs' text. */
internal object LuaFuzzText {
    val LOCALS = listOf("a", "b", "c", "d", "e", "f", "g", "h")
    val GLOBALS = listOf("g1", "g2", "g3", "g4", "g5", "g6")
    val FIELDS = listOf("f", "h")
    val KEYS = listOf("k", "j")
    val LITS =
        listOf("1", "\"s\"", "true", "nil", "{}", "2.5", "\"a,b\"", "\"x;y\"", "\"p)q\"", "\"S:number\"", "\"S:x,V0)\"")

    /** The kinds that declare a callable generic function, by the name they declare. */
    val CALLABLES =
        mapOf(
            LuaFuzzKind.GENERIC to "id",
            LuaFuzzKind.ITEM to "item",
            LuaFuzzKind.RUN to "run",
            LuaFuzzKind.WRAP to "wrap",
            LuaFuzzKind.BOX to "box",
        )

    /** Each declaration's text, `%P` its parameter type; a statement's `extra` picks the type (none: the first). */
    private val DECLARATIONS =
        mapOf(
            LuaFuzzKind.GENERIC to "---@generic T\n---@param x %P\n---@return T\nlocal function id(x) return x end",
            LuaFuzzKind.ITEM to "---@generic T\n---@param o %P\n---@return T\nlocal function item(o) end",
            LuaFuzzKind.RUN to "---@generic T\n---@param f %P\n---@return T\nlocal function run(f) end",
            LuaFuzzKind.WRAP to
                "---@generic T\n---@param x %P\nlocal function wrap(x) local y = { v = x } return { y.v } end",
            LuaFuzzKind.BOX to
                "---@class Box<T>\nlocal Box = {}\n---@generic T\n---@param x %P\n---@return Box<T>\nlocal function box(x) end",
        )

    /** The parameter types a structure-mode edit moves a declaration between; the first is the plain mode's. */
    val PARAMETERS =
        mapOf(
            LuaFuzzKind.GENERIC to listOf("T", "{ v: T }", "fun(): T"),
            LuaFuzzKind.ITEM to listOf("{ item: T }", "{ other: T }", "{ item: T, n: T }", "{ item: string }"),
            LuaFuzzKind.RUN to listOf("fun(): T", "fun(): string", "fun(): string, T", "fun(x: T): T"),
            LuaFuzzKind.WRAP to listOf("T", "{ item: T }"),
            LuaFuzzKind.BOX to listOf("T", "{ item: T }"),
        )

    /** A stem's file name: `<stem>.lua`, or the stem itself when it has an extension (a file renamed off Lua). */
    fun fileName(stem: String): String = if ('.' in stem) stem else "$stem.lua"

    fun expr(e: LuaFuzzExpr): String =
        when (e) {
            is LuaFuzzExpr.Lit -> e.text
            is LuaFuzzExpr.Name -> e.name
            is LuaFuzzExpr.Or -> "${expr(e.left)} or ${expr(e.right)}"
            is LuaFuzzExpr.Field -> "${e.base}.${e.field}"
            is LuaFuzzExpr.Call -> "${e.callee}(${e.args.joinToString(", ") { expr(it) }})"
            is LuaFuzzExpr.Table -> table(e)
            is LuaFuzzExpr.Function -> "function() return ${expr(e.body)} end"
        }

    private fun table(e: LuaFuzzExpr.Table): String =
        if (e.fields.isEmpty()) "{}" else "{ ${e.fields.joinToString(", ") { "${it.first} = ${expr(it.second)}" }} }"

    fun children(e: LuaFuzzExpr): List<LuaFuzzExpr> =
        when (e) {
            is LuaFuzzExpr.Or -> listOf(e.left, e.right)
            is LuaFuzzExpr.Call -> e.args
            is LuaFuzzExpr.Table -> e.fields.map { it.second }
            is LuaFuzzExpr.Function -> listOf(e.body)
            else -> emptyList()
        }

    fun reads(e: LuaFuzzExpr): Boolean =
        e is LuaFuzzExpr.Name || e is LuaFuzzExpr.Field || e is LuaFuzzExpr.Call || children(e).any { reads(it) }

    fun stmt(
        s: LuaFuzzStmt,
        dir: String,
    ): String =
        when (s.kind) {
            LuaFuzzKind.LOCAL -> "local ${s.names[0]} = ${expr(s.exprs[0])}"
            LuaFuzzKind.ASSIGN -> "${s.names[0]} = ${expr(s.exprs[0])}"
            LuaFuzzKind.MULTI -> "${s.names[0]}, ${s.names[1]} = ${expr(s.exprs[0])}, ${expr(s.exprs[1])}"
            LuaFuzzKind.FIELDSET -> "${s.names[0]}.${s.extra} = ${expr(s.exprs[0])}"
            LuaFuzzKind.LOCALFN -> "local function ${s.names[0]}() return ${expr(s.exprs[0])} end"
            LuaFuzzKind.REQUIRE -> "local ${s.names[0]} = require('$dir.${s.extra}')"
            LuaFuzzKind.RETURN -> returned(s)
            else -> declaration(s)
        }

    private fun declaration(s: LuaFuzzStmt): String {
        val parameter = PARAMETERS.getValue(s.kind)[s.extra.toIntOrNull() ?: 0]
        return DECLARATIONS.getValue(s.kind).replace("%P", parameter)
    }

    /** A RETURN's text; its `extra` makes the export no table: `nil`, a literal, or no return at all. */
    private fun returned(s: LuaFuzzStmt): String =
        when {
            s.extra == "nil" -> "return nil"
            s.extra == "lit" -> "return \"s\""
            s.extra == "none" -> ""
            s.names.isEmpty() -> "return {}"
            else -> "return { ${s.names.indices.joinToString(", ") { "${s.names[it]} = ${expr(s.exprs[it])}" }} }"
        }

    fun text(
        stmts: List<LuaFuzzStmt>,
        dir: String,
    ): String = stmts.joinToString("\n") { stmt(it, dir) } + "\n"

    /** Each file of [case] before and after, as the shrinker reports it, then its moves. */
    fun describe(
        case: LuaFuzzCase,
        dir: String,
    ): String =
        buildString {
            case.before.forEach { (stem, stmts) ->
                val before = text(stmts, dir)
                append("  --- ${fileName(stem)} before\n").append(before.prependIndent("    ")).append('\n')
                val after = case.afterStem(stem)?.let { text(case.after.getValue(it), dir) }
                if (after != null && after != before) {
                    append("  --- ${fileName(stem)} after\n").append(after.prependIndent("    ")).append('\n')
                }
            }
            case.created().forEach { stem ->
                append("  --- ${fileName(stem)} created\n")
                append(text(case.after.getValue(stem), dir).prependIndent("    ")).append('\n')
            }
            if (case.moves != LuaFuzzMoves()) append("  moves: ${case.moves} deleted=${case.deleted()}\n")
        }
}
