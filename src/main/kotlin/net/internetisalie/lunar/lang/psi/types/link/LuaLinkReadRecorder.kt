package net.internetisalie.lunar.lang.psi.types.link

/**
 * Collects what one cell's computation, or one query, reads (design §3.5 Recorded reads): cell and entry keys,
 * plus the OWNERS and MODULE answers. One level only, so a query links its missing closure before its own
 * [begin]; with none open every call is a no-op and [since] is empty.
 */
internal class LuaLinkReadRecorder(
    val names: LuaLinkNames,
) {
    private var keys = LongArray(INITIAL_CAPACITY)
    private var size = 0

    /** Whether a level is open, so a caller can skip building a key nobody records. */
    var isOpen: Boolean = false
        private set

    /** Each OWNERS answer: the owners' file ids, sorted. */
    val owners: MutableMap<String, IntArray> = HashMap()

    /** Each MODULE answer: the module's file id, or -1 for none. */
    val modules: MutableMap<String, Int> = HashMap()

    fun begin() {
        check(!isOpen) { "TYPE-25 link: a read level is already open" }
        isOpen = true
        size = 0
    }

    /** The level's reads, sorted and de-duplicated; closes it. */
    fun end(): LongArray {
        check(isOpen) { "TYPE-25 link: no read level is open" }
        val reads = sortedDistinct(0)
        isOpen = false
        size = 0
        return reads
    }

    fun cell(
        kind: LuaLinkCellKind,
        fileId: Int,
        index: Int,
    ) {
        if (isOpen) append(LuaLinkKeys.cell(kind, fileId, index))
    }

    fun global(
        fileId: Int,
        name: String,
    ) {
        if (isOpen) cell(LuaLinkCellKind.GLOBAL, fileId, names.id(name))
    }

    fun entry(
        kind: LuaLinkEntryKind,
        fileId: Int,
        index: Int,
    ) {
        if (isOpen) append(LuaLinkKeys.entry(kind, fileId, index))
    }

    fun named(
        kind: LuaLinkEntryKind,
        fileId: Int,
        name: String,
    ) {
        if (isOpen) entry(kind, fileId, names.id(name))
    }

    /** The number of keys appended so far in the open level. */
    fun mark(): Int = size

    /** The keys appended after [mark], sorted and de-duplicated; empty with none open. */
    fun since(mark: Int): LongArray = if (isOpen) sortedDistinct(mark) else EMPTY

    /** Appends each of [reads], as if read again. */
    fun replay(reads: LongArray) {
        if (isOpen) reads.forEach { append(it) }
    }

    private fun append(key: Long) {
        if (size == keys.size) keys = keys.copyOf(keys.size * 2)
        keys[size++] = key
    }

    private fun sortedDistinct(from: Int): LongArray {
        val sorted = keys.copyOfRange(from.coerceAtMost(size), size).also { it.sort() }
        val distinct = LongArray(sorted.size)
        val count =
            sorted.indices.fold(0) { written, i ->
                if (i > 0 && sorted[i - 1] == sorted[i]) {
                    written
                } else {
                    distinct[written] = sorted[i]
                    written + 1
                }
            }
        return distinct.copyOf(count)
    }

    companion object {
        private const val INITIAL_CAPACITY = 64
        val EMPTY = LongArray(0)
    }
}
