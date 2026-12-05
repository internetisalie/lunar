package net.internetisalie.lunar.corpus

import com.intellij.openapi.project.Project
import com.intellij.psi.PsiManager
import com.intellij.testFramework.fixtures.CodeInsightTestFixture
import net.internetisalie.lunar.lang.psi.LuaFile
import net.internetisalie.lunar.settings.LuaProjectSettings
import java.io.File
import java.nio.file.Path

/** A selected file of the member being swept, and its PSI in the fixture's temp tree. */
internal data class CorpusMemberFile(
    val path: String,
    val file: LuaFile,
)

/**
 * One type-corpus member set up in a light fixture, as MAINT-56 DR-16's probe did, and restored after:
 * the member's target pinned, its definition libraries provisioned, module names resolved against the
 * on-disk checkout, and its roots copied in. Shared by the snapshot-cost and link-export sweeps.
 */
internal class CorpusMemberFixture(
    private val project: Project,
    private val repoRoot: File,
) {
    private val savedSourcePath: String = CorpusSourcePath.snapshot(project)
    private var savedTarget: SavedTarget? = null
    private var provisioned: List<Path> = emptyList()

    /** Pins [entry]'s target, provisions its libraries and applies its module root. */
    fun setUpMember(entry: CorpusEntry) {
        CorpusGuards.assertCorpusFetched(repoRoot, entry)
        savedTarget = CorpusTarget.pin(project, CorpusTarget.memberTarget(entry))
        provisioned = CorpusDefinitionLibraries.provision(project, entry, repoRoot)
        applyModuleRoot(entry)
    }

    /** As `AuditMemberRun.applyModuleRoot`: module names resolve against the on-disk checkout. */
    private fun applyModuleRoot(entry: CorpusEntry) {
        val moduleRoot = entry.moduleRoot ?: return
        val base = File(CorpusManifest.checkoutDir(repoRoot, entry.name), moduleRoot).canonicalPath
        LuaProjectSettings.getInstance(project).state.sourcePath = "$base/?.lua;$base/?/init.lua"
    }

    fun copyRoots(
        testFixture: CodeInsightTestFixture,
        entry: CorpusEntry,
        selected: List<String>,
    ): List<CorpusMemberFile> {
        entry.roots.forEach { root ->
            testFixture.copyDirectoryToProject("${CorpusManifest.CORPUS_DIR}/${entry.name}/$root", root)
        }
        val psiManager = PsiManager.getInstance(project)
        return selected.map { path ->
            val copied = testFixture.findFileInTempDir(path) ?: error("${entry.name}/$path was not copied")
            CorpusMemberFile(
                path,
                psiManager.findFile(copied) as? LuaFile ?: error("${entry.name}/$path is not a Lua file"),
            )
        }
    }

    /** `LuaCorpusSweepTest.tearDown`'s order: source path, then libraries, then the target in `finally`. */
    fun restoreMember() {
        try {
            val restored = CorpusSourcePath.restore(project, savedSourcePath)
            CorpusDefinitionLibraries.release(project, provisioned)
            if (restored && provisioned.isEmpty()) CorpusDefinitionLibraries.refreshRoots(project)
        } finally {
            savedTarget?.let { CorpusTarget.restore(project, it) }
        }
    }
}
