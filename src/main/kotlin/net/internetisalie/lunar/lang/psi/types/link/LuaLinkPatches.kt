package net.internetisalie.lunar.lang.psi.types.link

/** A hole chain's patch key and field path (design §3.3 R7). */
internal data class LuaLinkChain(
    val key: String,
    val path: List<String>,
)

/** R7, patches: a `Field` hole reads every patch whose key and path match its chain. */
internal class LuaLinkPatches(
    private val eval: LuaLinkEval,
) {
    /** The union of the cells of the patches matching field [name] of [base]'s chain. */
    fun forField(
        file: LuaLinkFile,
        base: LuaSymType,
        name: String,
    ): LuaLinkValue {
        val chain = chainOf(file, base, 0) ?: return LuaLinkValue.EMPTY
        val target = LuaLinkChain(chain.key, chain.path + name)
        return LuaLinkEval.union(
            eval.inputs.files
                .owners(target.key)
                .mapNotNull { eval.cells.summaryOf(it) }
                .map { matching(it, target) },
        )
    }

    /** The chain of [term], read through each `VarRef` whose `vars` entry is a single term. */
    fun chainOf(
        file: LuaLinkFile,
        term: LuaSymType,
        depth: Int,
    ): LuaLinkChain? {
        if (depth > MAX_CHAIN_DEPTH) return null
        return when (term) {
            is LuaSymType.Require -> LuaLinkChain("p:${term.module}", emptyList())
            is LuaSymType.Global -> LuaLinkChain("pg:${term.name}", emptyList())
            is LuaSymType.VarRef -> varChain(file, term, depth)
            is LuaSymType.Field ->
                chainOf(
                    file,
                    term.base,
                    depth + 1,
                )?.let { LuaLinkChain(it.key, it.path + term.name) }
            else -> null
        }
    }

    private fun varChain(
        file: LuaLinkFile,
        term: LuaSymType.VarRef,
        depth: Int,
    ): LuaLinkChain? {
        val writes = file.summary.vars
        LuaPatchKeys
            .classOf(
                term,
            ) {
                eval.recorder?.entry(LuaLinkEntryKind.STRUCT_VAR, file.fileId, it)
                writes.getOrElse(it) { emptyList() }
            }?.let { return LuaLinkChain("pc:$it", emptyList()) }
        return writes.getOrNull(term.local)?.singleOrNull()?.let { chainOf(file, it, depth + 1) }
    }

    /** The cells of [owner]'s patches with [target]'s key and path; records that PATCH_KEY entry. */
    private fun matching(
        owner: LuaLinkFile,
        target: LuaLinkChain,
    ): LuaLinkValue {
        eval.recorder?.takeIf { it.isOpen }?.named(
            LuaLinkEntryKind.PATCH_KEY,
            owner.fileId,
            target.key + "|" + target.path.joinToString("."),
        )
        return LuaLinkEval.union(
            owner.summary.patches.indices
                .filter { owner.patchKeys[it] == target.key && owner.summary.patches[it].path == target.path }
                .map { eval.cells.patch(owner, it) },
        )
    }

    private companion object {
        const val MAX_CHAIN_DEPTH = 10
    }
}
