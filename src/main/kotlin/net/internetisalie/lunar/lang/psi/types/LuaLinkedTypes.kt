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

    /** [key] reported to every open source frame, then its cached or freshly converted answer. */
    private fun answer(
        key: LuaExportKey,
        context: PsiElement,
        convert: (Pair<Any, LuaLinkReader>) -> LuaType?,
    ): LuaType? {
        LuaTypeSourceRecorder.reportLinkKey(key)
        val service = LuaLinkService.getInstance(context.project)
        return service.converted(key) { answer, reader -> convert(answer to reader) } as LuaType?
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
