package net.internetisalie.lunar.lang.psi.types.link

/** The owner keys a summary is stored under (design §3.4 Keys). */
internal object LuaSummaryKeys {
    /** The key under which a file's own summary is stored. */
    const val SUMMARY = "#"

    /**
     * `g:` per global, `c:` per class and alias, per patch `p:`, `pg:` or `pc:` by the root of its target, and
     * `pf:<member>` per `function name.member()` filed under `pg:` (BUG-164).
     */
    fun of(summary: LuaFileSummary): Set<String> {
        val keys = LinkedHashSet<String>()
        keys += SUMMARY
        summary.globals.keys.forEach { keys += "g:$it" }
        summary.classParts.keys.forEach { keys += "c:$it" }
        summary.aliases.keys.forEach { keys += "c:$it" }
        summary.patches.forEach { patch -> LuaPatchKeys.keyOf(patch) { summary.vars[it] }?.let { keys += it } }
        summary.patches.forEach { patch -> LuaPatchKeys.functionKeyOf(patch) { summary.vars[it] }?.let { keys += it } }
        return keys
    }
}
