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

    /** The current map, read through: a later write may show in it, so copy it before writing while iterating. */
    fun view(): Map<K, V> = copy ?: base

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

    fun remove(key: Long) {
        shardOf(key).remove(key)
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

    operator fun get(key: String): V? = shardOf(key)[key]

    fun put(
        key: String,
        value: V,
    ) {
        shardOf(key).put(key, value)
    }

    fun remove(key: String) {
        shardOf(key).remove(key)
    }

    /** Every entry, shard by shard. */
    fun entries(): Sequence<Map.Entry<String, V>> =
        base.indices.asSequence().flatMap { (written[it]?.view() ?: base[it]).entries.asSequence() }

    fun result(): List<Map<String, V>> = base.mapIndexed { i, shard -> written[i]?.result() ?: shard }

    private fun shardOf(key: String): LuaCopyOnWrite<String, V> {
        val shard = LuaLinkLookups.shardOf(key)
        return written.getOrPut(shard) { LuaCopyOnWrite(base[shard]) }
    }
}

/**
 * Each read graph change of one attempt: the readers added to and removed from each key, applied to the
 * graph's readers on build (design §3.5 State).
 */
private class LuaReaderDelta {
    private val added = HashMap<Long, MutableSet<Long>>()
    private val removed = HashMap<Long, MutableSet<Long>>()

    fun add(
        key: Long,
        reader: Long,
    ) {
        removed[key]?.remove(reader)
        added.getOrPut(key) { HashSet() } += reader
    }

    fun drop(
        key: Long,
        reader: Long,
    ) {
        added[key]?.remove(reader)
        removed.getOrPut(key) { HashSet() } += reader
    }

    /** [base]'s readers with this delta applied. */
    fun applied(
        key: Long,
        base: LongArray?,
    ): Set<Long> {
        val readers = base?.toHashSet() ?: HashSet()
        removed[key]?.let { readers.removeAll(it) }
        added[key]?.let { readers.addAll(it) }
        return readers
    }

    fun keys(): Set<Long> = added.keys + removed.keys

    fun clear() {
        added.clear()
        removed.clear()
    }
}

/** One watch [key] entering ([add]) or leaving a read index. */
private class LuaWatchMark(
    val key: LuaExportKey,
    val add: Boolean,
)

/**
 * The next state, built over [base] (design §3.5 State): every map is copied on its first write, the read
 * graph, lookups and watches per shard. `wanted` follows every file added, replaced or removed, and `named`
 * and `filed` every watch recorded, cleared or bumped. A file's cells are copied before this builder writes them, unless
 * this builder put them. One builder per attempt, on the attempt's thread only; [build] may run more than
 * once, each state sharing nothing a later write changes.
 */
