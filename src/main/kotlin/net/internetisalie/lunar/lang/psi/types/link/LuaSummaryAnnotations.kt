package net.internetisalie.lunar.lang.psi.types.link

import net.internetisalie.lunar.luacats.lang.psi.LuaCatsArgType
import net.internetisalie.lunar.luacats.lang.psi.LuaCatsComment
import net.internetisalie.lunar.luacats.lang.psi.LuaCatsDeclarations

/** What a hosted LuaCATS comment does to the declaration it sits on (rules I4 and I8). */
internal class LuaSummaryAnnotations(
    private val state: LuaWalkState,
) {
    private val raw get() = state.raw

    fun readArg(
        arg: LuaCatsArgType?,
        scope: LuaSummaryTypeScope,
    ): LuaSymType = LuaSummaryTypeReader.readArg(arg, scope)

    fun scopeOf(
        generics: Map<String, String>,
        selfClass: String?,
    ): LuaSummaryTypeScope = LuaSummaryTypeScope(generics, selfClass, raw)

    /** A `@class` names the host's table; otherwise the first `@type` replaces the inferred value. */
    fun annotate(
        cats: LuaCatsComment,
        value: LuaSymType?,
        scope: LuaWalkScope,
    ): LuaSymType? {
        if (cats.classTagList.isNotEmpty()) return classTable(cats, value, scope.allGenerics())
        val typeTag = cats.typeTagList.firstOrNull() ?: return value
        val declared = readArg(typeTag.argType, scopeOf(scope.allGenerics(), null))
        return if (LuaCatsDeclarations.hasOptionalMark(typeTag.description)) {
            LuaSymType.Union(listOf(declared, LuaSymType.Prim("nil")))
        } else {
            declared
        }
    }

    /** I4: the annotated table (or a new one inheriting the host's non-table value), listed in `classParts`. */
    fun classTable(
        cats: LuaCatsComment,
        value: LuaSymType?,
        generics: Map<String, String>,
    ): LuaSymType.TableRef {
        val tag = cats.classTagList.first()
        val name = LuaCatsDeclarations.classHeadName(tag)
        val typeParams = LuaCatsDeclarations.classTypeParameterNames(tag)
        if (typeParams.isNotEmpty()) raw.classGenerics[name] = typeParams
        val scope = scopeOf(generics + typeParams.associateWith { classScope(name) }, null)
        val index = (value as? LuaSymType.TableRef)?.local ?: newClassTable(cats, value)
        val table = raw.tables[index]
        table.className = name
        tag.parentTypes
            ?.argTypeList
            .orEmpty()
            .reversed()
            .forEach { table.bases.add(0, readArg(it, scope)) }
        addFields(table, cats, LuaSummaryTypeScope(scope.generics, name, raw))
        val parts = raw.classParts.getOrPut(name) { mutableListOf() }
        if (index !in parts) parts += index
        return LuaSymType.TableRef(index)
    }

    private fun newClassTable(
        cats: LuaCatsComment,
        value: LuaSymType?,
    ): Int {
        val id = raw.newTable(cats.textRange.startOffset)
        if (value != null && value !is LuaSymType.Prim) raw.tables[id].bases += value
        return id
    }

    /** I4: each `@field` names its member in `declared` and replaces what was written to it (last wins). */
    private fun addFields(
        table: LuaRawTable,
        cats: LuaCatsComment,
        scope: LuaSummaryTypeScope,
    ) {
        LuaCatsDeclarations.fieldMembers(cats).forEach { member ->
            table.declared += member.name
            member.tag?.let { table.declaredAt[member.name] = it.textRange.startOffset }
            val writes = table.field(member.name)
            writes.clear()
            val type = member.tag?.let { readArg(it.argType, scope) } ?: LuaSymType.Unknown("opaque")
            val nilable = member.typeName.endsWith("| nil")
            writes += if (nilable) LuaSymType.Union(listOf(type, LuaSymType.Prim("nil"))) else type
        }
    }
}
