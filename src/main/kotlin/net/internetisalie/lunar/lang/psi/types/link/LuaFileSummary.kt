package net.internetisalie.lunar.lang.psi.types.link

import java.security.MessageDigest

/** A table the file owns. Variants of `LuaSymType` reach it by `TableRef(local)`. */
class LuaSymTable(
    val local: Int,
    val className: String?,
    val fields: Map<String, LuaSymType>,
    val bases: List<LuaSymType>,
    val indexValue: LuaSymType?,
    /** Index of the base whose class names an unnamed table takes; -1 for none. */
    val nameFromBase: Int,
    /** Holds only members attached to a class by name. */
    val methodPart: Boolean,
    /** Fields a `@field` or a `---@type` field write declares; a later write adds nothing to them (I4, I5, I8). */
    val declaredFields: Set<String> = emptySet(),
)

data class LuaSymParam(
    val name: String,
    val type: LuaSymType?,
    /** A call may omit it: `---@param p? T`, `p T?`, `p T|nil`, or `fun(p?: T)` (Gap 2.11). */
    val optional: Boolean = false,
)

class LuaSymFunction(
    val local: Int,
    val generics: List<String>,
    val params: List<LuaSymParam>,
    val declaredReturns: List<LuaSymType>?,
    val inferredReturns: List<LuaSymType>,
    val declaredSignature: Boolean,
    val implicitSelf: Boolean,
    /** Declared with `---@param` tags and no `@overload`: a caller in another file counts its arguments (BUG-38). */
    val paramTagged: Boolean = false,
    /** Each of [generics]' `---@generic T : Bound` bound, by position; null for an unbounded one (BUG-151). */
    val bounds: List<LuaSymType?> = emptyList(),
)

/** A write into a table this file does not own (rule I12). */
class LuaSummaryPatch(
    val root: LuaSymType,
    val path: List<String>,
    val value: LuaSymType,
)

/**
 * The only place a summary holds a source offset: start offsets by local table and function id, and per table the
 * `@field` tag of each of its `declaredFields`, in their order, as offset plus one, 0 for none (BUG-150).
 */
class LuaSummaryLocations(
    val tables: IntArray,
    val functions: IntArray,
    val fields: List<IntArray> = emptyList(),
) {
    /** The start offset of the tag declaring the [index]th declared field of table [table], or null. */
    fun fieldOffset(
        table: Int,
        index: Int,
    ): Int? {
        val stored = fields.getOrNull(table)?.getOrNull(index) ?: return null
        return if (stored > 0) stored - 1 else null
    }

    override fun equals(other: Any?): Boolean =
        other is LuaSummaryLocations &&
            tables.contentEquals(other.tables) &&
            functions.contentEquals(other.functions) &&
            fields.size == other.fields.size &&
            fields.indices.all { fields[it].contentEquals(other.fields[it]) }

    override fun hashCode(): Int =
        31 * (31 * tables.contentHashCode() + functions.contentHashCode()) + fields.sumOf { it.contentHashCode() }
}

/** One file's summary: a flat file-local graph; every cross-reference is by id (design §3.1). */
class LuaFileSummary(
    val export: LuaSymType,
    val globals: Map<String, LuaSymType>,
    val classParts: Map<String, List<Int>>,
    val classGenerics: Map<String, List<String>>,
    val aliases: Map<String, LuaSymType>,
    val patches: List<LuaSummaryPatch>,
    val declarations: Map<String, LuaSymType>,
    val vars: List<List<LuaSymType>>,
    val tables: List<LuaSymTable>,
    val functions: List<LuaSymFunction>,
    val terms: List<LuaSymType>,
    val locations: LuaSummaryLocations,
)

/** The index's value type. */
sealed class LuaSummaryEntry {
    /** Marks a file that owns the key it is stored under. */
    object Owner : LuaSummaryEntry()

    class Summary(
        val summary: LuaFileSummary,
    ) : LuaSummaryEntry() {
        val digest: ByteArray by lazy(LazyThreadSafetyMode.PUBLICATION) { LuaFileSummaryExternalizer.digestOf(summary) }

        /**
         * Digest plus locations: `MapInputDataDiffBuilder` skips a value that compares equal, so an
         * entry whose offsets moved must not compare equal to the stored one.
         */
        override fun equals(other: Any?): Boolean =
            other is Summary && digest.contentEquals(other.digest) && summary.locations == other.summary.locations

        override fun hashCode(): Int = digest.contentHashCode()
    }
}

internal fun sha256(bytes: ByteArray): ByteArray = MessageDigest.getInstance("SHA-256").digest(bytes)
