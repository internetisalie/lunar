package net.internetisalie.lunar.lang.psi.types.link

import net.internetisalie.lunar.lang.psi.LuaBinOpExpr
import net.internetisalie.lunar.lang.psi.LuaExpr
import net.internetisalie.lunar.lang.psi.LuaFuncCall
import net.internetisalie.lunar.lang.psi.LuaFuncDef
import net.internetisalie.lunar.lang.psi.LuaIndexExpr
import net.internetisalie.lunar.lang.psi.LuaNameAndArgs
import net.internetisalie.lunar.lang.psi.LuaPrefixExpr
import net.internetisalie.lunar.lang.psi.LuaTableConstructor
import net.internetisalie.lunar.lang.psi.LuaTerminalExpr
import net.internetisalie.lunar.lang.psi.LuaUnOpExpr
import net.internetisalie.lunar.lang.psi.LuaVar
import net.internetisalie.lunar.lang.psi.LuaVarOrExp

/** The expression half of the one walk (design §3.2, rules I1 to I3, I6 and I10). */
internal class LuaSummarizerExpressions(
    private val state: LuaWalkState,
) {
    private val raw get() = state.raw

    fun ev(
        expr: LuaExpr?,
        scope: LuaWalkScope,
    ): LuaSymType =
        when (expr) {
            null -> LuaSymType.Unknown("opaque")
            is LuaTerminalExpr -> terminal(expr)
            is LuaFuncDef ->
                state.statements.function(
                    LuaFunctionSite(expr, expr.parList, state.statements.body(expr), null, null),
                    scope,
                )
            is LuaTableConstructor -> table(expr, scope)
            is LuaBinOpExpr -> binop(expr, scope)
            is LuaUnOpExpr -> {
                expr.expr?.let { ev(it, scope) }
                LuaSymType.Prim(if (LuaSummaryPsi.unOp(expr) == "not") "boolean" else "number")
            }
            is LuaFuncCall -> funcCall(expr, scope)
            is LuaPrefixExpr -> LuaSummaryPsi.prefix(expr)?.let { varOrExp(it, scope) } ?: LuaSymType.Unknown("opaque")
            else -> LuaSymType.Unknown("opaque")
        }

    private fun terminal(expr: LuaTerminalExpr): LuaSymType {
        val text = expr.text
        return when {
            text == "nil" -> LuaSymType.Prim("nil")
            text == "true" || text == "false" -> LuaSymType.Prim("boolean")
            expr.number != null -> LuaSymType.Prim("number")
            expr.string != null -> LuaSymType.Prim("string")
            text == "..." -> LuaSymType.Unknown("vararg")
            else -> LuaSymType.Unknown("opaque")
        }
    }

    private fun table(
        expr: LuaTableConstructor,
        scope: LuaWalkScope,
    ): LuaSymType {
        val id = raw.newTable(expr.textRange.startOffset)
        val table = raw.tables[id]
        state.collectOwn(expr)
        state.collectOwn(expr.fieldList)
        expr.fieldList?.fieldList?.forEach { field ->
            val exprs = field.exprList
            val identifier = field.identifier
            when {
                identifier != null -> table.field(identifier.text) += ev(exprs.lastOrNull(), scope)
                exprs.size == 2 -> keyedField(table, exprs, scope)
                exprs.size == 1 -> table.index += ev(exprs[0], scope)
                else -> exprs.forEach { ev(it, scope) }
            }
        }
        return LuaSymType.TableRef(id)
    }

    private fun keyedField(
        table: LuaRawTable,
        exprs: List<LuaExpr>,
        scope: LuaWalkScope,
    ) {
        val key = (exprs[0] as? LuaTerminalExpr)?.takeIf { it.string != null }?.let { unquote(it.text) }
        val value = ev(exprs[1], scope)
        if (key != null) table.field(key) += value else table.index += value
    }

    private fun binop(
        expr: LuaBinOpExpr,
        scope: LuaWalkScope,
    ): LuaSymType {
        val operands = LuaSummaryPsi.operands(expr)
        val left = ev(operands.firstOrNull(), scope)
        val right = ev(operands.getOrNull(1), scope)
        return when (LuaSummaryPsi.binOp(expr)) {
            "or" -> LuaSymType.Union(listOf(left, right))
            "and" -> right
            ".." -> LuaSymType.Prim("string")
            "==", "~=", "<", "<=", ">", ">=" -> LuaSymType.Prim("boolean")
            else -> LuaSymType.Prim("number")
        }
    }

    private fun funcCall(
        expr: LuaFuncCall,
        scope: LuaWalkScope,
    ): LuaSymType {
        val callee = LuaSummaryPsi.varOrExp(expr) ?: return LuaSymType.Unknown("opaque")
        var base = varOrExp(callee, scope)
        val calleeName = callee.text.substringAfterLast('.')
        expr.nameAndArgsList.forEachIndexed { i, nameAndArgs ->
            val classForm = if (i == 0 && calleeName in CLASS_FUNCTIONS) classCall(nameAndArgs, scope) else null
            base = classForm ?: call(base, nameAndArgs, scope)
        }
        return base
    }

    private fun varOrExp(
        node: LuaVarOrExp,
        scope: LuaWalkScope,
    ): LuaSymType {
        val variable = node.`var` ?: return ev(node.expr, scope)
        var base = variableRoot(variable, scope)
        variable.varSuffixList.forEach { suffix ->
            suffix.nameAndArgsList.forEach { base = call(base, it, scope) }
            base = index(base, LuaSummaryPsi.indexExpr(suffix), scope)
        }
        return base
    }

    private fun variableRoot(
        variable: LuaVar,
        scope: LuaWalkScope,
    ): LuaSymType = variable.nameRef?.let { state.nameTerm(it.text, scope) } ?: ev(variable.expr, scope)

    /** The table and key a write to [target] lands on: calls and indexes before the last suffix are evaluated. */
    fun writeTarget(
        target: LuaVar,
        scope: LuaWalkScope,
    ): Pair<LuaSymType, String?> {
        var base = variableRoot(target, scope)
        val suffixes = target.varSuffixList
        suffixes.forEachIndexed { i, suffix ->
            suffix.nameAndArgsList.forEach { base = call(base, it, scope) }
            if (i < suffixes.size - 1) base = index(base, LuaSummaryPsi.indexExpr(suffix), scope)
        }
        return base to suffixes.lastOrNull()?.let { LuaSummaryPsi.indexExpr(it) }?.let { keyOf(it) }
    }

    private fun keyOf(index: LuaIndexExpr): String? =
        index.nameRef?.text ?: (index.expr as? LuaTerminalExpr)?.takeIf { it.string != null }?.let { unquote(it.text) }

    private fun index(
        base: LuaSymType,
        index: LuaIndexExpr?,
        scope: LuaWalkScope,
    ): LuaSymType {
        val key = index?.let { keyOf(it) }
        if (key != null) return LuaSymType.Field(base, key)
        index?.expr?.let { ev(it, scope) }
        return LuaSymType.Index(base)
    }

    private fun callArguments(
        nameAndArgs: LuaNameAndArgs,
        scope: LuaWalkScope,
    ): List<LuaSymType> {
        val args = LuaSummaryPsi.args(nameAndArgs) ?: return emptyList()
        args.exprList?.exprList?.let { exprs ->
            return exprs.map {
                if (it is LuaTerminalExpr &&
                    it.string != null
                ) {
                    LuaSymType.Str(unquote(it.text))
                } else {
                    ev(it, scope)
                }
            }
        }
        return listOfNotNull(
            args.tableConstructor?.let {
                table(it, scope)
            },
            args.string?.let { LuaSymType.Str(unquote(it.text)) },
        )
    }

    private fun requireLiteral(nameAndArgs: LuaNameAndArgs): String? {
        val args = LuaSummaryPsi.args(nameAndArgs) ?: return null
        return args.string?.text
            ?: (args.exprList?.exprList?.firstOrNull() as? LuaTerminalExpr)?.takeIf { it.string != null }?.text
    }

    private fun call(
        base: LuaSymType,
        nameAndArgs: LuaNameAndArgs,
        scope: LuaWalkScope,
    ): LuaSymType {
        val args = callArguments(nameAndArgs, scope)
        val method = LuaSummaryPsi.nameOf(nameAndArgs.methodExpr)
        if (method != null && method in EXTEND_METHODS) return inheriting(nameAndArgs.textRange.startOffset, base)
        if (method != null) return LuaSymType.MethodCall(base, method, args, 0)
        if (state.writes.isSetmetatable(base) && args.size >= 2) {
            state.writes.tablesOf(args[0]).forEach { it.bases += LuaSymType.Field(args[1], "__index") }
            return args[0]
        }
        if (base is LuaSymType.Global && base.name == "require") {
            return requireLiteral(nameAndArgs)?.let { LuaSymType.Require(unquote(it)) }
                ?: LuaSymType.Unknown("dynamic-require")
        }
        return LuaSymType.Call(base, args, 0)
    }

    private fun inheriting(
        offset: Int,
        base: LuaSymType,
    ): LuaSymType {
        val id = raw.newTable(offset)
        raw.tables[id].bases += base
        raw.tables[id].nameFromBase = 0
        return LuaSymType.TableRef(id)
    }

    /**
     * `Class(Base)`, `class("Name", Base, { ... })`, `Class{ ... }` and `subClass(Base)`: a table inheriting the first
     * non-string, non-constructor argument. A table-constructor argument holds the class's members, so it is the
     * class table itself and is walked like any table.
     */
    private fun classCall(
        nameAndArgs: LuaNameAndArgs,
        scope: LuaWalkScope,
    ): LuaSymType? {
        if (nameAndArgs.methodExpr != null) return null
        val args = LuaSummaryPsi.args(nameAndArgs)
        var base: LuaSymType? = null
        var members: LuaSymType? = null
        args?.exprList?.exprList.orEmpty().filterNot { it is LuaTerminalExpr && it.string != null }.forEach { expr ->
            val value = ev(expr, scope)
            if (expr is LuaTableConstructor) {
                members = value
            } else if (base == null) {
                base = value
            }
        }
        args?.tableConstructor?.let { members = ev(it, scope) }
        val id = (members as? LuaSymType.TableRef)?.local ?: raw.newTable(nameAndArgs.textRange.startOffset)
        if (base != null) {
            raw.tables[id].bases += base
            raw.tables[id].nameFromBase = 0
        }
        return LuaSymType.TableRef(id)
    }

    private fun unquote(text: String): String =
        when {
            text.startsWith("[[") -> text.removePrefix("[[").removeSuffix("]]")
            text.length >= 2 -> text.substring(1, text.length - 1)
            else -> text
        }

    private companion object {
        val EXTEND_METHODS = setOf("extend", "derive", "inherit", "new_class", "subclass")
        val CLASS_FUNCTIONS = setOf("class", "Class", "subClass")
    }
}
