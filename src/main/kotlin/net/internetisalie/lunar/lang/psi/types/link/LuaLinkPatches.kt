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

    /** The cells of [owner]'s patches with [target]'s key and path, and [accepted] values; records that PATCH_KEY entry. */
    private fun matching(
        owner: LuaLinkFile,
        target: LuaLinkChain,
        accepted: (LuaSymType) -> Boolean = { true },
    ): LuaLinkValue {
        eval.recorder?.takeIf { it.isOpen }?.named(
            LuaLinkEntryKind.PATCH_KEY,
            owner.fileId,
            target.key + "|" + target.path.joinToString("."),
        )
        return LuaLinkEval.union(
            owner.summary.patches.indices
                .filter { owner.patchKeys[it] == target.key && owner.summary.patches[it].path == target.path }
                .filter { accepted(owner.summary.patches[it].value) }
                .map { eval.cells.patch(owner, it) },
        )
    }

    /**
     * BUG-163: the functions declared on the global name of class [className] (`function C.m()`) in files with no
     * `@class C`, member [name]: `pg:C` patches of path `[name]`, which the recursive engine's class door reads as
     * methods of `C` wherever they are declared. Read from the owners of `pf:<name>`, which every summary that
     * reads member [name] wants (BUG-164).
     */
    fun classFunctions(
        className: String,
        name: String,
    ): LuaLinkValue {
        val target = LuaLinkChain(classFunctionKey(className), listOf(name))
        return LuaLinkEval.union(
            eval.inputs.files
                .owners(LuaPatchKeys.functionKey(name))
                .mapNotNull { eval.cells.summaryOf(it) }
                .map { owner -> matching(owner, target) { it is LuaSymType.FunctionRef } },
        )
    }

    /** The member names [classFunctions] answers for; records each owner's path-less PATCH_KEY entry of the key. */
    fun classFunctionNames(className: String): Set<String> {
        val key = classFunctionKey(className)
        return eval.inputs.files
            .owners(key)
            .mapNotNull { eval.cells.summaryOf(it) }
            .flatMapTo(sortedSetOf()) { owner ->
                eval.recorder?.takeIf { it.isOpen }?.named(LuaLinkEntryKind.PATCH_KEY, owner.fileId, "$key|")
                owner.summary.patches.indices
                    .map { owner.summary.patches[it] to owner.patchKeys[it] }
                    .filter { (patch, patchKey) -> patchKey == key && LuaPatchKeys.isNameFunction(patch) }
                    .map { (patch, _) -> patch.path.single() }
            }
    }

    private companion object {
        const val MAX_CHAIN_DEPTH = 10

        fun classFunctionKey(className: String): String = "pg:$className"
    }
}
