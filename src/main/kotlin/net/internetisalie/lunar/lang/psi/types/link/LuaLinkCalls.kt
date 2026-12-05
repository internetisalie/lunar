package net.internetisalie.lunar.lang.psi.types.link

/**
 * R4, call (design §3.3). TYPE-25-02 has no R5: a function's return is evaluated under its atom's own
 * env, so an unbound `Generic` is `Unknown("generic")`, and no argument is evaluated (Gap 2.5).
 */
internal class LuaLinkCalls(
    private val eval: LuaLinkEval,
) {
    fun call(
        atom: LuaLinkAtom,
        slot: Int,
    ): LuaLinkValue =
        when {
            atom is LuaLinkAtom.Node && atom.ref.kind == NodeKind.FUNCTION -> callFunction(atom, slot)
            atom is LuaLinkAtom.Class -> LuaLinkValue.of(atom)
            atom is LuaLinkAtom.Node -> callTable(atom, slot)
            atom is LuaLinkAtom.Prim -> LuaLinkValue.of(LuaLinkAtom.Unknown("call-of-${atom.kind}"))
            else -> LuaLinkValue.of(LuaLinkAtom.Unknown("call-of-unknown"))
        }

    /** `Call(c, args, i)`: the union over the callee's atoms. */
    fun callHole(
        file: LuaLinkFile,
        term: LuaSymType.Call,
        env: LuaGenericEnv,
    ): LuaLinkValue = LuaLinkEval.union(eval.eval(file, term.callee, env).atoms.map { call(it, term.slot) })

    /** `MethodCall(r, m, args, i)`: as `Call(Field(r, m), args, i)`, with `r` evaluated once. */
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
        return LuaLinkEval.union(method.atoms.map { call(it, term.slot) })
    }

    /** Slot [slot] of the declared returns if the function declares them, else of the inferred ones. */
    private fun callFunction(
        atom: LuaLinkAtom.Node,
        slot: Int,
    ): LuaLinkValue {
        val file = eval.fileOf(atom.ref) ?: return LuaLinkValue.EMPTY
        val function = file.summary.functions.getOrNull(atom.ref.local) ?: return LuaLinkValue.EMPTY
        val returned =
            (function.declaredReturns ?: function.inferredReturns).getOrNull(slot) ?: return LuaLinkValue.EMPTY
        return eval.eval(file, returned, atom.env)
    }

    /** The join of the instance `{ Class(n) | n ∈ names(t) }` and the calls of each `__call` atom. */
    private fun callTable(
        atom: LuaLinkAtom.Node,
        slot: Int,
    ): LuaLinkValue {
        val instance = LuaLinkValue.of(eval.members.names(atom, HashSet()).map { LuaLinkAtom.Class(it, emptyList()) })
        val viaCall =
            eval.members
                .member(atom, "__call")
                .atoms
                .map { call(it, slot) }
        return LuaLinkJoin.join(listOf(instance) + viaCall)
    }
}
