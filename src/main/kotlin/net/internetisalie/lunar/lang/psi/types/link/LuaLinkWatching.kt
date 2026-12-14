package net.internetisalie.lunar.lang.psi.types.link

import com.intellij.openapi.vfs.VirtualFile
import com.intellij.openapi.vfs.VirtualFileManager

/** An answer and the reads recorded while it was computed, in one level. */
internal class LuaRecorded<T>(
    val value: T,
    val reads: LongArray,
)

/** A key's [answer] and its conversion [mapped]; the watch renders [answer] alone (design §3.7, Conversion). */
internal class LuaLinkMapped<R>(
    val answer: Any,
    val mapped: R?,
)

/** A query's answer and the watch recorded while computing and rendering it, in one level. */
internal class LuaAnswered<T>(
    val value: T?,
    val watch: LuaLinkWatch,
)

/** What a rewatch reads and writes: the service's run, the builder of the next state, the generation a bump moves to. */
internal class LuaRewatchScope(
    val run: LuaLinkRun,
    val builder: LuaLinkStateBuilder,
    val generation: Long,
)

/**
 * Records watches (design §3.5 Watches) in [session], which answers one key only, so no memo filled for one
 * watch answers another. A new watch is bumped at [generation].
 */
internal class LuaLinkWatching(
    private val session: LuaLinkSession,
    private val recorder: LuaLinkReadRecorder,
    private val generation: Long,
) {
    /** [key]'s watch: its closure linked first, then its answer and digest rendering read in one level. */
    fun watch(key: LuaExportKey): LuaLinkWatch = answer(key, answerOf(key)).watch

    /**
     * [key]'s closure linked first, then [answer] computed and its digest rendering read in one level: the
     * value is the query's answer, and the level's reads are its watch's.
     */
    fun <T> answer(
        key: LuaExportKey,
        answer: (LuaLinkSession) -> T?,
    ): LuaAnswered<T> {
        session.linkFor(key)
        val rendered = recorded { answer(session).let { it to renderingOf(it) } }
        val digest = sha256(rendered.value.second.toByteArray(Charsets.UTF_8))
        return LuaAnswered(rendered.value.first, LuaLinkWatch(digest, rendered.reads, generation))
    }

    /** [answer] inside one read level of the session's recorder; the level is closed whatever happens. */
    fun <T> recorded(answer: () -> T): LuaRecorded<T> {
        recorder.begin()
        val value = runCatching(answer).onFailure { recorder.end() }.getOrThrow()
        return LuaRecorded(value, recorder.end())
    }

    /**
     * An answer's digest rendering: [LuaLinkRendering] of a value, a class as `name=rendering;` in name order;
     * none is empty.
     */
    private fun renderingOf(value: Any?): String =
        when (value) {
            is LuaLinkValue -> rendering(value)
            is LuaLinkedClass -> classRendering(value)
            is LuaLinkMapped<*> -> renderingOf(value.answer)
            else -> ""
        }

    /** Design §3.5: the shape, `B[…]G[…]F[…]A<alias>;`, then `name=rendering;` per member in name order. */
    private fun classRendering(linked: LuaLinkedClass): String {
        val shape = linked.shape
        val head =
            "B[${shape.bases.joinToString(",")}]G[${shape.generics.names.joinToString(",")}]" +
                "F[${shape.generics.fields.entries.joinToString("") { (field, generic) -> "$field=$generic;" }}]" +
                "A${shape.alias?.let { rendering(it) }.orEmpty()};"
        return head + linked.members.entries.joinToString("") { (name, value) -> "$name=${rendering(value)};" }
    }

    private fun rendering(value: LuaLinkValue): String = LuaLinkRendering.render(value, session.reader)

    companion object {
        /** [key]'s answer, as the service's query computes it. */
        internal fun answerOf(key: LuaExportKey): (LuaLinkSession) -> Any? =
            when (key) {
                is LuaExportKey.Module -> { linked -> fileOf(key.fileId)?.let { linked.export(it) } }
                is LuaExportKey.Global -> { linked -> linked.global(key.name) }
                is LuaExportKey.Class -> { linked -> linked.linkedClass(key.name) }
                is LuaExportKey.Declaration -> { linked ->
                    fileOf(key.fileId)?.let { linked.declaration(it, key.path) }
                }
            }

        private fun fileOf(fileId: Int): VirtualFile? = VirtualFileManager.getInstance().findFileById(fileId)

        /**
         * Design §3.5 Watches, after a relink: answers again every watch whose reads hold a cell whose value
         * changed, a removed cell or a dirty entry, each in a session of its own over the state being built, in
         * watch order; a watch whose digest moved is bumped to the scope's generation. Whether any was bumped.
         */
        fun rewatch(
            scope: LuaRewatchScope,
            outcome: LuaRelinkOutcome,
            seeds: LuaRelinkSeeds,
        ): Boolean {
            val moved = HashSet<Long>()
            listOf(outcome.changed, seeds.removed, seeds.dirtyEntries).forEach { keys -> keys.forEach { moved += it } }
            if (moved.isEmpty()) return false
            val stale = scope.builder.watches().filterValues { watch -> watch.reads?.any { it in moved } == true }
            return LuaWatchOrder.sorted(stale.keys).fold(false) { bumped, key ->
                rewatchOne(scope, key, stale.getValue(key)) || bumped
            }
        }

        /** [key] answered again over the scope's state; its new watch recorded, bumped when its digest moved. */
        private fun rewatchOne(
            scope: LuaRewatchScope,
            key: LuaExportKey,
            old: LuaLinkWatch,
        ): Boolean {
            val builder = scope.builder
            val session = scope.run.session(builder.build(scope.generation))
            val fresh = LuaLinkWatching(session, session.recorder, scope.generation).watch(key)
            LuaLinkFileStates(scope.run.project, builder.base.names).addLinked(builder, session)
            val bumped = !fresh.digest.contentEquals(old.digest)
            builder.putWatch(
                key,
                LuaLinkWatch(fresh.digest, fresh.reads, if (bumped) scope.generation else old.bumpedAt),
            )
            return bumped
        }
    }
}

/** Design §3.5's watch order: kind (`Module`, `Global`, `Class`, `Declaration`), then file URL or name, then path. */
private object LuaWatchOrder {
    fun sorted(keys: Collection<LuaExportKey>): List<LuaExportKey> =
        keys.sortedWith(compareBy<LuaExportKey> { kindOf(it) }.thenBy { nameOf(it) }.thenBy { pathOf(it) })

    private fun kindOf(key: LuaExportKey): Int =
        when (key) {
            is LuaExportKey.Module -> 0
            is LuaExportKey.Global -> 1
            is LuaExportKey.Class -> 2
            is LuaExportKey.Declaration -> 3
        }

    private fun nameOf(key: LuaExportKey): String =
        when (key) {
            is LuaExportKey.Module -> urlOf(key.fileId)
            is LuaExportKey.Global -> key.name
            is LuaExportKey.Class -> key.name
            is LuaExportKey.Declaration -> urlOf(key.fileId)
        }

    private fun pathOf(key: LuaExportKey): String = (key as? LuaExportKey.Declaration)?.path.orEmpty()

    private fun urlOf(fileId: Int): String =
        VirtualFileManager
            .getInstance()
            .findFileById(fileId)
            ?.url
            .orEmpty()
}
