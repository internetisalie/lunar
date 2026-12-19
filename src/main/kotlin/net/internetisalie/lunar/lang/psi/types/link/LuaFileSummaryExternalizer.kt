package net.internetisalie.lunar.lang.psi.types.link

import com.intellij.util.io.DataExternalizer
import com.intellij.util.io.DataInputOutputUtil
import com.intellij.util.io.IOUtil
import java.io.ByteArrayOutputStream
import java.io.DataInput
import java.io.DataOutput
import java.io.DataOutputStream
import java.util.IdentityHashMap

/**
 * Serialization of a summary (design §3.1). `Summary` writes tag 1, then the digested part, then
 * `locations`. The digested part is the term table, then every other field except `locations`, each
 * term as its entry number, so a decoded summary shares terms exactly as the table does.
 */
object LuaFileSummaryExternalizer : DataExternalizer<LuaSummaryEntry> {
    private const val TAG_OWNER = 0
    private const val TAG_SUMMARY = 1

    override fun save(
        out: DataOutput,
        value: LuaSummaryEntry,
    ) {
        when (value) {
            LuaSummaryEntry.Owner -> out.writeByte(TAG_OWNER)
            is LuaSummaryEntry.Summary -> {
                out.writeByte(TAG_SUMMARY)
                writeDigested(out, value.summary)
                writeInts(
                    out,
                    value.summary.locations.tables
                        .toList(),
                )
                writeInts(
                    out,
                    value.summary.locations.functions
                        .toList(),
                )
                DataInputOutputUtil.writeINT(out, value.summary.locations.fields.size)
                value.summary.locations.fields
                    .forEach { writeInts(out, it.toList()) }
            }
        }
    }

    override fun read(input: DataInput): LuaSummaryEntry {
        if (input.readByte().toInt() == TAG_OWNER) return LuaSummaryEntry.Owner
        val reader = SummaryReader(input)
        val summary = reader.readDigested()
        val tables = readInts(input).toIntArray()
        val functions = readInts(input).toIntArray()
        val fields = List(DataInputOutputUtil.readINT(input)) { readInts(input).toIntArray() }
        val locations = LuaSummaryLocations(tables, functions, fields)
        return LuaSummaryEntry.Summary(summary.withLocations(locations))
    }

    /** SHA-256 of the digested part's bytes alone: no offset reaches it. */
    fun digestOf(summary: LuaFileSummary): ByteArray = sha256(digestedBytes(summary))

    /** The digested part's bytes: the term table and every field except `locations`. */
    internal fun digestedBytes(summary: LuaFileSummary): ByteArray {
        val bytes = ByteArrayOutputStream()
        val out = DataOutputStream(bytes)
        writeDigested(out, summary)
        out.flush()
        return bytes.toByteArray()
    }

    private fun writeDigested(
        out: DataOutput,
        summary: LuaFileSummary,
    ) {
        val index = IdentityHashMap<LuaSymType, Int>()
        summary.terms.forEachIndexed { i, term -> index[term] = i }
        val indexOf = { term: LuaSymType -> checkNotNull(index[term]) { "term outside the term table" } }
        DataInputOutputUtil.writeINT(out, summary.terms.size)
        summary.terms.forEach { LuaSymTermCodec.write(out, it, indexOf) }
        LuaSummaryRootsCodec.write(out, summary, indexOf)
    }

    private fun LuaFileSummary.withLocations(locations: LuaSummaryLocations): LuaFileSummary =
        LuaFileSummary(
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
            locations,
        )

    private class SummaryReader(
        private val input: DataInput,
    ) {
        fun readDigested(): LuaFileSummary {
            val decoded = ArrayList<LuaSymType>()
            repeat(DataInputOutputUtil.readINT(input)) { decoded += LuaSymTermCodec.read(input, decoded) }
            return LuaSummaryRootsCodec.read(input, decoded)
        }
    }
}

internal fun writeInts(
    out: DataOutput,
    items: List<Int>,
) {
    DataInputOutputUtil.writeINT(out, items.size)
    items.forEach { DataInputOutputUtil.writeINT(out, it) }
}

internal fun readInts(input: DataInput): List<Int> =
    List(DataInputOutputUtil.readINT(input)) {
        DataInputOutputUtil.readINT(input)
    }

internal fun writeStrings(
    out: DataOutput,
    items: List<String>,
) {
    DataInputOutputUtil.writeINT(out, items.size)
    items.forEach { IOUtil.writeUTF(out, it) }
}

internal fun readStrings(input: DataInput): List<String> =
    List(DataInputOutputUtil.readINT(input)) {
        IOUtil.readUTF(input)
    }
