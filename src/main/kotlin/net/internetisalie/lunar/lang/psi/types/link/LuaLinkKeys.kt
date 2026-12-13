package net.internetisalie.lunar.lang.psi.types.link

import org.jetbrains.annotations.TestOnly
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicInteger

/** What a recorded read names besides a cell (design §3.5 Keys); kind code `5 + ordinal`. */
internal enum class LuaLinkEntryKind {
    STRUCT_VAR,
    STRUCT_TABLE,
    STRUCT_FUNCTION,
    CLASS,
    ALIAS,
    GLOBAL_DECL,
    PATCH_KEY,
    OWNERS,
    MODULE,
    DECL,
    SUMMARY,
}

/** A cell or entry key: `kind shl 59 or fileId shl 28 or index` (design §3.5 Keys). */
internal object LuaLinkKeys {
    const val INDEX_LIMIT = 1 shl 28
    private const val FIRST_ENTRY_KIND = 5
    private const val KIND_SHIFT = 59
    private const val FILE_SHIFT = 28
    private const val FILE_MASK = 0x7fffffffL

    fun cell(
        kind: LuaLinkCellKind,
        fileId: Int,
        index: Int,
    ): Long = key(kind.ordinal, fileId, index)

    fun entry(
        kind: LuaLinkEntryKind,
        fileId: Int,
        index: Int,
    ): Long = key(FIRST_ENTRY_KIND + kind.ordinal, fileId, index)

    fun kindOf(key: Long): Int = (key ushr KIND_SHIFT).toInt()

    fun fileOf(key: Long): Int = ((key ushr FILE_SHIFT) and FILE_MASK).toInt()

    fun indexOf(key: Long): Int = (key and (INDEX_LIMIT - 1).toLong()).toInt()

    fun isCell(key: Long): Boolean = kindOf(key) < FIRST_ENTRY_KIND

    private fun key(
        kind: Int,
        fileId: Int,
        index: Int,
    ): Long {
        require(index >= 0) { "TYPE-25 link: negative key index $index" }
        if (index >= INDEX_LIMIT) throw LuaLinkKeyOverflow("TYPE-25 link: key index $index does not fit 28 bits")
        require(fileId >= 0) { "TYPE-25 link: negative file id $fileId" }
        return (kind.toLong() shl KIND_SHIFT) or (fileId.toLong() shl FILE_SHIFT) or index.toLong()
    }
}

/** A key index past 28 bits (design §3.5 Keys): the link or relink that meets it drops, as INDEX_OVERFLOW. */
internal class LuaLinkKeyOverflow(
    message: String,
) : IllegalArgumentException(message)

/**
 * An append-only table of names, each with a stable id (design §3.5 Keys). Shared by every attempt on one
 * state, so concurrent: ids are assigned by `computeIfAbsent`. Ids start at [firstId], 0 outside tests.
 */
internal class LuaLinkNames(
    firstId: Int = 0,
) {
    private val ids = ConcurrentHashMap<String, Int>()
    private val byId = ConcurrentHashMap<Int, String>()
    private val next = AtomicInteger(firstId)

    fun id(name: String): Int =
        ids.computeIfAbsent(name) {
            next.getAndIncrement().also { id -> byId[id] = name }
        }

    fun name(id: Int): String = checkNotNull(byId[id]) { "TYPE-25 link: no name with id $id" }

    /** How many names have an id (the relink sweep's memory proxy). */
    fun size(): Int = ids.size
}

/**
 * The history-free key order (design §3.5 Key order): file URL (an unknown file after every URL), kind, then
 * the index for VAR, EXPORT, PATCH and every entry, the current entry number for HOLE (one with none after every
 * HOLE of its file that has one, by name id), and the name text for GLOBAL.
 */
internal class LuaLinkKeyOrder(
    private val names: LuaLinkNames,
    private val fileOf: (Int) -> LuaLinkFile?,
) : Comparator<Long> {
    private val order: Comparator<Long> =
        compareBy<Long, String?>(nullsLast()) { fileOf(LuaLinkKeys.fileOf(it))?.url }
            .thenBy { LuaLinkKeys.kindOf(it) }
            .then { a, b -> withinKind(a, b) }

    override fun compare(
        a: Long,
        b: Long,
    ): Int = order.compare(a, b)

    private fun withinKind(
        a: Long,
        b: Long,
    ): Int =
        when (LuaLinkKeys.kindOf(a)) {
            LuaLinkCellKind.GLOBAL.ordinal -> nameOf(a).compareTo(nameOf(b))
            LuaLinkCellKind.HOLE.ordinal -> HOLE_ORDER.compare(holeEntry(a), holeEntry(b))
            else -> LuaLinkKeys.indexOf(a).compareTo(LuaLinkKeys.indexOf(b))
        }

    private fun nameOf(key: Long): String = names.name(LuaLinkKeys.indexOf(key))

    /** A HOLE key's current entry number (null when its file no longer has it) and its name id. */
    private fun holeEntry(key: Long): Pair<Int?, Int> {
        val id = LuaLinkKeys.indexOf(key)
        return fileOf(LuaLinkKeys.fileOf(key))?.entryOfHole(id, names) to id
    }

    companion object {
        private val HOLE_ORDER: Comparator<Pair<Int?, Int>> =
            compareBy<Pair<Int?, Int>, Int?>(nullsLast()) { it.first }.thenBy { it.second }

        /** Plain `Long` order: the fuzzer's second order. */
        @TestOnly
        val BY_KEY: Comparator<Long> = naturalOrder()
    }
}
