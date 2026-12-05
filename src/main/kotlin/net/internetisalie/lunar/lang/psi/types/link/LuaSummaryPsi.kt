package net.internetisalie.lunar.lang.psi.types.link

import com.intellij.psi.DummyBlockType
import com.intellij.psi.PsiElement
import com.intellij.psi.util.PsiTreeUtil
import net.internetisalie.lunar.lang.psi.LuaArgs
import net.internetisalie.lunar.lang.psi.LuaAssignmentStatement
import net.internetisalie.lunar.lang.psi.LuaBinOp
import net.internetisalie.lunar.lang.psi.LuaBinOpExpr
import net.internetisalie.lunar.lang.psi.LuaElementTypes
import net.internetisalie.lunar.lang.psi.LuaExpr
import net.internetisalie.lunar.lang.psi.LuaExprList
import net.internetisalie.lunar.lang.psi.LuaExprStatement
import net.internetisalie.lunar.lang.psi.LuaFuncDecl
import net.internetisalie.lunar.lang.psi.LuaFuncName
import net.internetisalie.lunar.lang.psi.LuaGenericForStatement
import net.internetisalie.lunar.lang.psi.LuaIndexExpr
import net.internetisalie.lunar.lang.psi.LuaNameAndArgs
import net.internetisalie.lunar.lang.psi.LuaNameList
import net.internetisalie.lunar.lang.psi.LuaNameRef
import net.internetisalie.lunar.lang.psi.LuaNumericForStatement
import net.internetisalie.lunar.lang.psi.LuaPrefixExpr
import net.internetisalie.lunar.lang.psi.LuaTerminalExpr
import net.internetisalie.lunar.lang.psi.LuaUnOp
import net.internetisalie.lunar.lang.psi.LuaUnOpExpr
import net.internetisalie.lunar.lang.psi.LuaVar
import net.internetisalie.lunar.lang.psi.LuaVarList
import net.internetisalie.lunar.lang.psi.LuaVarOrExp
import net.internetisalie.lunar.lang.psi.LuaVarSuffix

/**
 * The one way the summarizer and `LuaDeclPaths` read PSI (design §3.2, Malformed code). The generated getters
 * that return a required child are `@NotNull` and log an error when a half-typed file lacks the child, which an
 * indexer must never do; every accessor here answers null instead, and both halves skip what they cannot read.
 * A parse error therefore degrades only the innermost unit that holds it.
 */
internal object LuaSummaryPsi {
    /** Parse-error recovery blocks: their statements are neither enumerated nor evaluated. */
    fun isSkipped(element: PsiElement): Boolean = element is DummyBlockType.DummyBlock

    private fun <T : PsiElement> child(
        element: PsiElement?,
        type: Class<T>,
    ): T? = element?.let { PsiTreeUtil.getChildOfType(it, type) }

    fun nameOf(element: PsiElement?): String? = child(element, LuaNameRef::class.java)?.text

    fun funcName(declaration: LuaFuncDecl): LuaFuncName? = child(declaration, LuaFuncName::class.java)

    fun varList(statement: LuaAssignmentStatement): List<LuaVar> =
        child(statement, LuaVarList::class.java)?.varList.orEmpty()

    fun exprs(statement: PsiElement): List<LuaExpr> = child(statement, LuaExprList::class.java)?.exprList.orEmpty()

    fun expr(statement: LuaExprStatement): LuaExpr? = child(statement, LuaExpr::class.java)

    fun indexExpr(suffix: LuaVarSuffix): LuaIndexExpr? = child(suffix, LuaIndexExpr::class.java)

    fun args(call: LuaNameAndArgs): LuaArgs? = child(call, LuaArgs::class.java)

    fun varOrExp(expr: PsiElement): LuaVarOrExp? = child(expr, LuaVarOrExp::class.java)

    fun prefix(expr: LuaPrefixExpr): LuaVarOrExp? = varOrExp(expr)

    fun unOp(expr: LuaUnOpExpr): String? = child(expr, LuaUnOp::class.java)?.text

    fun binOp(expr: LuaBinOpExpr): String? = child(expr, LuaBinOp::class.java)?.text

    fun operands(expr: LuaBinOpExpr): List<LuaExpr> = PsiTreeUtil.getChildrenOfTypeAsList(expr, LuaExpr::class.java)

    /** A write target `a.b` or `a["b"]` with a constant last key, the I13 `field` declaration. */
    fun isFieldTarget(target: LuaVar): Boolean {
        val index = target.varSuffixList.lastOrNull()?.let { indexExpr(it) } ?: return false
        return index.nameRef != null || (index.expr as? LuaTerminalExpr)?.string != null
    }

    fun loopVariable(statement: LuaNumericForStatement): PsiElement? =
        statement.node.findChildByType(LuaElementTypes.IDENTIFIER)?.psi

    fun loopNames(statement: LuaGenericForStatement): List<LuaNameRef> =
        child(statement, LuaNameList::class.java)?.nameRefList.orEmpty()
}
