package net.internetisalie.lunar.lang.psi.types

import com.intellij.codeInsight.daemon.DaemonCodeAnalyzer
import com.intellij.openapi.application.ApplicationManager
import com.intellij.openapi.project.Project
import com.intellij.openapi.project.ProjectManager
import com.intellij.openapi.util.registry.Registry
import net.internetisalie.lunar.settings.LuaProjectSettings
import org.jetbrains.annotations.TestOnly

/**
 * The type engine switch (TYPE-25 design §4.1): the registry key [KEY] selects the linked engine. [isLinked]
 * detects a flip itself, with no registry listener: it bumps every open project's target tracker and schedules a
 * daemon restart on the EDT (design §3.8) before it stores the new value, so any caller that sees the new value
 * reads its caches after the bump.
 */
object LuaTypeEngineSwitch {
    const val KEY = "lunar.types.linkedEngine"
    const val REASON = "Lunar type engine switched"

    @Volatile
    private var lastSeen = Registry.`is`(KEY, false)

    /** The one seam a test replaces: how a project's daemon is restarted after a flip. */
    @Volatile
    internal var restartDaemon: (Project, String) -> Unit = { project, reason ->
        DaemonCodeAnalyzer.getInstance(project).restart(reason)
    }
        @TestOnly set

    fun isLinked(): Boolean {
        val now = Registry.`is`(KEY, false)
        if (now != lastSeen) {
            ProjectManager.getInstance().openProjects.forEach { flipped(it) }
            lastSeen = now
        }
        return now
    }

    /** [targetProject]'s snapshots rebuilt, and its daemon restarted later, never inside the caller's read action. */
    private fun flipped(targetProject: Project) {
        if (targetProject.isDefault || targetProject.isDisposed) return
        LuaProjectSettings.getInstance(targetProject).state.engineChanged()
        ApplicationManager
            .getApplication()
            .invokeLater({ restartDaemon(targetProject, REASON) }, targetProject.disposed)
    }
}
