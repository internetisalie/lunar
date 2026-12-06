package net.internetisalie.lunar.type.link

import net.internetisalie.lunar.lang.psi.types.link.LuaSymType

/** Renders a term as its variant name and fields: strings quoted, ints bare, lists `[a, b]`, node references by kind and id. */
object LuaSymRender {
    fun render(term: LuaSymType): String =
        when (term) {
            is LuaSymType.Prim -> "Prim(${quote(term.kind)})"
            is LuaSymType.Str -> "Str(${quote(term.value)})"
            is LuaSymType.Unknown -> "Unknown(${quote(term.reason)})"
            is LuaSymType.TableRef -> "TableRef(${term.local})"
            is LuaSymType.FunctionRef -> "FunctionRef(${term.local})"
            is LuaSymType.VarRef -> "VarRef(${term.local})"
            is LuaSymType.ClassRef -> "ClassRef(${quote(term.name)}, ${list(term.args)})"
            is LuaSymType.Generic -> "Generic(${quote(term.name)})"
            is LuaSymType.Capture -> "Capture(${quote(term.name)})"
            is LuaSymType.Union -> "Union(${list(term.members)})"
            is LuaSymType.Require -> "Require(${quote(term.module)})"
            is LuaSymType.Global -> "Global(${quote(term.name)})"
            is LuaSymType.Field -> "Field(${render(term.base)}, ${quote(term.name)})"
            is LuaSymType.Index -> "Index(${render(term.base)})"
            is LuaSymType.Call -> "Call(${render(term.callee)}, ${list(term.args)}, ${term.slot})"
            is LuaSymType.MethodCall -> "MethodCall(${render(
                term.recv,
            )}, ${quote(term.name)}, ${list(term.args)}, ${term.slot})"
        }

    fun list(terms: List<LuaSymType>): String = terms.joinToString(", ", "[", "]") { render(it) }

    /** A map with bare keys: `{k: Prim("integer")}`. */
    fun map(fields: Map<String, LuaSymType>): String =
        fields.entries.joinToString(", ", "{", "}") { "${it.key}: ${render(it.value)}" }

    private fun quote(text: String): String = "\"$text\""
}
