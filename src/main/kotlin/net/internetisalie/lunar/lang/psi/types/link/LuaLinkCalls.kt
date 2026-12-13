package net.internetisalie.lunar.lang.psi.types.link

import org.jetbrains.annotations.TestOnly

/**
 * A call's arguments, self-inclusive (design §3.3 R4, Receiver alignment): [leading] values already
 * evaluated (a method call's receiver, a `__call` table), then the argument [terms] of [file] under [env].
 */
internal class LuaCallArgs(
    val file: LuaLinkFile?,
    val env: LuaGenericEnv,
    val leading: List<LuaLinkValue>,
    val terms: List<LuaSymType>,
) {
    fun withLeading(value: LuaLinkValue): LuaCallArgs = LuaCallArgs(file, env, listOf(value) + leading, terms)

    companion object {
        val NONE = LuaCallArgs(null, LuaGenericEnv.EMPTY, emptyList(), emptyList())
    }
}

/**
 * R4, call (design §3.3), with R5's binding through [LuaGenericBinder]. A recursion stack of `(table atom, slot)`
 * stops `__call` cycles as R3's stops inheritance cycles: a callable-table call already on the stack is the empty
 * value, and leaves the stack when it returns.
 */
internal class LuaLinkCalls(
    private val eval: LuaLinkEval,
) {
    private val tableStack = HashSet<String>()

    fun call(
        atom: LuaLinkAtom,
        slot: Int,
        args: LuaCallArgs,
    ): LuaLinkValue =
        when {
            atom is LuaLinkAtom.Node && atom.ref.kind == NodeKind.FUNCTION -> callFunction(atom, slot, args)
            atom is LuaLinkAtom.Class -> LuaLinkValue.of(atom)
            atom is LuaLinkAtom.Node -> callTable(atom, slot, args)
            atom is LuaLinkAtom.Prim -> LuaLinkValue.of(LuaLinkAtom.Unknown("call-of-${atom.kind}"))
            else -> LuaLinkValue.of(LuaLinkAtom.Unknown("call-of-unknown"))
        }

    fun callHole(
        file: LuaLinkFile,
        term: LuaSymType.Call,
        env: LuaGenericEnv,
    ): LuaLinkValue {
        val args = LuaCallArgs(file, env, emptyList(), term.args)
        return LuaLinkEval.union(eval.eval(file, term.callee, env).atoms.map { call(it, term.slot, args) })
    }

    fun methodHole(
        file: LuaLinkFile,
        term: LuaSymType.MethodCall,
        env: LuaGenericEnv,
    ): LuaLinkValue {
        val receiver = eval.eval(file, term.recv, env)
        val method =
            LuaLinkEval
                .union(receiver.atoms.map { eval.members.member(it, term.name) })
                .union(eval.patches.forField(file, term.recv, term.name))
        val args = LuaCallArgs(file, env, listOf(receiver), term.args)
        return LuaLinkEval.union(method.atoms.map { call(it, term.slot, args) })
    }

    private fun callFunction(
        atom: LuaLinkAtom.Node,
        slot: Int,
        args: LuaCallArgs,
    ): LuaLinkValue {
        val file = eval.fileOf(atom.ref) ?: return LuaLinkValue.EMPTY
        val function = file.summary.functions.getOrNull(atom.ref.local) ?: return LuaLinkValue.EMPTY
        val returned =
            (function.declaredReturns ?: function.inferredReturns).getOrNull(slot) ?: return LuaLinkValue.EMPTY
        val callee = LuaBindCallee(file, function)
        val result = eval.binder.bind(callee, args)
        if (result === LuaBindResult.NONE) return eval.eval(file, returned, atom.env)
        val mentioned = eval.binder.mentioned(file, returned)
        if (result.pending.any { it in mentioned }) return LuaLinkValue.EMPTY
        return instantiated(LuaLinkSite(file, atom.env), returned, result.bound.filterKeys { it in mentioned })
    }

    /** [returned] under [site]'s env shadowed by [bound]: once per combination of single atoms (R5, Monotone instantiation). */
    private fun instantiated(
        site: LuaLinkSite,
        returned: LuaSymType,
        bound: Map<String, LuaLinkValue>,
    ): LuaLinkValue {
        if (LuaLinkInstantiation.bindingCapped(bound)) eval.combinationCapHits++
        return LuaLinkEval.union(
            LuaLinkInstantiation.combinations(bound).map { eval.eval(site.file, returned, site.env.shadowedBy(it)) },
        )
    }

    private fun callTable(
        atom: LuaLinkAtom.Node,
        slot: Int,
        args: LuaCallArgs,
    ): LuaLinkValue {
        val guard = "${atom.key}\u0000$slot"
        if (!tableStack.add(guard)) return LuaLinkValue.EMPTY
        try {
            return callTableUnguarded(atom, slot, args)
        } finally {
            tableStack -= guard
        }
    }

    private fun callTableUnguarded(
        atom: LuaLinkAtom.Node,
        slot: Int,
        args: LuaCallArgs,
    ): LuaLinkValue {
        val instance = LuaLinkValue.of(eval.members.names(atom, HashSet()).map { LuaLinkAtom.Class(it, emptyList()) })
        val viaCall =
            eval.members
                .member(atom, "__call")
                .atoms
                .map { call(it, slot, args.withLeading(LuaLinkValue.of(atom))) }
        return eval.join(listOf(instance) + viaCall)
    }

    companion object {
        /** The combination cap of R5 (design §3.3, Monotone instantiation); lowered only by tests. */
        @TestOnly
        @Volatile
        internal var combinationCap: Int = LuaLinkInstantiation.MAX_COMBINATIONS
    }
}
