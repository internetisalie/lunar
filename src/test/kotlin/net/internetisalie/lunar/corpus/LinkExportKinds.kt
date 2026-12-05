package net.internetisalie.lunar.corpus

import net.internetisalie.lunar.lang.psi.types.LuaAliasType
import net.internetisalie.lunar.lang.psi.types.LuaArrayType
import net.internetisalie.lunar.lang.psi.types.LuaClassType
import net.internetisalie.lunar.lang.psi.types.LuaFunctionType
import net.internetisalie.lunar.lang.psi.types.LuaPrimitiveType
import net.internetisalie.lunar.lang.psi.types.LuaTableLiteralType
import net.internetisalie.lunar.lang.psi.types.LuaType
import net.internetisalie.lunar.lang.psi.types.LuaTypeReference
import net.internetisalie.lunar.lang.psi.types.LuaUnionType
import net.internetisalie.lunar.lang.psi.types.link.LuaLinkAtom
import net.internetisalie.lunar.lang.psi.types.link.LuaLinkReader
import net.internetisalie.lunar.lang.psi.types.link.LuaLinkValue
import net.internetisalie.lunar.lang.psi.types.link.NodeKind

/**
 * DR-02's comparison (TYPE-25 risks-and-gaps): the kind at each path `R`, `R.f`, `R.f()` and `G:name`,
 * to depth 2. A kind is a primitive, `table`, `fn`, `class:<name>`, `?`, or a `|`-join of those.
 */
internal object LinkExportKinds {
    const val DEPTH = 2

    fun joinKinds(kinds: List<String>): String {
        val set = kinds.flatMap { it.split('|') }.toSortedSet()
        return if ("?" in set) "?" else set.joinToString("|")
    }

    fun primitiveKind(name: String): String =
        when (name) {
            "nil", "boolean", "number", "string", "table" -> name
            "integer" -> "number"
            "function" -> "fn"
            else -> "?"
        }
}

/** The engine side: kinds over an engine `LuaType`, walking members and the first function's return. */
internal class EngineKinds(
    private val out: MutableMap<String, String>,
) {
    fun walk(
        type: LuaType?,
        prefix: String,
        depth: Int,
    ) {
        out[prefix] = kindOf(type)
        if (depth >= LinkExportKinds.DEPTH || type == null) return
        val members =
            tables(type).flatMap { table ->
                runCatching { table.getMembers().entries }.getOrDefault(emptySet())
            }
        members.forEach { (name, member) -> if ("$prefix.$name" !in out) walk(member.type, "$prefix.$name", depth + 1) }
        functions(type).firstOrNull()?.let { walk(it.returnType, "$prefix()", depth + 1) }
    }

    private fun unalias(type: LuaType): LuaType = if (type is LuaAliasType) unalias(type.targetType) else type

    private fun tables(type: LuaType): List<LuaType> =
        when (val plain = unalias(type)) {
            is LuaClassType, is LuaTableLiteralType, is LuaTypeReference -> listOf(plain)
            is LuaUnionType -> plain.types.flatMap { tables(it) }
            else -> emptyList()
        }

    private fun functions(type: LuaType): List<LuaFunctionType> =
        when (val plain = unalias(type)) {
            is LuaFunctionType -> listOf(plain)
            is LuaUnionType -> plain.types.flatMap { functions(it) }
            else -> emptyList()
        }

    private fun kindOf(type: LuaType?): String =
        when (val plain = type?.let { unalias(it) }) {
            null -> "?"
            is LuaPrimitiveType -> LinkExportKinds.primitiveKind(plain.name)
            is LuaClassType -> "class:${plain.headName}"
            is LuaTableLiteralType -> "table"
            is LuaFunctionType -> "fn"
            is LuaArrayType -> "array"
            is LuaUnionType -> LinkExportKinds.joinKinds(plain.types.map { kindOf(it) })
            is LuaTypeReference ->
                LinkExportKinds.primitiveKind(plain.name).let {
                    if (it ==
                        "?"
                    ) {
                        "class:${plain.name}"
                    } else {
                        it
                    }
                }
            else -> "?"
        }
}

/** The linked side: kinds over a linked value, walking [LuaLinkReader]'s members and calls. */
internal class LinkedKinds(
    private val reader: LuaLinkReader,
    private val out: MutableMap<String, String>,
) {
    fun walk(
        value: LuaLinkValue,
        prefix: String,
        depth: Int,
    ) {
        out[prefix] = kindOf(value)
        if (depth >= LinkExportKinds.DEPTH) return
        reader.memberNames(value).forEach { name ->
            if ("$prefix.$name" !in out) walk(reader.member(value, name), "$prefix.$name", depth + 1)
        }
        val functions = value.atoms.filter { it is LuaLinkAtom.Node && it.ref.kind == NodeKind.FUNCTION }
        if (functions.isNotEmpty()) walk(reader.call(LuaLinkValue.of(functions), 0), "$prefix()", depth + 1)
    }

    private fun kindOf(value: LuaLinkValue): String =
        if (value.isEmpty()) "?" else LinkExportKinds.joinKinds(value.atoms.flatMap { atomKinds(it) })

    private fun atomKinds(atom: LuaLinkAtom): List<String> =
        when (atom) {
            is LuaLinkAtom.Prim -> listOf(LinkExportKinds.primitiveKind(atom.kind))
            is LuaLinkAtom.Unknown -> listOf("?")
            is LuaLinkAtom.Class -> listOf("class:${atom.name}")
            is LuaLinkAtom.Node ->
                if (atom.ref.kind == NodeKind.FUNCTION) {
                    listOf("fn")
                } else {
                    reader.names(atom).map { "class:$it" }.ifEmpty { listOf("table") }
                }
        }
}
