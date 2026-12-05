package net.internetisalie.lunar.lang.psi.types.link

import com.intellij.util.io.DataInputOutputUtil
import com.intellij.util.io.IOUtil
import java.io.DataInput
import java.io.DataOutput

/** The part of the digested bytes after the term table: every summary field except `locations`. */
internal object LuaSummaryRootsCodec {
    fun write(
        out: DataOutput,
        summary: LuaFileSummary,
        indexOf: (LuaSymType) -> Int,
    ) {
        DataInputOutputUtil.writeINT(out, indexOf(summary.export))
        writeSorted(out, summary.globals) { DataInputOutputUtil.writeINT(out, indexOf(it)) }
        writeSorted(out, summary.classParts) { writeInts(out, it) }
        writeSorted(out, summary.classGenerics) { writeStrings(out, it) }
        writeSorted(out, summary.aliases) { DataInputOutputUtil.writeINT(out, indexOf(it)) }
        writePatches(out, summary.patches, indexOf)
        writeSorted(out, summary.declarations) { DataInputOutputUtil.writeINT(out, indexOf(it)) }
        writeVars(out, summary.vars, indexOf)
        LuaSummaryNodesCodec.write(out, summary, indexOf)
    }

    fun read(
        input: DataInput,
        terms: List<LuaSymType>,
    ): LuaFileSummary {
        val export = terms[DataInputOutputUtil.readINT(input)]
        val globals = readSorted(input) { terms[DataInputOutputUtil.readINT(input)] }
        val classParts = readSorted(input) { readInts(input) }
        val classGenerics = readSorted(input) { readStrings(input) }
        val aliases = readSorted(input) { terms[DataInputOutputUtil.readINT(input)] }
        val patches = readPatches(input, terms)
        val declarations = readSorted(input) { terms[DataInputOutputUtil.readINT(input)] }
        val vars = List(DataInputOutputUtil.readINT(input)) { readInts(input).map { terms[it] } }
        val (tables, functions) = LuaSummaryNodesCodec.read(input, terms)
        return LuaFileSummary(
            export,
            globals,
            classParts,
            classGenerics,
            aliases,
            patches,
            declarations,
            vars,
            tables,
            functions,
            terms,
            LuaSummaryLocations(IntArray(0), IntArray(0)),
        )
    }

    private fun <V> writeSorted(
        out: DataOutput,
        map: Map<String, V>,
        value: (V) -> Unit,
    ) {
        DataInputOutputUtil.writeINT(out, map.size)
        map.toSortedMap().forEach { (key, v) ->
            IOUtil.writeUTF(out, key)
            value(v)
        }
    }

    private fun <V> readSorted(
        input: DataInput,
        value: () -> V,
    ): Map<String, V> {
        val result = LinkedHashMap<String, V>()
        repeat(DataInputOutputUtil.readINT(input)) { result[IOUtil.readUTF(input)] = value() }
        return result
    }

    private fun writePatches(
        out: DataOutput,
        patches: List<LuaSummaryPatch>,
        indexOf: (LuaSymType) -> Int,
    ) {
        DataInputOutputUtil.writeINT(out, patches.size)
        patches.forEach {
            DataInputOutputUtil.writeINT(out, indexOf(it.root))
            writeStrings(out, it.path)
            DataInputOutputUtil.writeINT(out, indexOf(it.value))
        }
    }

    private fun readPatches(
        input: DataInput,
        terms: List<LuaSymType>,
    ): List<LuaSummaryPatch> =
        List(DataInputOutputUtil.readINT(input)) {
            val root = terms[DataInputOutputUtil.readINT(input)]
            val path = readStrings(input)
            LuaSummaryPatch(root, path, terms[DataInputOutputUtil.readINT(input)])
        }

    private fun writeVars(
        out: DataOutput,
        vars: List<List<LuaSymType>>,
        indexOf: (LuaSymType) -> Int,
    ) {
        DataInputOutputUtil.writeINT(out, vars.size)
        vars.forEach { writes -> writeInts(out, writes.map(indexOf)) }
    }
}
