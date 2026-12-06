package net.internetisalie.lunar.lang.psi.types.link

import com.intellij.psi.PsiComment
import com.intellij.psi.PsiElement
import com.intellij.psi.util.PsiTreeUtil
import net.internetisalie.lunar.luacats.lang.psi.LuaCatsComment
import net.internetisalie.lunar.luacats.lang.psi.LuaCatsDeclarations
import java.util.Collections
import java.util.IdentityHashMap

/** A lexical scope of the walk: names to raw variable indices, with the function and generics it opens. */
internal class LuaWalkScope(
    private val parent: LuaWalkScope?,
    private val function: Int?,
    private val generics: Map<String, String>,
) {
    val vars = HashMap<String, Int>()

    fun lookup(name: String): Int? = vars[name] ?: parent?.lookup(name)

    fun enclosingFunction(): Int? = function ?: parent?.enclosingFunction()

    /** The type parameters in scope, each with its declaring scope; an inner declaration shadows an outer one. */
    fun allGenerics(): Map<String, String> = (parent?.allGenerics() ?: emptyMap()) + generics

    fun block(): LuaWalkScope = LuaWalkScope(this, null, emptyMap())

    fun functionBody(
        function: Int,
        generics: Map<String, String>,
    ): LuaWalkScope = LuaWalkScope(this, function, generics)
}

/**
 * I5: a direct member write rooted at a global the file has no table for (`function C:m`, `C.x = v`, `self.x = v`);
 * whether it is a class part is decided after the walk.
 */
internal class LuaPendingPart(
    val name: String,
    val key: String,
    val function: LuaSymType,
    /** What the write is if `name` turns out not to be a class: a `pg:` patch, decided at the write. */
    val patch: LuaSummaryPatch,
)

/** The state one walk shares between its statement and expression halves. */
internal class LuaWalkState {
    val raw = LuaRawSummary()
    val statements = LuaSummarizerStatements(this)
    val expressions = LuaSummarizerExpressions(this)
    val writes = LuaSummaryWrites(this)
    val annotations = LuaSummaryAnnotations(this)

    /** The LuaCATS comments a hosting site applied; every other collected comment is a bare tag. */
    val hosted: MutableSet<LuaCatsComment> = Collections.newSetFromMap(IdentityHashMap())
    val collected = mutableListOf<LuaCatsComment>()
    val classHeads = HashSet<String>()
    val selfVars = HashSet<Int>()
    val pending = mutableListOf<LuaPendingPart>()

    /** Every declaration the walk registered, in registration order. */
    val declared = mutableListOf<Pair<String, PsiElement>>()
    private val declarationCounts = HashMap<String, Int>()
    private val seen: MutableSet<LuaCatsComment> = Collections.newSetFromMap(IdentityHashMap())
    private val declaredPaths: MutableMap<PsiElement, String> = IdentityHashMap()

    fun table(term: LuaSymType.TableRef): LuaRawTable = raw.tables[term.local]

    fun variable(index: Int): LuaRawVar = raw.vars[index]

    /** The variable for a global [name], created on first mention. */
    fun globalVar(name: String): Int = raw.globals.getOrPut(name) { raw.newVar() }

    fun variableWith(vararg initial: LuaSymType): Int = raw.newVar().also { raw.vars[it].writes += initial }

    /** A name read: the local variable when in scope, else the global hole. */
    fun nameTerm(
        name: String,
        scope: LuaWalkScope,
    ): LuaSymType = scope.lookup(name)?.let { LuaSymType.VarRef(it) } ?: LuaSymType.Global(name)

    fun collect(element: PsiElement) {
        val cats = element as? LuaCatsComment ?: element.firstChild as? LuaCatsComment ?: return
        if (!seen.add(cats)) return
        collected += cats
        cats.classTagList.forEach { classHeads += LuaCatsDeclarations.classHeadName(it) }
    }

    /** The comments that are direct children of [element] (a statement, function expression or table constructor). */
    fun collectOwn(element: PsiElement?) {
        var child = element?.firstChild
        while (child != null) {
            if (child is PsiComment || child is LuaCatsComment) collect(child)
            child = child.nextSibling
        }
    }

    /** A parse-error node: its comments are collected, its statements are not evaluated. */
    fun collectInError(element: PsiElement) {
        PsiTreeUtil.findChildrenOfType(element, LuaCatsComment::class.java).forEach {
            if (it.parent !is LuaCatsComment) collect(it)
        }
    }

    /**
     * I13: registers the next path of [kind] and [text] for [element] on entering it, before its value is
     * evaluated, so paths follow the walk's order; [bind] sets the value. [LuaDeclPaths] returns this same list.
     */
    fun declare(
        kind: String,
        text: String,
        element: PsiElement,
    ) {
        val key = "$kind:$text"
        val n = declarationCounts.getOrDefault(key, 0)
        declarationCounts[key] = n + 1
        val path = "$key#$n"
        declared += path to element
        declaredPaths[element] = path
        raw.declarations[path] = LuaSymType.Unknown("opaque")
    }

    fun bind(
        element: PsiElement,
        value: LuaSymType,
    ) {
        declaredPaths[element]?.let { raw.declarations[it] = value }
    }
}
