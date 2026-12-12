package net.internetisalie.lunar.lang.psi.types.link

/** Design §3.3, Read-out absorption: applied to a value leaving the linker, never inside a cell. */
internal object LuaLinkReadOut {
    /**
     * [value] with its `Unknown` atoms dropped when it holds a known atom, and a bare `Class(n, [])`
     * dropped when an instantiated `Class(n, as)` of the same name is present; a value of `Unknown`
     * atoms only is kept as it is.
     */
    fun of(value: LuaLinkValue): LuaLinkValue {
        val known = value.atoms.filter { it !is LuaLinkAtom.Unknown }
        if (known.isEmpty()) return value
        val instantiated = known.filter { isInstantiated(it) }.map { (it as LuaLinkAtom.Class).name }.toSet()
        val kept = known.filterNot { isBare(it) && (it as LuaLinkAtom.Class).name in instantiated }
        return if (kept.size == value.atoms.size) value else LuaLinkValue.of(kept)
    }

    private fun isInstantiated(atom: LuaLinkAtom): Boolean = atom is LuaLinkAtom.Class && atom.args.isNotEmpty()

    private fun isBare(atom: LuaLinkAtom): Boolean = atom is LuaLinkAtom.Class && atom.args.isEmpty()
}
