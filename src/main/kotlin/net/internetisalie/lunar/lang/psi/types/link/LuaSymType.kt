package net.internetisalie.lunar.lang.psi.types.link

/**
 * A symbolic type of the summary index (TYPE-25 design §3.1). Terms are plain classes, so equality is
 * identity: no `equals` or `hashCode` recurses over a shared DAG. Structural equality is the term
 * table's (`LuaCanonicalForm`).
 */
sealed class LuaSymType {
    /** `nil`, `boolean`, `number`, `integer`, `string`, `any`, or an opaque `table` / `function`. */
    class Prim(
        val kind: String,
    ) : LuaSymType()

    /** A string literal passed as a call argument. */
    class Str(
        val value: String,
    ) : LuaSymType()

    class Unknown(
        val reason: String,
    ) : LuaSymType()

    class TableRef(
        val local: Int,
    ) : LuaSymType()

    class FunctionRef(
        val local: Int,
    ) : LuaSymType()

    class VarRef(
        val local: Int,
    ) : LuaSymType()

    class ClassRef(
        val name: String,
        val args: List<LuaSymType>,
    ) : LuaSymType()

    class Generic(
        val name: String,
    ) : LuaSymType()

    class Union(
        val members: List<LuaSymType>,
    ) : LuaSymType()

    /** Hole: the export of module [module]. */
    class Require(
        val module: String,
    ) : LuaSymType()

    /** Hole: the global [name]; occurs where the file does not declare it, and as the root of a patch even where it does. */
    class Global(
        val name: String,
    ) : LuaSymType()

    /** Hole: field [name] of [base]. */
    class Field(
        val base: LuaSymType,
        val name: String,
    ) : LuaSymType()

    /** Hole: a non-constant index of [base]. */
    class Index(
        val base: LuaSymType,
    ) : LuaSymType()

    /** Hole: return slot [slot] of calling [callee] with [args]. */
    class Call(
        val callee: LuaSymType,
        val args: List<LuaSymType>,
        val slot: Int,
    ) : LuaSymType()

    /** Hole: return slot [slot] of `recv:name(args)`; [recv] occurs once and [args] excludes it. */
    class MethodCall(
        val recv: LuaSymType,
        val name: String,
        val args: List<LuaSymType>,
        val slot: Int,
    ) : LuaSymType()

    companion object {
        val UNKNOWN_REASONS: Set<String> =
            setOf("dynamic-require", "dynamic-index", "loop-var", "parameter", "vararg", "multi-return", "opaque")
    }
}
