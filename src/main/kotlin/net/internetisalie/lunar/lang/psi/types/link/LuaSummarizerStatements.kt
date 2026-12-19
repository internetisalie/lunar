package net.internetisalie.lunar.lang.psi.types.link

import com.intellij.psi.PsiComment
import com.intellij.psi.PsiElement
import com.intellij.psi.PsiWhiteSpace
import com.intellij.psi.util.PsiTreeUtil
import net.internetisalie.lunar.lang.psi.LuaAssignmentStatement
import net.internetisalie.lunar.lang.psi.LuaBlock
import net.internetisalie.lunar.lang.psi.LuaDoStatement
import net.internetisalie.lunar.lang.psi.LuaElementTypes
import net.internetisalie.lunar.lang.psi.LuaExpr
import net.internetisalie.lunar.lang.psi.LuaExprStatement
import net.internetisalie.lunar.lang.psi.LuaFinalStatement
import net.internetisalie.lunar.lang.psi.LuaFuncDecl
import net.internetisalie.lunar.lang.psi.LuaFuncDef
import net.internetisalie.lunar.lang.psi.LuaGenericForStatement
import net.internetisalie.lunar.lang.psi.LuaGlobalFuncDecl
import net.internetisalie.lunar.lang.psi.LuaGlobalVarDecl
import net.internetisalie.lunar.lang.psi.LuaIfStatement
import net.internetisalie.lunar.lang.psi.LuaLocalFuncDecl
import net.internetisalie.lunar.lang.psi.LuaLocalVarDecl
import net.internetisalie.lunar.lang.psi.LuaNumericForStatement
import net.internetisalie.lunar.lang.psi.LuaParList
import net.internetisalie.lunar.lang.psi.LuaRepeatStatement
import net.internetisalie.lunar.lang.psi.LuaVar
import net.internetisalie.lunar.lang.psi.LuaWhileStatement
import net.internetisalie.lunar.lang.psi.types.LuaCatsHosting
import net.internetisalie.lunar.luacats.lang.psi.LuaCatsArgType
import net.internetisalie.lunar.luacats.lang.psi.LuaCatsComment
import net.internetisalie.lunar.luacats.lang.psi.LuaCatsDeclarations

/** The syntax of a function the walk is about to enter. */
internal class LuaFunctionSite(
    val element: PsiElement,
    val parList: LuaParList?,
    val body: LuaBlock?,
    val self: LuaSymType?,
    val selfClass: String?,
)

