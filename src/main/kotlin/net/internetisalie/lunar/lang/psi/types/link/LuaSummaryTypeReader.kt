package net.internetisalie.lunar.lang.psi.types.link

import com.intellij.psi.util.PsiTreeUtil
import net.internetisalie.lunar.luacats.lang.psi.LuaCatsArgType
import net.internetisalie.lunar.luacats.lang.psi.LuaCatsArrayType
import net.internetisalie.lunar.luacats.lang.psi.LuaCatsDeclarations
import net.internetisalie.lunar.luacats.lang.psi.LuaCatsDictionaryType
import net.internetisalie.lunar.luacats.lang.psi.LuaCatsDistinctType
import net.internetisalie.lunar.luacats.lang.psi.LuaCatsElementTypes
import net.internetisalie.lunar.luacats.lang.psi.LuaCatsFieldKeyDescriptor
import net.internetisalie.lunar.luacats.lang.psi.LuaCatsFunctionSignatureType
import net.internetisalie.lunar.luacats.lang.psi.LuaCatsLiteralTableType
import net.internetisalie.lunar.luacats.lang.psi.LuaCatsParameterizedName
import net.internetisalie.lunar.luacats.lang.psi.LuaCatsType
import net.internetisalie.lunar.luacats.lang.psi.LuaCatsTypeParam
import net.internetisalie.lunar.luacats.lang.psi.LuaCatsUnionType

/**
 * What a LuaCATS type reads against: the generic names in scope, the class `self` stands for, and the raw
 * summary that receives the tables and functions a type creates.
 */
internal class LuaSummaryTypeScope(
    val generics: Map<String, String>,
    val selfClass: String?,
    val raw: LuaRawSummary,
)

/**
 * Reads `LuaCatsType` PSI into symbolic types (design §3.2, I8 and I9). It mirrors `TypeParser.parse`, which
 * builds `LuaType`s bound to a context element and so cannot be held by an index entry.
 */
internal object LuaSummaryTypeReader {
    fun read(
        type: LuaCatsType,
        scope: LuaSummaryTypeScope,
    ): LuaSymType = readUnion(type.unionType, scope)

    fun readArg(
        arg: LuaCatsArgType?,
        scope: LuaSummaryTypeScope,
    ): LuaSymType {
        val type = arg?.let { PsiTreeUtil.findChildOfType(it, LuaCatsType::class.java) } ?: return opaque()
        return read(type, scope)
    }

    private fun opaque(): LuaSymType = LuaSymType.Unknown("opaque")

    private fun readUnion(
        union: LuaCatsUnionType,
        scope: LuaSummaryTypeScope,
    ): LuaSymType {
        val arms = union.arrayTypeList.map { readArray(it, scope) }
        return arms.singleOrNull() ?: if (arms.isEmpty()) opaque() else LuaSymType.Union(arms)
    }

    private fun readArray(
        array: LuaCatsArrayType,
        scope: LuaSummaryTypeScope,
    ): LuaSymType {
        val element = readDistinct(array.distinctType, scope)
        val levels =
            array.node.getChildren(null).count {
                it.elementType == LuaCatsElementTypes.SYMBOL &&
                    it.text == "[]"
            }
        return (1..levels).fold(
            element,
        ) { inner, _ -> tableOf(scope, array.textRange.startOffset) { it.index += inner } }
    }

    private fun tableOf(
        scope: LuaSummaryTypeScope,
        offset: Int,
        fill: (LuaRawTable) -> Unit,
    ): LuaSymType {
        val id = scope.raw.newTable(offset)
        fill(scope.raw.tables[id])
        return LuaSymType.TableRef(id)
    }

