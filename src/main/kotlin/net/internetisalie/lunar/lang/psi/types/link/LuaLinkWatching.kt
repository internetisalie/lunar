package net.internetisalie.lunar.lang.psi.types.link

import com.intellij.openapi.vfs.VirtualFile
import com.intellij.openapi.vfs.VirtualFileManager

/** An answer and the reads recorded while it was computed, in one level. */
internal class LuaRecorded<T>(
    val value: T,
    val reads: LongArray,
)

/** A query's answer and the watch recorded while computing and rendering it, in one level. */
internal class LuaAnswered<T>(
    val value: T?,
    val watch: LuaLinkWatch,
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

    /** [key]'s answer, as the service's query computes it. */
    private fun answerOf(key: LuaExportKey): (LuaLinkSession) -> Any? =
        when (key) {
            is LuaExportKey.Module -> { linked -> fileOf(key.fileId)?.let { linked.export(it) } }
            is LuaExportKey.Global -> { linked -> linked.global(key.name) }
            is LuaExportKey.Class -> { linked -> linked.linkedClass(key.name) }
            is LuaExportKey.Declaration -> { linked -> fileOf(key.fileId)?.let { linked.declaration(it, key.path) } }
        }

    /**
     * An answer's digest rendering: [LuaLinkRendering] of a value, a class as `name=rendering;` in name order;
     * none is empty.
     */
    private fun renderingOf(value: Any?): String =
        when (value) {
            is LuaLinkValue -> rendering(value)
            is LuaLinkedClass -> classRendering(value)
            else -> ""
        }

    private fun classRendering(linked: LuaLinkedClass): String =
        linked.members.entries.joinToString("") { (name, value) -> "$name=${rendering(value)};" }

    private fun rendering(value: LuaLinkValue): String = LuaLinkRendering.render(value, session.reader)

    private fun fileOf(fileId: Int): VirtualFile? = VirtualFileManager.getInstance().findFileById(fileId)
}
