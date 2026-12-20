package net.internetisalie.lunar.lang.psi.types

import com.intellij.psi.PsiComment
import com.intellij.psi.PsiElement
import com.intellij.psi.PsiFile
import com.intellij.psi.PsiWhiteSpace
import com.intellij.psi.util.PsiTreeUtil
import net.internetisalie.lunar.lang.psi.LuaAssignmentStatement
import net.internetisalie.lunar.lang.psi.LuaBlock
import net.internetisalie.lunar.lang.psi.LuaCommentOwner
import net.internetisalie.lunar.lang.psi.LuaExprList
import net.internetisalie.lunar.lang.psi.LuaLocalVarDecl
import net.internetisalie.lunar.lang.psi.LuaTableConstructor
import net.internetisalie.lunar.luacats.lang.psi.LuaCatsComment

/**
 * Which LuaCATS comments a declaration hosts. The type engine and the TYPE-25 summarizer both attach a comment
 * to a declaration through these functions, so a comment applies to the same element in both.
 */
internal object LuaCatsHosting {
    fun getAllCatsComments(o: PsiElement): List<LuaCatsComment> {
        val result = mutableListOf<LuaCatsComment>()
        var current: PsiElement? = o.prevSibling
        while (current != null) {
            val typeStr = current.node.elementType.toString()
            val isCats = current is LuaCatsComment || typeStr.contains("LUACATS") || typeStr.contains("COMMENT")
            if (isCats) {
                val comment =
                    if (current is LuaCatsComment) {
                        current
                    } else {
                        PsiTreeUtil.findChildOfType(
                            current,
                            LuaCatsComment::class.java,
                        )
                    }
                if (comment != null) result.add(comment)
            } else if (current is PsiWhiteSpace || current is PsiComment) {
                // Skip
            } else {
                break
            }
            current = current.prevSibling
        }
        return result.reversed()
    }

    /**
     * BUG-427: the comments belonging to a function EXPRESSION, which owns none of its own.
     *
     * `---@param n number` above `count = function(n) end` is a sibling of the *assignment*, not of
     * the function, so [getAllCatsComments]' prev-sibling walk starts inside the statement and finds
     * nothing. The declaration form `function count(n) end` never had this problem, which is why
     * only the assignment form resolved with `fun(n: unknown)`.
     *
     * Restricted to a lone right-hand side. With several expressions there is no way to tell which
     * one a `@param` was written for, and guessing the first would attach a contract to code nobody
     * annotated.
     */
    fun enclosingStatementCats(element: PsiElement): List<LuaCatsComment> {
        var statement: PsiElement? = element.parent
        while (statement != null && statement !is LuaAssignmentStatement && statement !is LuaLocalVarDecl) {
            if (statement is LuaBlock || statement is PsiFile) return emptyList()
            statement = statement.parent
        }
        val expressions =
            when (statement) {
                is LuaAssignmentStatement -> statement.exprList.exprList
                is LuaLocalVarDecl -> statement.exprList?.exprList ?: emptyList()
                else -> return emptyList()
            }
        val sole = expressions.singleOrNull() ?: return emptyList()
        if (!PsiTreeUtil.isAncestor(sole, element, false)) return emptyList()
        return statementCats(statement)
    }

    /**
     * The LuaCATS comments attached to a statement.
     *
     * `LuaLocalVarDecl` is a [LuaCommentOwner] and answers directly. `LuaAssignmentStatement` is
     * **not** — it is a bare `LuaStatement` — and its comment is frequently a sibling of an
     * *ancestor* rather than of the statement itself, so a flat prev-sibling walk finds nothing.
     * Climbing is what `LuaPsiImplUtil.getCatsComment` does for comment owners, with the same
     * ownership rule reproduced here: stop as soon as something else sits before us, because a
     * comment above *that* belongs to it.
     */
    fun statementCats(statement: PsiElement): List<LuaCatsComment> {
        (statement as? LuaCommentOwner)?.catsComment?.let { return listOf(it) }
        var current: PsiElement? = statement
        while (current != null && current !is PsiFile) {
            val found = getAllCatsComments(current)
            if (found.isNotEmpty()) return found
            if (current.prevSibling != null) return emptyList()
            current = current.parent
        }
        return emptyList()
    }

    /**
     * BUG-557: an assignment takes the nearest annotation; `@class` blocks above it only declare. Only the last
     * comment with a `@type` or `@class` tag is applied.
     */
    fun assignmentCats(statement: LuaAssignmentStatement): LuaCatsComment? =
        getAllCatsComments(statement).lastOrNull { it.typeTagList.isNotEmpty() || it.classTagList.isNotEmpty() }

    /** A local's comment hosts a `@class` when it has one and no `@type`, which `injectTypeAnnotation` reads first. */
    fun hostsClass(cats: LuaCatsComment): Boolean = cats.typeTagList.isEmpty() && cats.classTagList.isNotEmpty()

    /**
     * BUG-165: [element] is the table constructor a `@class` host local is declared with, the class's own table
     * (BUG-558), not an instance of any class. LuaLS's `missing-fields` skips a class's bound table the same way.
     */
    fun isClassHostTable(element: PsiElement): Boolean {
        if (element !is LuaTableConstructor) return false
        val decl = (element.parent as? LuaExprList)?.parent as? LuaLocalVarDecl ?: return false
        return decl.catsComment?.let(::hostsClass) == true
    }

    /** The comments a function owner (a declaration or a function expression) takes its `@param`/`@return`/`@generic` from. */
    fun functionCats(element: PsiElement): List<LuaCatsComment> =
        (element as? LuaCommentOwner)?.catsComment?.let { listOf(it) }
            ?: getAllCatsComments(element).ifEmpty { enclosingStatementCats(element) }
}
