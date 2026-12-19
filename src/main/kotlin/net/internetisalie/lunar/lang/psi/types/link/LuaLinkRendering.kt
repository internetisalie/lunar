package net.internetisalie.lunar.lang.psi.types.link

/**
 * Renders a linked value (design §3.5's rendering): a value is `{a|b}`; `Prim` is its kind, `Unknown`
 * is `?<reason>`, `Class` is `C:<name>` with `<…>` around its rendered arguments; a node's first visit
 * is `T<n>[:class]{[!]k=v;…}B[bases][I<index>]` or `F<n>[S][P][G[…]](p[?]:type,…)->[D[…]]I[…]`, numbered
 * by first visit across the whole rendering, and a later visit is `#<n>`. `!` marks a declared field, `P` a
 * function declared with `---@param` tags, `?` an optional parameter, and `G[T:bound]` a generic's bound.
 */
object LuaLinkRendering {
    fun render(
        value: LuaLinkValue,
        reader: LuaLinkReader,
    ): String = LuaLinkRenderer(reader).also { it.value(value) }.text()
}

private class LuaLinkRenderer(
    private val reader: LuaLinkReader,
) {
    private val out = StringBuilder()
    private val numbering = HashMap<String, Int>()

    fun text(): String = out.toString()

    fun value(value: LuaLinkValue) {
        out.append('{')
        value.atoms.forEachIndexed { i, atom ->
            if (i > 0) out.append('|')
            atom(atom)
        }
        out.append('}')
    }

    private fun atom(atom: LuaLinkAtom) {
        when (atom) {
            is LuaLinkAtom.Prim -> out.append(atom.kind)
            is LuaLinkAtom.Unknown -> out.append('?').append(atom.reason)
            is LuaLinkAtom.Class -> classAtom(atom)
            is LuaLinkAtom.Node -> node(atom)
        }
    }

    private fun classAtom(atom: LuaLinkAtom.Class) {
        out.append("C:").append(atom.name)
        if (atom.args.isEmpty()) return
        out.append('<')
        atom.args.forEach { value(it) }
        out.append('>')
    }

    private fun node(atom: LuaLinkAtom.Node) {
        numbering[atom.key]?.let {
            out.append('#').append(it)
            return
        }
        val number = numbering.size
        numbering[atom.key] = number
        val summary = reader.fileOf(atom.ref)?.summary ?: return
        if (atom.ref.kind == NodeKind.FUNCTION) {
            summary.functions.getOrNull(atom.ref.local)?.let { function(atom, number, it) }
        } else {
            summary.tables.getOrNull(atom.ref.local)?.let { table(atom, number, it) }
        }
    }

    private fun function(
        atom: LuaLinkAtom.Node,
        number: Int,
        function: LuaSymFunction,
    ) {
        out.append('F').append(number)
        if (function.implicitSelf) out.append('S')
        if (function.paramTagged) out.append('P')
        if (function.generics.isNotEmpty()) generics(atom, function)
        out.append('(')
        function.params.forEach { param ->
            out.append(param.name)
            if (param.optional) out.append('?')
            out.append(':')
            param.type?.let { value(reader.evalAt(atom, it)) }
            out.append(',')
        }
        out.append(")->")
        function.declaredReturns?.let { returns -> bracketed("D", returns.map { reader.evalAt(atom, it) }) }
        bracketed("I", function.inferredReturns.map { reader.evalAt(atom, it) })
    }

    /** `G[T,U:bound]`: each generic, its bound evaluated after `:` when it has one (BUG-151). */
    private fun generics(
        atom: LuaLinkAtom.Node,
        function: LuaSymFunction,
    ) {
        out.append("G[")
        function.generics.forEachIndexed { i, name ->
            if (i > 0) out.append(',')
            out.append(name)
            function.bounds.getOrNull(i)?.let { bound ->
                out.append(':')
                value(reader.evalAt(atom, bound))
            }
        }
        out.append(']')
    }

    private fun table(
        atom: LuaLinkAtom.Node,
        number: Int,
        table: LuaSymTable,
    ) {
        out.append('T').append(number)
        table.className?.let { out.append(':').append(it) }
        out.append('{')
        table.fields.keys.sorted().forEach { name ->
            if (name in table.declaredFields) out.append('!')
            out.append(name).append('=')
            table.fields[name]?.let { value(reader.evalAt(atom, it)) }
            out.append(';')
        }
        out.append('}')
        bracketed("B", table.bases.map { reader.evalAt(atom, it) })
        table.indexValue?.let {
            out.append('I')
            value(reader.evalAt(atom, it))
        }
    }

    private fun bracketed(
        tag: String,
        values: List<LuaLinkValue>,
    ) {
        out.append(tag).append('[')
        values.forEach { value(it) }
        out.append(']')
    }
}
