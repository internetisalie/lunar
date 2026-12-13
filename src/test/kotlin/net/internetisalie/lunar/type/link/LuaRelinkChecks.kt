package net.internetisalie.lunar.type.link

import com.intellij.openapi.application.runReadAction
import com.intellij.openapi.vfs.VirtualFile
import com.intellij.openapi.vfs.VirtualFileManager
import net.internetisalie.lunar.lang.psi.types.link.LuaExportKey
import net.internetisalie.lunar.lang.psi.types.link.LuaLinkCellKind
import net.internetisalie.lunar.lang.psi.types.link.LuaLinkKeys
import net.internetisalie.lunar.lang.psi.types.link.LuaLinkReader
import net.internetisalie.lunar.lang.psi.types.link.LuaLinkRendering
import net.internetisalie.lunar.lang.psi.types.link.LuaLinkService
import net.internetisalie.lunar.lang.psi.types.link.LuaLinkSession
import net.internetisalie.lunar.lang.psi.types.link.LuaLinkValue
import net.internetisalie.lunar.lang.psi.types.link.LuaLinkWatching
import net.internetisalie.lunar.lang.psi.types.link.LuaLinkedClass

/**
 * TYPE-25-04's comparisons of a live [service] with a from-scratch session, shared by the relink fuzzer (Phase
 * 4) and the relink sweep (Phase 5): raw and export cell mismatches (DR-08), watched answers, and watch freshness.
 */
internal class LuaRelinkChecks(
    private val service: LuaLinkService,
) {
    /** A from-scratch session sharing the service's names, with every state file linked. */
    fun scratch(): LuaLinkSession =
        runReadAction {
            service.freshSession().also { fresh ->
                service.linkedFileIds().forEach { id -> fileById(id)?.let { fresh.ensureLinked(it) } }
            }
        }

    /** Raw, export and sound mismatches of the service's cells against [fresh]'s (DR-08), each cell in [details]. */
    fun cellMismatches(
        fresh: LuaLinkSession,
        counts: LuaFuzzCounts,
        details: StringBuilder,
    ) {
        val live = service.cellValues()
        val scratch = runReadAction { fresh.cellValuesByKey() }
        (live.keys + scratch.keys).sorted().forEach { key ->
            val got = live[key]
            val want = scratch[key]
            if (got?.key() == want?.key()) return@forEach
            counts.raw++
            if (LuaLinkKeys.kindOf(key) == LuaLinkCellKind.EXPORT.ordinal) counts.export++
            if (atomKeys(got) != atomKeys(want)) counts.sound++
            details.append("    ${cellName(key)} scratch=${want?.key()} relink=${got?.key()}\n")
        }
    }

    /** Watches neither bumped past [generation] (the one before the edit) nor cleared whose digest is not [fresh]'s. */
    fun staleWatches(
        fresh: LuaLinkSession,
        generation: Long,
    ): Int {
        val digests = LuaLinkWatching(fresh, fresh.recorder, 0L)
        return service.watches().count { (key, watch) ->
            watch.bumpedAt <= generation &&
                watch.reads != null &&
                !watch.digest.contentEquals(runReadAction { digests.watch(key).digest })
        }
    }

    /** Watched keys whose live answer renders differently from [fresh]'s. */
    fun answerMismatches(fresh: LuaLinkSession): Int =
        queryOrder(service.watches().keys.toList()).count { key ->
            val expected = runReadAction { answerText(freshAnswer(fresh, key), fresh.reader) }
            val live = runReadAction { answerText(ask(service, key), service.publishedReader()) }
            live != expected
        }

    companion object {
        fun fileById(fileId: Int): VirtualFile? = VirtualFileManager.getInstance().findFileById(fileId)

        /** [key] asked of [target], in the caller's read action. */
        fun ask(
            target: LuaLinkService,
            key: LuaExportKey,
        ): Any? =
            when (key) {
                is LuaExportKey.Module -> fileById(key.fileId)?.let { target.export(it) }
                is LuaExportKey.Global -> target.global(key.name)
                is LuaExportKey.Class -> target.linkedClass(key.name)
                is LuaExportKey.Declaration -> fileById(key.fileId)?.let { target.declaration(it, key.path) }
            }

        /** Exports in URL order, then globals and classes by name, then declarations in URL and path order. */
        fun queryOrder(keys: List<LuaExportKey>): List<LuaExportKey> =
            keys.distinct().sortedWith(
                compareBy({ rankOf(it) }, {
                    (it as? LuaExportKey.Global)?.name
                        ?: (it as? LuaExportKey.Class)?.name
                        ?: ""
                }),
            )

        /** [key]'s cell kind, file and index, named. */
        fun cellName(key: Long): String {
            val file = fileById(LuaLinkKeys.fileOf(key))?.name ?: LuaLinkKeys.fileOf(key).toString()
            val kind =
                LuaLinkCellKind.entries.getOrNull(LuaLinkKeys.kindOf(key))?.name ?: LuaLinkKeys.kindOf(key).toString()
            return "$file:$kind:${LuaLinkKeys.indexOf(key)}"
        }

        private fun rankOf(key: LuaExportKey): Int =
            when (key) {
                is LuaExportKey.Module -> 0
                is LuaExportKey.Global -> 1
                is LuaExportKey.Class -> 2
                is LuaExportKey.Declaration -> 3
            }

        private fun freshAnswer(
            fresh: LuaLinkSession,
            key: LuaExportKey,
        ): Any? =
            when (key) {
                is LuaExportKey.Module -> fileById(key.fileId)?.let { fresh.export(it) }
                is LuaExportKey.Global -> fresh.global(key.name)
                is LuaExportKey.Class -> fresh.linkedClass(key.name)
                is LuaExportKey.Declaration -> fileById(key.fileId)?.let { fresh.declaration(it, key.path) }
            }

        private fun answerText(
            answer: Any?,
            reader: LuaLinkReader,
        ): String =
            when (answer) {
                is LuaLinkValue -> LuaLinkRendering.render(answer, reader)
                is LuaLinkedClass ->
                    answer.members.entries.joinToString("") { (name, value) ->
                        "$name=${LuaLinkRendering.render(value, reader)};"
                    }
                else -> "null"
            }

        private fun atomKeys(value: LuaLinkValue?): Set<String> =
            value
                ?.atoms
                ?.map { it.key }
                ?.toSet()
                .orEmpty()
    }
}
