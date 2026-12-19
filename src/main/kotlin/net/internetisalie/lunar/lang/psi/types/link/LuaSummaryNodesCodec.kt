package net.internetisalie.lunar.lang.psi.types.link

import com.intellij.util.io.DataInputOutputUtil
import com.intellij.util.io.IOUtil
import java.io.DataInput
import java.io.DataOutput

/** The table and function records of the digested part. A nullable term is written as its entry number plus one. */
internal object LuaSummaryNodesCodec {
    fun write(
        out: DataOutput,
        summary: LuaFileSummary,
        indexOf: (LuaSymType) -> Int,
    ) {
        DataInputOutputUtil.writeINT(out, summary.tables.size)
        summary.tables.forEach { writeTable(out, it, indexOf) }
        DataInputOutputUtil.writeINT(out, summary.functions.size)
        summary.functions.forEach { writeFunction(out, it, indexOf) }
    }

    fun read(
        input: DataInput,
        terms: List<LuaSymType>,
    ): Pair<List<LuaSymTable>, List<LuaSymFunction>> {
        val tables = List(DataInputOutputUtil.readINT(input)) { readTable(input, it, terms) }
        val functions = List(DataInputOutputUtil.readINT(input)) { readFunction(input, it, terms) }
        return tables to functions
    }

    private fun writeTable(
        out: DataOutput,
        table: LuaSymTable,
        indexOf: (LuaSymType) -> Int,
    ) {
        writeNullableString(out, table.className)
        DataInputOutputUtil.writeINT(out, table.fields.size)
        table.fields.toSortedMap().forEach { (name, type) ->
            IOUtil.writeUTF(out, name)
            DataInputOutputUtil.writeINT(out, indexOf(type))
        }
        writeInts(out, table.bases.map(indexOf))
        writeNullableTerm(out, table.indexValue, indexOf)
        DataInputOutputUtil.writeINT(out, table.nameFromBase + 1)
        out.writeBoolean(table.methodPart)
        writeStrings(out, table.declaredFields.sorted())
    }

    private fun readTable(
        input: DataInput,
        local: Int,
        terms: List<LuaSymType>,
    ): LuaSymTable {
        val className = readNullableString(input)
        val fields = LinkedHashMap<String, LuaSymType>()
        repeat(DataInputOutputUtil.readINT(input)) {
            fields[IOUtil.readUTF(input)] =
                terms[DataInputOutputUtil.readINT(input)]
        }
        val bases = readInts(input).map { terms[it] }
        val indexValue = readNullableTerm(input, terms)
        val nameFromBase = DataInputOutputUtil.readINT(input) - 1
        val methodPart = input.readBoolean()
        val declared = readStrings(input).toSortedSet()
        return LuaSymTable(local, className, fields, bases, indexValue, nameFromBase, methodPart, declared)
    }

    private fun writeFunction(
        out: DataOutput,
        function: LuaSymFunction,
        indexOf: (LuaSymType) -> Int,
    ) {
        writeStrings(out, function.generics)
        function.generics.indices.forEach { writeNullableTerm(out, function.bounds.getOrNull(it), indexOf) }
        DataInputOutputUtil.writeINT(out, function.params.size)
        function.params.forEach {
            IOUtil.writeUTF(out, it.name)
            writeNullableTerm(out, it.type, indexOf)
            out.writeBoolean(it.optional)
        }
        out.writeBoolean(function.declaredReturns != null)
        function.declaredReturns?.let { writeInts(out, it.map(indexOf)) }
        writeInts(out, function.inferredReturns.map(indexOf))
        out.writeBoolean(function.declaredSignature)
        out.writeBoolean(function.implicitSelf)
        out.writeBoolean(function.paramTagged)
    }

    private fun readFunction(
        input: DataInput,
        local: Int,
        terms: List<LuaSymType>,
    ): LuaSymFunction {
        val generics = readStrings(input)
        val bounds = List(generics.size) { readNullableTerm(input, terms) }
        val params = List(DataInputOutputUtil.readINT(input)) { readParam(input, terms) }
        val declared = if (input.readBoolean()) readInts(input).map { terms[it] } else null
        val inferred = readInts(input).map { terms[it] }
        val declaredSignature = input.readBoolean()
        val implicitSelf = input.readBoolean()
        val paramTagged = input.readBoolean()
        return LuaSymFunction(
            local,
            generics,
            params,
            declared,
            inferred,
            declaredSignature,
            implicitSelf,
            paramTagged,
            bounds,
        )
    }

    private fun readParam(
        input: DataInput,
        terms: List<LuaSymType>,
    ): LuaSymParam {
        val name = IOUtil.readUTF(input)
        val type = readNullableTerm(input, terms)
        return LuaSymParam(name, type, input.readBoolean())
    }

    private fun writeNullableTerm(
        out: DataOutput,
        term: LuaSymType?,
        indexOf: (LuaSymType) -> Int,
    ) = DataInputOutputUtil.writeINT(out, if (term == null) 0 else indexOf(term) + 1)

    private fun readNullableTerm(
        input: DataInput,
        terms: List<LuaSymType>,
    ): LuaSymType? = DataInputOutputUtil.readINT(input).let { if (it == 0) null else terms[it - 1] }

    private fun writeNullableString(
        out: DataOutput,
        value: String?,
    ) {
        out.writeBoolean(value != null)
        value?.let { IOUtil.writeUTF(out, it) }
    }

    private fun readNullableString(input: DataInput): String? = if (input.readBoolean()) IOUtil.readUTF(input) else null
}
