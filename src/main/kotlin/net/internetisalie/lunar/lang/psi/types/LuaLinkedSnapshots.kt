package net.internetisalie.lunar.lang.psi.types

import com.intellij.psi.PsiFile
import com.intellij.psi.util.CachedValueProvider
import net.internetisalie.lunar.lang.psi.types.link.LuaExportKey
import net.internetisalie.lunar.lang.psi.types.link.LuaLinkService
import net.internetisalie.lunar.settings.LuaProjectSettings

/**
 * TYPE-25 design §3.7, Snapshot dependencies: a snapshot built with the switch on. It depends on its own file,
 * on the link keys its build's doors reported (through the published state's watches), and on the target tracker,
 * which a flip bumps; never on another file's text, which reaches it only through a key's watch.
 */
internal object LuaLinkedSnapshots {
    fun result(psiFile: PsiFile): CachedValueProvider.Result<LuaTypes> {
        val generation = LuaLinkService.getInstance(psiFile.project).refresh()
        val (builtTypes, sourceFrame) =
            LuaTypeSourceRecorder.recordingFor(psiFile) {
                LuaLinkedTypes.withinBuild { LuaTypesVisitor.buildSnapshot(psiFile) }
            }
        LuaTypeSourceRecorder.snapshotFrames[builtTypes] = sourceFrame
        val dependencies = dependenciesFor(psiFile, sourceFrame.linkKeys.toSet(), generation)
        return CachedValueProvider.Result.create(builtTypes, *dependencies)
    }

    internal fun dependenciesFor(
        psiFile: PsiFile,
        keys: Set<LuaExportKey>,
        generation: Long,
    ): Array<Any> =
        arrayOf(
            psiFile,
            LuaLinkService.getInstance(psiFile.project).readTracker(keys, generation),
            LuaProjectSettings.getInstance(psiFile.project).state.targetModificationTracker,
        )
}
