package net.internetisalie.lunar.lang.psi.types

import com.intellij.openapi.project.DumbService
import com.intellij.psi.PsiElement
import net.internetisalie.lunar.lang.psi.LuaFile
import net.internetisalie.lunar.lang.psi.types.link.LuaDeclPaths
import net.internetisalie.lunar.lang.psi.types.link.LuaExportKey
import net.internetisalie.lunar.lang.psi.types.link.LuaLinkAtom
import net.internetisalie.lunar.lang.psi.types.link.LuaLinkReader
import net.internetisalie.lunar.lang.psi.types.link.LuaLinkService
import net.internetisalie.lunar.lang.psi.types.link.LuaLinkValue
import net.internetisalie.lunar.lang.psi.types.link.LuaLinkedClass
import net.internetisalie.lunar.lang.psi.types.link.LuaLinkedTypeConverter
import net.internetisalie.lunar.lang.psi.types.link.LuaSummaries
import net.internetisalie.lunar.lang.psi.types.link.linkFileId

/**
 * The linked doors (TYPE-25 design §2, §3.7): the only bridge from the linker to [LuaType]. Each returns its
 * no-answer value in dumb mode before reporting anything; otherwise it reports its key to the open source frames
 * and answers through [LuaLinkService.converted], whose conversion cache makes one state's answers one instance.
 */
object LuaLinkedTypes {
    /** R1's module export, converted; `ANY` when there is no module file, no file id, or no known atom. */
    fun moduleType(
        name: String,
        context: PsiElement,
    ): LuaType {
        if (DumbService.isDumb(context.project)) return LuaPrimitiveType.ANY
        val file = LuaLinkService.getInstance(context.project).moduleFile(name) ?: return LuaPrimitiveType.ANY
        val fileId = linkFileId(file) ?: return LuaPrimitiveType.ANY
        return answer(LuaExportKey.Module(fileId), context) { known(it, context) } ?: LuaPrimitiveType.ANY
    }

    /** R2's value of global [name], converted; null when it has no known atom. */
    fun globalType(
        name: String,
        context: PsiElement,
    ): LuaType? {
        if (DumbService.isDumb(context.project)) return null
        return answer(LuaExportKey.Global(name), context) { known(it, context) }
    }

    /** Class or alias [name], converted by `toClassType`; null when no file owns the name. */
    fun classType(
        name: String,
        context: PsiElement,
    ): LuaType? {
        if (DumbService.isDumb(context.project)) return null
        return answer(LuaExportKey.Class(name), context) { (answer, reader) ->
            LuaLinkedTypeConverter(reader, context).toClassType(answer as LuaLinkedClass)
        }
    }

    /**
     * Declaration [decl]'s linked value, converted; null when its file is no Lua file, it has no path, or the
     * summary does not describe the file's current PSI ([LuaDeclPaths.isCurrent]).
     */
    fun declarationType(decl: PsiElement): LuaType? {
        val file = decl.containingFile as? LuaFile ?: return null
        if (DumbService.isDumb(file.project)) return null
        val virtualFile = file.virtualFile ?: return null
        val path = LuaDeclPaths.pathOf(decl) ?: return null
        if (!LuaDeclPaths.isCurrent(file, LuaSummaries.of(virtualFile, file.project))) return null
        val fileId = linkFileId(virtualFile) ?: return null
        return answer(LuaExportKey.Declaration(fileId, path), decl) { (answer, reader) ->
            LuaLinkedTypeConverter(reader, decl).toLuaType(answer as LuaLinkValue)
        }
    }

    /** The answers the snapshot build running on this thread has had, by key; null outside a build. */
    private val buildAnswers = ThreadLocal<MutableMap<LuaExportKey, LuaBuildAnswer>?>()

    /** One door answer, held so that a null answer is remembered too. */
    private class LuaBuildAnswer(
        val type: LuaType?,
    )

    /**
     * BUG-144: runs [build] with every door answer kept for its duration, so a key converts once per build and a
     * class is one instance to its graph, which builds one canonical table per instance. The published state's
     * conversion cache does not ensure that alone: a door miss publishes a new state, whose cache starts empty. A
     * build runs in one read action, so no answer changes inside it. A nested build shares the outer one's answers.
     */
    internal fun <T> withinBuild(build: () -> T): T {
        if (buildAnswers.get() != null) return build()
        buildAnswers.set(HashMap())
        try {
            return build()
        } finally {
            buildAnswers.remove()
        }
    }

    /** [key] reported to every open source frame, then this build's, the cached, or a freshly converted answer. */
    private fun answer(
        key: LuaExportKey,
        context: PsiElement,
        convert: (Pair<Any, LuaLinkReader>) -> LuaType?,
    ): LuaType? {
        LuaTypeSourceRecorder.reportLinkKey(key)
        val answers = buildAnswers.get()
        answers?.get(key)?.let { return it.type }
        val service = LuaLinkService.getInstance(context.project)
        val type = service.converted(key) { answer, reader -> convert(answer to reader) } as LuaType?
        answers?.put(key, LuaBuildAnswer(type))
        return type
    }

    /** A value answer converted, or null when it holds no atom but `Unknown`. */
    private fun known(
        answered: Pair<Any, LuaLinkReader>,
        context: PsiElement,
    ): LuaType? {
        val value = answered.first as LuaLinkValue
        if (value.atoms.all { it is LuaLinkAtom.Unknown }) return null
        return LuaLinkedTypeConverter(answered.second, context).toLuaType(value)
    }
}