internal class LuaLinkStateBuilder(
    val base: LuaLinkState,
) {
    private val files = LuaCopyOnWrite(base.files)
    private val freshCells = HashSet<Int>()
    private val reads = LuaShardedCopy(base.graph.reads)
    private val readers = LuaShardedCopy(base.graph.readers)
    private val readerDelta = LuaReaderDelta()
    private val owners = LuaNamedShards(base.lookups.owners)
    private val modules = LuaNamedShards(base.lookups.modules)
    private var noSummary: Set<Int> = base.lookups.noSummary
    private val watchShards = HashMap<Int, LuaCopyOnWrite<LuaExportKey, LuaLinkWatch>>()
    private val wanted = LuaCopyOnWrite(base.watches.wanted)
    private val named = LuaCopyOnWrite(base.watches.index.named)
    private val filed = LuaCopyOnWrite(base.watches.index.filed)

    /** The seen stamp the built state carries. */
    var seen: LuaLinkSeen = base.seen

    fun fileOf(fileId: Int): LuaLinkFileState? = files[fileId]

    /** Every file of the state being built. */
    fun fileStates(): List<LuaLinkFileState> = files.view().values.toList()

    /** Adds or replaces a file, moving the wanted count of each key its wants name; its cells are this builder's. */
    fun putFile(state: LuaLinkFileState) {
        files[state.file.fileId]?.let { old -> old.wants.keys.forEach { count(it, -1) } }
        state.wants.keys.forEach { count(it, 1) }
        files.put(state.file.fileId, state)
        freshCells += state.file.fileId
    }

    /** Records the change count a clean file was seen at (design §3.5 step 2, cutoff 1), keeping its cells. */
    fun recount(
        fileId: Int,
        count: Long,
    ) {
        val old = files[fileId] ?: return
        if (old.count != count) files.put(fileId, old.with(count = count))
    }

    /** Removes a file, and the wanted count of each key its wants name; its cells' reads stay until removed. */
    fun removeFile(fileId: Int) {
        val old = files[fileId] ?: return
        old.wants.keys.forEach { count(it, -1) }
        files.remove(fileId)
        freshCells -= fileId
    }

    /** [fileId]'s cells, copied first unless this builder put them, so a published state's cells are never written. */
    fun writableCells(fileId: Int): LuaLinkCells? {
        val state = files[fileId] ?: return null
        if (fileId in freshCells) return state.cells
        val copied = state.cells.copy()
        files.put(fileId, state.with(cells = copied))
        freshCells += fileId
        return copied
    }

    fun readsOf(cell: Long): LongArray? = reads[cell]

    /** [key]'s readers in the state being built. */
    fun readersOf(key: Long): Set<Long> = readerDelta.applied(key, readers[key])

    /** Sets [cell]'s reads, replacing its old ones, and moves [cell] between the readers of each key. */
    fun putReads(
        cell: Long,
        keys: LongArray,
    ) {
        val old = reads[cell]
        reads.put(cell, keys)
        if (old == null) {
            keys.forEach { readerDelta.add(it, cell) }
            return
        }
        val oldSet = old.toHashSet()
        val newSet = keys.toHashSet()
        old.forEach { if (it !in newSet) readerDelta.drop(it, cell) }
        keys.forEach { if (it !in oldSet) readerDelta.add(it, cell) }
    }

    /** Removes [cell]'s reads, and [cell] from the readers of each key it read. */
    fun removeReads(cell: Long) {
        val old = reads[cell] ?: return
        reads.remove(cell)
        old.forEach { readerDelta.drop(it, cell) }
    }

    /** Adds a session's new lookup entries (design §3.5 Lookups). */
    fun putLookups(found: LuaLinkFound) {
        found.owners.forEach { (key, memo) -> owners.put(key, memo) }
        found.modules.forEach { (name, memo) -> modules.put(name, memo) }
        if (!noSummary.containsAll(found.noSummary)) noSummary = noSummary + found.noSummary
    }

    fun ownersOf(key: String): LuaOwnersMemo? = owners[key]

    fun moduleOf(name: String): LuaModuleMemo? = modules[name]

    /**
     * Design §3.5 Lookups: every owners and modules entry with a read in [suspectReads], or every entry when
     * [structureMoved]; one pass over the shards.
     */
    fun suspectLookups(
        suspectReads: Set<Long>,
        structureMoved: Boolean,
    ): List<LuaLookupKey> {
        val suspect: (LongArray) -> Boolean = { reads -> structureMoved || reads.any { it in suspectReads } }
        val ownersKeys = owners.entries().filter { suspect(it.value.reads) }.map { LuaLookupKey.Owners(it.key) }
        val moduleKeys = modules.entries().filter { suspect(it.value.reads) }.map { LuaLookupKey.Module(it.key) }
        return (ownersKeys + moduleKeys).toList()
    }

    /** Replaces the owners entry of [key]; null removes it. */
    fun replaceOwners(
        key: String,
        memo: LuaOwnersMemo?,
    ) {
        if (memo == null) owners.remove(key) else owners.put(key, memo)
    }

    /** Replaces the modules entry of [name]; null removes it. */
    fun replaceModule(
        name: String,
        memo: LuaModuleMemo?,
    ) {
        if (memo == null) modules.remove(name) else modules.put(name, memo)
    }

    /** Design §3.5 Lookups: every changed file leaves `noSummary`, and a structure move empties it. */
    fun clearNoSummary(
        changedIds: Set<Int>,
        structureMoved: Boolean,
    ) {
        noSummary = if (structureMoved) emptySet() else noSummary - changedIds
    }

    fun noSummary(): Set<Int> = noSummary

    fun wanted(indexKey: String): Int = wanted[indexKey] ?: 0

    fun watchOf(key: LuaExportKey): LuaLinkWatch? = watchShard(key)[key]

    /** Every watch of the state being built. */
    fun watches(): Map<LuaExportKey, LuaLinkWatch> =
        base.watches.shards.indices.fold(HashMap()) { all, i ->
            all.apply { putAll(watchShards[i]?.view() ?: base.watches.shards[i]) }
        }

    /** The watches whose recorded OWNERS reads name [indexKey]. */
    fun namedWatches(indexKey: String): Set<LuaExportKey> = named[indexKey].orEmpty()

    /** The watches with a recorded read keyed to file [fileId]. */
    fun filedWatches(fileId: Int): Set<LuaExportKey> = filed[fileId].orEmpty()

    /** Records [watch] for [key], moving `named` and `filed` from the old watch's reads to the new one's. */
    fun putWatch(
        key: LuaExportKey,
        watch: LuaLinkWatch,
    ) {
        val shard = watchShard(key)
        shard[key]?.let { old -> index(old, key, false) }
        index(watch, key, true)
        shard.put(key, watch)
    }

    /** Design §3.5 step 2: bumps [key]'s watch to [generation] and clears its reads, so it leaves the indexes. */
    fun bumpWatch(
        key: LuaExportKey,
        generation: Long,
    ) {
        val old = watchOf(key) ?: return
        putWatch(key, LuaLinkWatch(old.digest, null, generation))
    }

    fun build(generation: Long): LuaLinkState {
        readerDelta.keys().forEach { key ->
            val current = readersOf(key)
            if (current.isEmpty()) readers.remove(key) else readers.put(key, current.sorted().toLongArray())
        }
        readerDelta.clear()
        val shards = base.watches.shards.mapIndexed { i, shard -> watchShards[i]?.result() ?: shard }
        return LuaLinkState(
            generation,
            base.names,
            files.result(),
            LuaLinkReadGraph(reads.result(), readers.result()),
            LuaLinkLookups(owners.result(), modules.result(), noSummary),
            LuaLinkWatches(shards, wanted.result(), LuaWatchIndex(named.result(), filed.result())),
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

    /** Adds [key] to (or removes it from) `named` and `filed` for each of [watch]'s reads. */
    private fun index(
        watch: LuaLinkWatch,
        key: LuaExportKey,
        add: Boolean,
    ) {
        ownersRead(watch).forEach { mark(named, it, LuaWatchMark(key, add)) }
        filesRead(watch).forEach { mark(filed, it, LuaWatchMark(key, add)) }
    }

    /** The file ids [watch]'s reads are keyed to: every read but OWNERS and MODULE, which carry no file. */
    private fun filesRead(watch: LuaLinkWatch): Set<Int> =
        watch.reads
            .orEmptyReads()
            .filter { !isFileless(it) }
            .map { LuaLinkKeys.fileOf(it) }
            .toSet()

    private fun <K> mark(
        index: LuaCopyOnWrite<K, Set<LuaExportKey>>,
        at: K,
        mark: LuaWatchMark,
    ) {
        val current = index[at].orEmpty()
        val next = if (mark.add) current + mark.key else current - mark.key
        if (next.isEmpty()) index.remove(at) else index.put(at, next)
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

        val MODULE_KIND = LuaLinkKeys.kindOf(LuaLinkKeys.entry(LuaLinkEntryKind.MODULE, 0, 0))

        fun isOwnersRead(key: Long): Boolean = LuaLinkKeys.kindOf(key) == OWNERS_KIND

        fun isFileless(key: Long): Boolean = LuaLinkKeys.kindOf(key).let { it == OWNERS_KIND || it == MODULE_KIND }

        fun LongArray?.orEmptyReads(): LongArray = this ?: LuaLinkReadRecorder.EMPTY
    }
}