/** The statement half of the one walk (design §3.2). */
internal class LuaSummarizerStatements(
    private val state: LuaWalkState,
) {
    private val raw get() = state.raw
    private val expressions get() = state.expressions

    private class Frame(
        val site: LuaFunctionSite,
        val cats: List<LuaCatsComment>,
        val function: LuaRawFunction,
        val scope: LuaWalkScope,
    )

    fun block(
        block: LuaBlock,
        scope: LuaWalkScope,
    ) {
        var child = block.firstChild
        while (child != null) {
            blockChild(child, scope)
            child = child.nextSibling
        }
    }

    private fun blockChild(
        child: PsiElement,
        scope: LuaWalkScope,
    ) {
        when {
            child is PsiWhiteSpace -> {}
            child is PsiComment || child is LuaCatsComment -> state.collect(child)
            LuaSummaryPsi.isSkipped(child) -> state.collectInError(child)
            child is LuaFinalStatement -> returnStatement(child, scope)
            else -> statement(child, scope)
        }
    }

    private fun nested(
        block: LuaBlock?,
        scope: LuaWalkScope,
    ) {
        block?.let { block(it, scope.block()) }
    }

    private fun returnStatement(
        statement: LuaFinalStatement,
        scope: LuaWalkScope,
    ) {
        val exprs = statement.exprList?.exprList.orEmpty()
        val enclosing = scope.enclosingFunction()
        if (enclosing == null) {
            raw.export += exprs.firstOrNull()?.let { expressions.ev(it, scope) } ?: LuaSymType.Prim("nil")
            exprs.drop(1).forEach { expressions.ev(it, scope) }
            return
        }
        val function = raw.functions[enclosing]
        if (exprs.isEmpty()) function.slot(0) += LuaSymType.Prim("nil")
        exprs.forEachIndexed { i, expr -> function.slot(i) += expressions.ev(expr, scope) }
    }

    private fun statement(
        statement: PsiElement,
        scope: LuaWalkScope,
    ) {
        state.collectOwn(statement)
        when (statement) {
            is LuaLocalVarDecl -> localVar(statement, scope)
            is LuaLocalFuncDecl -> localFunction(statement, scope)
            is LuaAssignmentStatement -> assignment(statement, scope)
            is LuaFuncDecl -> funcDecl(statement, scope)
            is LuaGlobalFuncDecl -> globalFunction(statement, scope)
            is LuaGlobalVarDecl -> globalVar(statement, scope)
            is LuaExprStatement -> expressions.ev(LuaSummaryPsi.expr(statement), scope)
            else -> compound(statement, scope)
        }
    }

    private fun compound(
        statement: PsiElement,
        scope: LuaWalkScope,
    ) {
        when (statement) {
            is LuaIfStatement -> {
                statement.exprList.forEach { expressions.ev(it, scope) }
                statement.getBlockList().forEach { nested(it, scope) }
            }
            is LuaDoStatement -> nested(body(statement), scope)
            is LuaWhileStatement -> {
                expressions.ev(statement.expr, scope)
                nested(body(statement), scope)
            }
            is LuaRepeatStatement -> nested(body(statement), scope)
            is LuaNumericForStatement -> numericFor(statement, scope)
            is LuaGenericForStatement -> genericFor(statement, scope)
        }
    }

    private fun numericFor(
        statement: LuaNumericForStatement,
        scope: LuaWalkScope,
    ) {
        statement.exprList.forEach { expressions.ev(it, scope) }
        val inner = scope.block()
        LuaSummaryPsi
            .loopVariable(
                statement,
            )?.let { inner.vars[it.text] = state.variableWith(LuaSymType.Prim("number")) }
        body(statement)?.let { block(it, inner) }
    }

    private fun genericFor(
        statement: LuaGenericForStatement,
        scope: LuaWalkScope,
    ) {
        LuaSummaryPsi.exprs(statement).forEach { expressions.ev(it, scope) }
        val inner = scope.block()
        LuaSummaryPsi.loopNames(statement).forEach {
            inner.vars[it.text] =
                state.variableWith(LuaSymType.Unknown("loop-var"))
        }
        body(statement)?.let { block(it, inner) }
    }

    fun body(element: PsiElement): LuaBlock? = PsiTreeUtil.getChildOfType(element, LuaBlock::class.java)

    /** Values for [count] targets from [exprs]; targets past the last call read its later return slots. */
    private fun slotValues(
        exprs: List<LuaExpr>,
        count: Int,
        scope: LuaWalkScope,
    ): List<LuaSymType?> {
        val values = exprs.map { expressions.ev(it, scope) }
        val last = values.lastOrNull()
        return (0 until count).map { i ->
            values.getOrNull(i) ?: when {
                i < values.size -> null
                last is LuaSymType.Call -> LuaSymType.Call(last.callee, last.args, i - values.size + 1)
                last is LuaSymType.MethodCall ->
                    LuaSymType.MethodCall(
                        last.recv,
                        last.name,
                        last.args,
                        i - values.size + 1,
                    )
                else -> null
            }
        }
    }

    /** Chunk-level names only: a declaration inside a function body has no path. */
    private fun registerNames(
        kind: String,
        owners: List<PsiElement>,
        scope: LuaWalkScope,
    ) {
        if (scope.enclosingFunction() != null) return
        owners.forEach { owner -> LuaSummaryPsi.nameOf(owner)?.let { state.declare(kind, it, owner) } }
    }

    private fun compact(text: String): String = text.filterNot { it.isWhitespace() }

    private fun localVar(
        statement: LuaLocalVarDecl,
        scope: LuaWalkScope,
    ) {
        declareNames(statement.attNameList, LuaSummaryPsi.exprs(statement), scope)
    }

    /** `local a, b = ...`: each name is a fresh variable, the first one typed by a hosted comment. */
    private fun declareNames(
        names: List<PsiElement>,
        exprs: List<LuaExpr>,
        scope: LuaWalkScope,
    ) {
        registerNames("local", names, scope)
        val values = slotValues(exprs, names.size, scope)
        val cats = (names.firstOrNull()?.parent as? LuaLocalVarDecl)?.catsComment?.also { state.hosted += it }
        names.forEachIndexed { i, attName ->
            val name = LuaSummaryPsi.nameOf(attName) ?: return@forEachIndexed
            val variable = raw.newVar()
            val value = if (i == 0 && cats != null) state.annotations.annotate(cats, values[i], scope) else values[i]
            value?.let { raw.vars[variable].writes += it }
            scope.vars[name] = variable
            state.bind(attName, LuaSymType.VarRef(variable))
        }
    }

    private fun localFunction(
        statement: LuaLocalFuncDecl,
        scope: LuaWalkScope,
    ) {
        val name = LuaSummaryPsi.nameOf(statement) ?: return
        registerNames("local", listOf(statement), scope)
        val variable = raw.newVar()
        scope.vars[name] = variable
        val function = function(LuaFunctionSite(statement, statement.parList, body(statement), null, null), scope)
        raw.vars[variable].writes += function
        state.bind(statement, function)
    }

    private fun globalFunction(
        statement: LuaGlobalFuncDecl,
        scope: LuaWalkScope,
    ) {
        val name = LuaSummaryPsi.nameOf(statement) ?: return
        registerNames("global", listOf(statement), scope)
        val function = function(LuaFunctionSite(statement, statement.parList, body(statement), null, null), scope)
        raw.vars[state.globalVar(name)].writes += function
        state.bind(statement, function)
    }

    private fun globalVar(
        statement: LuaGlobalVarDecl,
        scope: LuaWalkScope,
    ) {
        val names = statement.attNameList
        registerNames("global", names, scope)
        val values = slotValues(LuaSummaryPsi.exprs(statement), names.size, scope)
        names.forEachIndexed { i, attName ->
            val name = LuaSummaryPsi.nameOf(attName) ?: return@forEachIndexed
            val variable = state.globalVar(name)
            raw.vars[variable].writes += values[i] ?: LuaSymType.Prim("nil")
            state.bind(attName, LuaSymType.VarRef(variable))
        }
    }

    private fun assignment(
        statement: LuaAssignmentStatement,
        scope: LuaWalkScope,
    ) {
        val targets = LuaSummaryPsi.varList(statement)
        targets.filter { LuaSummaryPsi.isFieldTarget(it) }.forEach { state.declare("field", compact(it.text), it) }
        val values = slotValues(LuaSummaryPsi.exprs(statement), targets.size, scope)
        val cats = LuaCatsHosting.assignmentCats(statement)?.also { state.hosted += it }
        val typed = cats?.typeTagList?.isNotEmpty() == true
        targets.forEachIndexed { i, target ->
            var value = values[i] ?: LuaSymType.Unknown("multi-return")
            if (i == 0 && cats != null) value = state.annotations.annotate(cats, value, scope) ?: value
            if (i == 0 && typed) declareTo(target, value, scope) else assignTo(target, value, scope)
            state.bind(target, value)
        }
    }

    /** I8: a `---@type` field write declares the field, so a later write adds nothing to it. */
    private fun declareTo(
        target: LuaVar,
        value: LuaSymType,
        scope: LuaWalkScope,
    ) {
        if (target.varSuffixList.isEmpty()) {
            assignTo(target, value, scope)
            return
        }
        val (base, key) = expressions.writeTarget(target, scope)
        if (key != null) {
            state.writes.declaredFieldWrite(base, key, value)
        } else {
            state.writes.fieldWrite(base, null, value)
        }
    }

    private fun assignTo(
        target: LuaVar,
        value: LuaSymType,
        scope: LuaWalkScope,
    ) {
        val name = target.nameRef
        if (target.varSuffixList.isEmpty() && name != null) {
            raw.vars[scope.lookup(name.text) ?: state.globalVar(name.text)].writes += value
            return
        }
        val (base, key) = expressions.writeTarget(target, scope)
        state.writes.fieldWrite(base, key, value)
    }

    private fun funcDecl(
        statement: LuaFuncDecl,
        scope: LuaWalkScope,
    ) {
        val funcName = LuaSummaryPsi.funcName(statement) ?: return
        val rootName = LuaSummaryPsi.nameOf(funcName) ?: return
        state.declare("func", compact(funcName.text), statement)
        val keys =
            funcName.funcNamePropertyList.mapNotNull { LuaSummaryPsi.nameOf(it) } +
                listOfNotNull(LuaSummaryPsi.nameOf(funcName.funcNameMethod))
        if (keys.isEmpty()) plainFuncDecl(statement, rootName, scope) else memberFuncDecl(statement, keys, scope)
    }

    private fun plainFuncDecl(
        statement: LuaFuncDecl,
        name: String,
        scope: LuaWalkScope,
    ) {
        val target = scope.lookup(name) ?: state.globalVar(name)
        val function = function(LuaFunctionSite(statement, statement.parList, body(statement), null, null), scope)
        raw.vars[target].writes += function
        state.bind(statement, function)
    }

    private fun memberFuncDecl(
        statement: LuaFuncDecl,
        keys: List<String>,
        scope: LuaWalkScope,
    ) {
        val rootName = LuaSummaryPsi.nameOf(LuaSummaryPsi.funcName(statement)) ?: return
        var base = state.nameTerm(rootName, scope)
        keys.dropLast(1).forEach { base = LuaSymType.Field(base, it) }
        val isMethod = LuaSummaryPsi.funcName(statement)?.funcNameMethod != null
        val selfClass = if (isMethod && keys.size == 1) rootName else null
        val site = LuaFunctionSite(statement, statement.parList, body(statement), base.takeIf { isMethod }, selfClass)
        val function = function(site, scope)
        state.bind(statement, function)
        state.writes.fieldWrite(base, keys.last(), function)
    }

    /** Enters a function: its parameters, `self`, declared returns, then its body. */
    fun function(
        site: LuaFunctionSite,
        scope: LuaWalkScope,
    ): LuaSymType {
        val offset = site.element.textRange.startOffset
        val id = raw.newFunction(offset)
        val function = raw.functions[id]
        function.implicitSelf = site.self != null
        if (site.element is LuaFuncDef) state.collectOwn(site.element)
        val cats = LuaCatsHosting.functionCats(site.element)
        function.paramTagged = isParamTagged(cats)
        function.generics = cats.flatMap { LuaCatsDeclarations.genericParameters(it).map { generic -> generic.name } }
        val frame =
            Frame(site, cats, function, scope.functionBody(id, function.generics.associateWith { functionScope(id) }))
        function.bounds = genericBounds(frame)
        bindParams(frame)
        bindSelf(frame)
        declareReturns(frame)
        site.body?.let { block(it, frame.scope) }
        return LuaSymType.FunctionRef(id)
    }

    /** BUG-151: each `@generic` name's `: Bound`, last tag wins as in `genericParameters`; null when it has none. */
    private fun genericBounds(frame: Frame): List<LuaSymType?> {
        val typeScope = state.annotations.scopeOf(frame.scope.allGenerics(), frame.site.selfClass)
        val bounds =
            frame.cats
                .flatMap { it.genericTagList }
                .flatMap { it.genericTypeParams?.genericTypeParamList.orEmpty() }
                .associate { it.argName.text to it.argType }
        return frame.function.generics.map { name -> bounds[name]?.let { state.annotations.readArg(it, typeScope) } }
    }

    private fun bindParams(frame: Frame) {
        val typeScope = state.annotations.scopeOf(frame.scope.allGenerics(), frame.site.selfClass)
        val tags = frame.cats.flatMap { it.paramTagList }.associateBy { it.argName?.text.orEmpty() }
        frame.site.parList?.nameList?.nameRefList?.forEach { param ->
            val tag = tags[param.text]
            val declared = tag?.let { state.annotations.readArg(it.argType, typeScope) }
            val optional = tag?.let(LuaCatsDeclarations::isOptionalParam) == true
            frame.function.params += LuaSymParam(param.text, declared, optional)
            frame.scope.vars[param.text] = state.variableWith(declared ?: LuaSymType.Unknown("parameter"))
        }
        if (hasVararg(frame.site.parList)) frame.function.params += LuaSymParam("...", null)
        frame.function.declaredSignature = frame.function.params.any { it.type != null }
    }

    /** BUG-38's rule: `---@param` tags and no `@overload`, whose signatures the engines do not model. */
    private fun isParamTagged(cats: List<LuaCatsComment>): Boolean =
        cats.any { it.paramTagList.isNotEmpty() } && cats.none { it.overloadTagList.isNotEmpty() }

    /** The grammar keeps `...` outside `nameList`, as a bare child of the parameter list. */
    private fun hasVararg(parList: LuaParList?): Boolean =
        parList?.node?.findChildByType(LuaElementTypes.ELLIPSIS) != null

    private fun bindSelf(frame: Frame) {
        val self = frame.site.self ?: return
        val variable = state.variableWith(self)
        state.selfVars += variable
        frame.scope.vars["self"] = variable
    }

    /** `---@return self` is the class when the method names one (`function C:m`), else the receiver term. */
    private fun declareReturns(frame: Frame) {
        val descriptors = frame.cats.flatMap { it.returnTagList }.flatMap { it.returnTypeDescriptorList }
        if (descriptors.isEmpty()) return
        val typeScope = state.annotations.scopeOf(frame.scope.allGenerics(), frame.site.selfClass)
        val receiver = frame.site.self.takeIf { frame.site.selfClass == null }
        frame.function.declaredReturns =
            descriptors.map { descriptor ->
                val arg = PsiTreeUtil.getChildOfType(descriptor, LuaCatsArgType::class.java)
                if (arg?.text?.trim() == "self" &&
                    receiver != null
                ) {
                    receiver
                } else {
                    state.annotations.readArg(arg, typeScope)
                }
            }
    }
}
