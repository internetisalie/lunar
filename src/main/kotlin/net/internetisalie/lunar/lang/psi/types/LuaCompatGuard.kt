package net.internetisalie.lunar.lang.psi.types

/**
 * The `(value, use)` type pairs one compatibility check has entered, its cycle guard (BUG-97).
 *
 * Pairs compare by equality, as the `HashSet<Pair>` this replaces did. Most checks enter one pair and
 * never recurse, so the first pair is held in two fields and compared only when a second arrives; no
 * set is built and no structural hash is computed until then. Hashing a pair hashes both types, which
 * for a table walks its members.
 */
internal class LuaCompatGuard {
    private var firstValue: LuaGraphType? = null
    private var firstUse: LuaGraphType? = null
    private var others: HashSet<Pair<LuaGraphType, LuaGraphType>>? = null

    /** Records the pair; false when an equal pair was already entered. */
    fun enter(
        value: LuaGraphType,
        use: LuaGraphType,
    ): Boolean {
        val held = firstValue
        if (held == null) {
            firstValue = value
            firstUse = use
            return true
        }
        if (held == value && firstUse == use) return false
        val set = others ?: HashSet<Pair<LuaGraphType, LuaGraphType>>().also { others = it }
        return set.add(value to use)
    }
}
