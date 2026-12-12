package net.internetisalie.lunar.lang.psi.types.link

import java.util.IdentityHashMap

/**
 * A term's text (design §3.5 Hole keys), injective: every production starts with its own tag, a raw text is
 * written `<length>:<text>` and a list its count then its elements. A child hole is `h<id>`, its own hole
 * text's name id, so a hole's text, and its HOLE key, survive a renumbering of the term table.
 */
internal object LuaLinkTermText {
    /** [term]'s own text, each child hole written `h<id>` from [holeIds] at the entry [entryOf] gives. */
    fun of(
        term: LuaSymType,
        holeIds: IntArray,
        entryOf: (LuaSymType) -> Int?,
    ): String = StringBuilder().also { LuaTermTextWriter(holeIds, entryOf, it).own(term) }.toString()

    /** [term] as its parent writes it: `h<id>` for a hole entry, else its own text (design §3.5 Definition renderings). */
    fun refOf(
        term: LuaSymType,
        holeIds: IntArray,
        entryOf: (LuaSymType) -> Int?,
    ): String = StringBuilder().also { LuaTermTextWriter(holeIds, entryOf, it).asChild(term) }.toString()

    /** Per entry of [summary]'s term table, -1 unless it is a hole, else the name id of `#` and its text. */
    fun holeIds(
        summary: LuaFileSummary,
        names: LuaLinkNames,
    ): IntArray {
        val entries = IdentityHashMap<LuaSymType, Int>()
        summary.terms.forEachIndexed { index, term -> entries[term] = index }
        val ids = IntArray(summary.terms.size) { -1 }
        summary.terms.forEachIndexed { index, term ->
            if (LuaLinkCells.isHole(term)) ids[index] = names.id("#" + of(term, ids, entries::get))
        }
        return ids
    }
}

/** Writes one term's text into [out]; children precede their parents in the term table, so they are named first. */
private class LuaTermTextWriter(
    private val holeIds: IntArray,
    private val entryOf: (LuaSymType) -> Int?,
    private val out: StringBuilder,
) {
    fun own(term: LuaSymType) {
        when (term) {
            is LuaSymType.Prim -> tagged("P", term.kind)
            is LuaSymType.Str -> tagged("S", term.value)
            is LuaSymType.Unknown -> tagged("U", term.reason)
            is LuaSymType.TableRef -> out.append('T').append(term.local)
            is LuaSymType.FunctionRef -> out.append('F').append(term.local)
            is LuaSymType.VarRef -> out.append('V').append(term.local)
            is LuaSymType.ClassRef -> tagged("C", term.name).list(term.args)
            is LuaSymType.Generic -> tagged("G", term.name).raw(term.scope)
            is LuaSymType.Capture -> tagged("K", term.name).raw(term.scope)
            is LuaSymType.Union -> tagged("|").list(term.members)
            else -> hole(term)
        }
    }

    /** A hole's own text: `R`, `g`, `f`, `i`, `c` or `m`. */
    private fun hole(term: LuaSymType) {
        when (term) {
            is LuaSymType.Require -> tagged("R", term.module)
            is LuaSymType.Global -> tagged("g", term.name)
            is LuaSymType.Field -> tagged("f(").child(term.base).tagged(")", term.name)
            is LuaSymType.Index -> tagged("i(").child(term.base).tagged(")")
            is LuaSymType.Call ->
                tagged("c(")
                    .child(term.callee)
                    .tagged(";")
                    .list(term.args)
                    .slot(term.slot)
            is LuaSymType.MethodCall ->
                tagged("m(")
                    .child(term.recv)
                    .tagged(";", term.name)
                    .tagged(";")
                    .list(term.args)
                    .slot(term.slot)
            else -> Unit
        }
    }

    fun asChild(term: LuaSymType) {
        child(term)
    }

    /** A child: `h<id>` for a hole entry already named, else its own text. */
    private fun child(term: LuaSymType): LuaTermTextWriter {
        val id = if (LuaLinkCells.isHole(term)) entryOf(term)?.let { holeIds.getOrNull(it) } else null
        if (id != null && id >= 0) out.append('h').append(id) else own(term)
        return this
    }

    private fun list(terms: List<LuaSymType>): LuaTermTextWriter {
        out.append(terms.size)
        terms.forEach { child(it) }
        return this
    }

    private fun slot(slot: Int) {
        out.append(';').append(slot).append(')')
    }

    private fun tagged(tag: String): LuaTermTextWriter {
        out.append(tag)
        return this
    }

    private fun tagged(
        tag: String,
        text: String,
    ): LuaTermTextWriter = tagged(tag).raw(text)

    private fun raw(text: String): LuaTermTextWriter {
        out.append(text.length).append(':').append(text)
        return this
    }
}