    private fun readDistinct(
        distinct: LuaCatsDistinctType,
        scope: LuaSummaryTypeScope,
    ): LuaSymType {
        distinct.parenthesizedType?.let { return readUnion(it.unionType, scope) }
        distinct.builtinType?.let { return LuaSymType.Prim(it.text) }
        distinct.namedType?.let { return named(it.text, scope) }
        distinct.parameterName?.let { return capture(it.text.trim('`'), scope) }
        distinct.parameterizedName?.let { return parameterized(it, scope) }
        distinct.tupleType?.let {
            return tableOf(scope, it.textRange.startOffset) { t ->
                t.index +=
                    LuaSymType.Prim("any")
            }
        }
        distinct.dictionaryType?.let { return dictionary(it, scope) }
        distinct.literalTableType?.let { return literalTable(it, scope) }
        distinct.functionSignatureType?.let { return signature(it, scope) }
        return distinct.literalType?.let { literal(it.text) } ?: opaque()
    }

    private fun capture(
        name: String,
        scope: LuaSummaryTypeScope,
    ): LuaSymType = scope.generics[name]?.let { LuaSymType.Capture(name, it) } ?: opaque()

    private fun named(
        name: String,
        scope: LuaSummaryTypeScope,
    ): LuaSymType =
        when {
            name in scope.generics -> LuaSymType.Generic(name, scope.generics.getValue(name))
            name == "self" && scope.selfClass != null -> LuaSymType.ClassRef(scope.selfClass, emptyList())
            else -> LuaSymType.ClassRef(name, emptyList())
        }

    private fun parameterized(
        parameterized: LuaCatsParameterizedName,
        scope: LuaSummaryTypeScope,
    ): LuaSymType {
        val arguments =
            PsiTreeUtil.getChildrenOfAnyType(parameterized, LuaCatsTypeParam::class.java, LuaCatsType::class.java).map {
                if (it is LuaCatsType) read(it, scope) else named(it.text, scope)
            }
        return LuaSymType.ClassRef(parameterized.genericType.text, arguments)
    }

    private fun dictionary(
        dictionary: LuaCatsDictionaryType,
        scope: LuaSummaryTypeScope,
    ): LuaSymType =
        tableOf(scope, dictionary.textRange.startOffset) { table ->
            table.index += dictionary.typeList.getOrNull(1)?.let { read(it, scope) } ?: LuaSymType.Prim("any")
        }

    private fun literalTable(
        literal: LuaCatsLiteralTableType,
        scope: LuaSummaryTypeScope,
    ): LuaSymType =
        tableOf(scope, literal.textRange.startOffset) { table ->
            literal.tableLiteralEntryList.forEach { entry ->
                val value = read(entry.type, scope)
                if (PsiTreeUtil.getChildOfType(entry, LuaCatsFieldKeyDescriptor::class.java) != null) {
                    table.index += value
                } else {
                    table.field(entry.namedType?.text ?: entry.builtinType?.text ?: "unknown") += value
                }
            }
        }

    private fun signature(
        signature: LuaCatsFunctionSignatureType,
        scope: LuaSummaryTypeScope,
    ): LuaSymType {
        val id = scope.raw.newFunction(signature.textRange.startOffset)
        val function = scope.raw.functions[id]
        function.declaredSignature = true
        signature.functionSignatureArgumentList.forEach { argument ->
            val type = argument.argType?.let { readArg(it, scope) }
            val optional = LuaCatsDeclarations.isOptionalArgument(argument)
            function.params += LuaSymParam(argument.argName?.text ?: "_", type, optional)
        }
        val returned =
            PsiTreeUtil.findChildOfType(
                signature.functionSignatureReturnType?.argType,
                LuaCatsType::class.java,
            )
        function.declaredReturns = listOfNotNull(returned?.let { read(it, scope) })
        return LuaSymType.FunctionRef(id)
    }

    private fun literal(text: String): LuaSymType =
        when {
            text == "true" || text == "false" -> LuaSymType.Prim("boolean")
            text.first().isDigit() -> LuaSymType.Prim("number")
            else -> LuaSymType.Prim("string")
        }
}
