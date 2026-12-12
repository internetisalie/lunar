package net.internetisalie.lunar.lang.psi.types.link

/**
 * A map read through to [base] and copied on its first write, so an unwritten map is shared, not copied.
 * [result] hands the map out and makes it the new base, so a later write copies again and never reaches a
 * state already built.
 */
internal class LuaCopyOnWrite<K, V>(
    private var base: Map<K, V>,
) {
    private var copy: HashMap<K, V>? = null

    operator fun get(key: K): V? = (copy ?: base)[key]

    fun put(
        key: K,
        value: V,
    ) {
        writable()[key] = value
    }

    fun remove(key: K) {
        if (key in (copy ?: base)) writable().remove(key)
    }

    fun result(): Map<K, V> {
        copy?.let {
            base = it
            copy = null
        }
        return base
    }

    private fun writable(): HashMap<K, V> = copy ?: HashMap(base).also { copy = it }
}

/** A map of shards, each copied on its first write, for the read graph's sharded maps (design §3.5 State). */
private class LuaShardedCopy(
    base: Map<Int, Map<Long, LongArray>>,
) {
    private val outer = LuaCopyOnWrite(base)
    private val written = HashMap<Int, LuaCopyOnWrite<Long, LongArray>>()

    operator fun get(key: Long): LongArray? = shardOf(key)[key]

    fun put(
        key: Long,
        value: LongArray,
    ) {
        shardOf(key).put(key, value)
    }

    fun result(): Map<Int, Map<Long, LongArray>> {
        written.forEach { (shard, map) -> outer.put(shard, map.result()) }
        return outer.result()
    }

    private fun shardOf(key: Long): LuaCopyOnWrite<Long, LongArray> {
        val shard = LuaLinkKeys.fileOf(key)
        return written.getOrPut(shard) { LuaCopyOnWrite(outer[shard] ?: emptyMap()) }
    }
}

/** Name-keyed shards, each copied on its first write, for the lookups' maps (design §3.5 Lookups). */
private class LuaNamedShards<V>(
    private val base: List<Map<String, V>>,
) {
    private val written = HashMap<Int, LuaCopyOnWrite<String, V>>()

    fun put(
        key: String,
        value: V,
    ) {
        val shard = LuaLinkLookups.shardOf(key)
        written.getOrPut(shard) { LuaCopyOnWrite(base[shard]) }.put(key, value)
    }

    fun result(): List<Map<String, V>> = base.mapIndexed { i, shard -> written[i]?.result() ?: shard }
}

/**
 * The next state, built over [base] (design §3.5 State): every map is copied on its first write, the read
 * graph, lookups and watches per shard. `wanted` follows every file added or replaced, and `named` every watch
 * recorded. One builder per attempt, on the attempt's thread only.
 */
internal class LuaLinkStateBuilder(
    private val base: LuaLinkState,
) {
    private val files = LuaCopyOnWrite(base.files)
    private val reads = LuaShardedCopy(base.graph.reads)
    private val readers = LuaShardedCopy(base.graph.readers)
    private val pendingReaders = HashMap<Long, MutableList<Long>>()
    private val owners = LuaNamedShards(base.lookups.owners)
    private val modules = LuaNamedShards(base.lookups.modules)
    private var noSummary: Set<Int> = base.lookups.noSummary
    private val watchShards = HashMap<Int, LuaCopyOnWrite<LuaExportKey, LuaLinkWatch>>()
    private val wanted = LuaCopyOnWrite(base.watches.wanted)
    private val named = LuaCopyOnWrite(base.watches.named)

    /** The seen stamp the built state carries. */
    var seen: LuaLinkSeen = base.seen

    fun fileOf(fileId: Int): LuaLinkFileState? = files[fileId]

    /** Adds or replaces a file, moving the wanted count of each key its wants name. */
    fun putFile(state: LuaLinkFileState) {
        files[state.file.fileId]?.let { old -> old.wants.keys.forEach { count(it, -1) } }
        state.wants.keys.forEach { count(it, 1) }
        files.put(state.file.fileId, state)
    }

    /** Sets [cell]'s reads, and adds [cell] to the readers of each key it read. */
    fun putReads(
        cell: Long,
        keys: LongArray,
    ) {
        reads.put(cell, keys)
        keys.forEach { pendingReaders.getOrPut(it) { mutableListOf() } += cell }
    }

    /** Adds a session's new lookup entries (design §3.5 Lookups). */
    fun putLookups(found: LuaLinkFound) {
        found.owners.forEach { (key, memo) -> owners.put(key, memo) }
        found.modules.forEach { (name, memo) -> modules.put(name, memo) }
        if (!noSummary.containsAll(found.noSummary)) noSummary = noSummary + found.noSummary
    }

    fun watchOf(key: LuaExportKey): LuaLinkWatch? = watchShard(key)[key]

    /** Records [watch] for [key], moving `named` from the old watch's OWNERS reads to the new one's. */
    fun putWatch(
        key: LuaExportKey,
        watch: LuaLinkWatch,
    ) {
        val shard = watchShard(key)
        shard[key]?.let { old -> ownersRead(old).forEach { name(it, key, false) } }
        ownersRead(watch).forEach { name(it, key, true) }
        shard.put(key, watch)
    }

    fun build(generation: Long): LuaLinkState {
        pendingReaders.forEach { (key, added) -> readers.put(key, merged(readers[key], added)) }
        pendingReaders.clear()
        val shards = base.watches.shards.mapIndexed { i, shard -> watchShards[i]?.result() ?: shard }
        return LuaLinkState(
            generation,
            base.names,
            files.result(),
            LuaLinkReadGraph(reads.result(), readers.result()),
            LuaLinkLookups(owners.result(), modules.result(), noSummary),
            LuaLinkWatches(shards, wanted.result(), named.result()),
            seen,
            base.byKey,
        )
    }

    private fun watchShard(key: LuaExportKey): LuaCopyOnWrite<LuaExportKey, LuaLinkWatch> {
        val shard = LuaLinkWatches.shardOf(key)
        return watchShards.getOrPut(shard) { LuaCopyOnWrite(base.watches.shards[shard]) }
    }

    /** The index keys of [watch]'s recorded OWNERS reads. */
    private fun ownersRead(watch: LuaLinkWatch): List<String> =
        watch.reads
            .orEmptyReads()
            .filter { isOwnersRead(it) }
            .map { base.names.name(LuaLinkKeys.indexOf(it)) }

    private fun name(
        indexKey: String,
        key: LuaExportKey,
        add: Boolean,
    ) {
        val current = named[indexKey].orEmpty()
        val next = if (add) current + key else current - key
        if (next.isEmpty()) named.remove(indexKey) else named.put(indexKey, next)
    }

    private fun count(
        indexKey: String,
        delta: Int,
    ) {
        val next = (wanted[indexKey] ?: 0) + delta
        if (next == 0) wanted.remove(indexKey) else wanted.put(indexKey, next)
    }

    private companion object {
        val OWNERS_KIND = LuaLinkKeys.kindOf(LuaLinkKeys.entry(LuaLinkEntryKind.OWNERS, 0, 0))

        fun isOwnersRead(key: Long): Boolean = LuaLinkKeys.kindOf(key) == OWNERS_KIND

        fun LongArray?.orEmptyReads(): LongArray = this ?: LuaLinkReadRecorder.EMPTY

        /** [existing] and [added], sorted and de-duplicated. */
        fun merged(
            existing: LongArray?,
            added: List<Long>,
        ): LongArray = ((existing ?: LuaLinkReadRecorder.EMPTY).asList() + added).toSortedSet().toLongArray()
    }
}
