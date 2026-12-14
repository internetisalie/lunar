package net.internetisalie.lunar.lang.psi.types.link

import java.util.concurrent.ConcurrentHashMap

/** Why a state was dropped (design §3.5 Drop). */
internal enum class LuaDropCause {
    INPUTS,
    OWNER_OUTSIDE,
    URL_ORDER,
    CONTENT_ROOTS,
    INDEX_OVERFLOW,
    EVAL_CAP,
    COMBINATION_CAP,
    SETTLE,
    OFF_EDGE,
    INEXACT,
}

/**
 * One linked file of a state (design §3.5 State): its summary, digest, the change count it saw, owned keys,
 * wants, definition renderings and cells; [content] is its `isInContent` at its last link, and [exact] is
 * false when its SCC did not settle. The cells are never written once the state is published.
 */
internal class LuaLinkFileState(
    val file: LuaLinkFile,
    val digest: ByteArray,
    val count: Long,
    val owned: Set<String>,
    val wants: LuaLinkWants,
    val shows: LuaLinkShows,
    val cells: LuaLinkCells,
    val content: Boolean,
    val exact: Boolean,
) {
    /** This state with [file], [cells] and [count] in place of its own; everything else kept. */
    fun with(
        file: LuaLinkFile = this.file,
        cells: LuaLinkCells = this.cells,
        count: Long = this.count,
    ): LuaLinkFileState = LuaLinkFileState(file, digest, count, owned, wants, shows, cells, content, exact)
}

/** Each cell's reads and each key's readers, sharded by [LuaLinkKeys.fileOf] of the key (shard 0: OWNERS, MODULE). */
internal class LuaLinkReadGraph(
    val reads: Map<Int, Map<Long, LongArray>>,
    val readers: Map<Int, Map<Long, LongArray>>,
) {
    fun readsOf(key: Long): LongArray? = reads[LuaLinkKeys.fileOf(key)]?.get(key)

    fun readersOf(key: Long): LongArray? = readers[LuaLinkKeys.fileOf(key)]?.get(key)

    companion object {
        val EMPTY = LuaLinkReadGraph(emptyMap(), emptyMap())
    }
}

/** A lookup entry's name (design §3.5 Lookups): an owners entry by index key, a modules entry by module name. */
internal sealed class LuaLookupKey {
    data class Owners(
        val key: String,
    ) : LuaLookupKey()

    data class Module(
        val name: String,
    ) : LuaLookupKey()
}

/** An OWNERS lookup (design §3.5 Lookups): the owner file ids in URL order, and its reads, the key's OWNERS entry. */
internal class LuaOwnersMemo(
    val ids: IntArray,
    val reads: LongArray,
)

/**
 * R1's memoized answer for one module name (design §3.5 Lookups): its file id, -1 for none, and the MODULE and
 * SUMMARY reads that answer rests on.
 */
internal class LuaModuleMemo(
    val fileId: Int,
    val reads: LongArray,
)

/**
 * The index answers a session would otherwise resolve for itself (design §3.5 Lookups): [owners] per index key
 * and [modules] per module name, each in [SHARDS] maps by `key.hashCode() and 63`, and [noSummary], the ids of
 * files whose summary is null. Entries hold file ids, never a `VirtualFile`.
 */
internal class LuaLinkLookups(
    val owners: List<Map<String, LuaOwnersMemo>>,
    val modules: List<Map<String, LuaModuleMemo>>,
    val noSummary: Set<Int>,
) {
    fun owners(key: String): LuaOwnersMemo? = owners[shardOf(key)][key]

    fun module(name: String): LuaModuleMemo? = modules[shardOf(name)][name]

    companion object {
        const val SHARDS = 64

        val EMPTY = LuaLinkLookups(List(SHARDS) { emptyMap() }, List(SHARDS) { emptyMap() }, emptySet())

        fun shardOf(key: String): Int = key.hashCode() and (SHARDS - 1)
    }
}

/** Each cell's rank: its SCC's position in completion order over cell reads (design §3.5 Ranks). */
internal class LuaLinkRanks(
    val rank: Map<Long, Int>,
)

/** What the state last saw (design §3.5 State): change totals, compared URL counts and the link inputs. */
internal class LuaLinkSeen(
    val total: Long,
    val structure: Long,
    val counts: Map<String, Long>,
    val inputs: List<Any>,
) {
    companion object {
        val NONE = LuaLinkSeen(-1L, -1L, emptyMap(), emptyList())
    }
}

/** One answered key's digest, the reads it rests on (null once cleared), and the generation it last moved at. */
internal class LuaLinkWatch(
    val digest: ByteArray,
    val reads: LongArray?,
    val bumpedAt: Long,
)

/**
 * The watches' recorded reads, indexed for design §3.5 step 2: [named] maps an index key to the watches whose
 * OWNERS reads name it, and [filed] a file id to the watches with a read keyed to that file (any read but
 * OWNERS and MODULE, which carry no file).
 */
internal class LuaWatchIndex(
    val named: Map<String, Set<LuaExportKey>>,
    val filed: Map<Int, Set<LuaExportKey>>,
) {
    companion object {
        val EMPTY = LuaWatchIndex(emptyMap(), emptyMap())
    }
}

/**
 * The watches in [SHARDS] maps by `key.hashCode() and 63`, so a publish copies only the shards it touched;
 * [wanted] counts the state files whose wants name each index key, and [index] indexes the watches' reads
 * (design §3.5 step 2).
 */
internal class LuaLinkWatches(
    val shards: List<Map<LuaExportKey, LuaLinkWatch>>,
    val wanted: Map<String, Int>,
    val index: LuaWatchIndex,
) {
    operator fun get(key: LuaExportKey): LuaLinkWatch? = shards[shardOf(key)][key]

    fun all(): Map<LuaExportKey, LuaLinkWatch> = shards.fold(HashMap()) { all, shard -> all.apply { putAll(shard) } }

    companion object {
        const val SHARDS = 64

        val EMPTY = LuaLinkWatches(List(SHARDS) { emptyMap() }, emptyMap(), LuaWatchIndex.EMPTY)

        fun shardOf(key: LuaExportKey): Int = key.hashCode() and (SHARDS - 1)
    }
}

/**
 * The published link state (design §3.5 State): immutable, replaced whole by `compareAndSet`. It is closed:
 * every want of a state file resolves to state files. [byKey] orders by plain key value, for the fuzzer's
 * second order.
 */
internal class LuaLinkState(
    val generation: Long,
    val names: LuaLinkNames,
    val files: Map<Int, LuaLinkFileState>,
    val graph: LuaLinkReadGraph,
    val lookups: LuaLinkLookups,
    val watches: LuaLinkWatches,
    val seen: LuaLinkSeen,
    val byKey: Boolean,
) {
    /**
     * Design §3.7, Conversion cache: each key's converted answer over this state. No builder and no drop copies
     * it, so every new state starts empty.
     */
    internal val conversions = ConcurrentHashMap<LuaExportKey, LuaLinkConverted>()

    /** Whether a drop would change nothing a reader can see: no file, and no watch with reads. */
    fun isBlank(): Boolean = files.isEmpty() && watches.all().values.none { it.reads != null }

    /**
     * Design §3.5 Drop: an empty state one generation on, with a new name table, every watch bumped to that
     * generation with its reads cleared, and no wanted, named or filed entries.
     */
    fun dropped(): LuaLinkState {
        val next = generation + 1
        val bumped = watches.shards.map { shard -> shard.mapValues { LuaLinkWatch(it.value.digest, null, next) } }
        val emptied = LuaLinkWatches(bumped, emptyMap(), LuaWatchIndex.EMPTY)
        return LuaLinkState(
            next,
            LuaLinkNames(),
            emptyMap(),
            LuaLinkReadGraph.EMPTY,
            LuaLinkLookups.EMPTY,
            emptied,
            seen,
            byKey,
        )
    }

    companion object {
        fun empty(): LuaLinkState = empty(LuaLinkNames(), byKey = false)

        fun empty(
            names: LuaLinkNames,
            byKey: Boolean,
        ): LuaLinkState =
            LuaLinkState(
                0L,
                names,
                emptyMap(),
                LuaLinkReadGraph.EMPTY,
                LuaLinkLookups.EMPTY,
                LuaLinkWatches.EMPTY,
                LuaLinkSeen.NONE,
                byKey,
            )
    }
}

/** A converted answer, null included: a [ConcurrentHashMap] holds no null value. */
internal class LuaLinkConverted(
    val value: Any?,
)
