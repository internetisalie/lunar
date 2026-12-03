package net.internetisalie.lunar.run

import com.intellij.execution.configurations.GeneralCommandLine
import com.intellij.execution.process.ProcessAdapter
import com.intellij.execution.process.ProcessEvent
import com.intellij.notification.NotificationAction
import com.intellij.notification.NotificationGroupManager
import com.intellij.notification.NotificationType
import com.intellij.openapi.progress.ProgressIndicator
import com.intellij.openapi.progress.ProgressManager
import com.intellij.openapi.progress.Task
import com.intellij.openapi.project.Project
import com.intellij.openapi.util.Key
import net.internetisalie.lunar.toolchain.provision.ExecServiceRockInstaller
import net.internetisalie.lunar.toolchain.provision.LuaHostPlatform
import net.internetisalie.lunar.toolchain.resolve.LuaToolResolver
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Watches a debuggee's output for the preloader's missing-luasocket line and tells the user what to
 * do (BUG-538): an install action when the active environment has a `luarocks`, else the command.
 * Everything runs on the process-output pool thread or a background task, never the EDT.
 */
class LuaMissingSocketListener(
    private val targetProject: Project,
) : ProcessAdapter() {
    private val reported = AtomicBoolean(false)

    override fun onTextAvailable(
        event: ProcessEvent,
        outputType: Key<*>,
    ) {
        if (!LuaDebugSocketGuidance.matches(event.text) || !reported.compareAndSet(false, true)) return
        val tool = LuaToolResolver.getInstance().resolve(targetProject, "luarocks")
        val argv = LuaDebugSocketGuidance.installArgv(tool, LuaHostPlatform.current())
        val notification =
            NotificationGroupManager
                .getInstance()
                .getNotificationGroup("notification.group.lunar.debugger")
                .createNotification(
                    "Debugging needs luasocket",
                    LuaDebugSocketGuidance.message(argv != null),
                    NotificationType.ERROR,
                )
        if (argv != null) notification.addAction(installAction(argv))
        notification.notify(targetProject)
    }

    private fun installAction(argv: List<String>): NotificationAction =
        NotificationAction.createSimpleExpiring("Install luasocket") {
            ProgressManager.getInstance().run(
                object : Task.Backgroundable(targetProject, "Installing luasocket", true) {
                    override fun run(indicator: ProgressIndicator) {
                        installLuaSocket(argv, indicator)
                    }
                },
            )
        }

    private fun installLuaSocket(
        argv: List<String>,
        indicator: ProgressIndicator,
    ) {
        val cmd = GeneralCommandLine(argv)
        val result = ExecServiceRockInstaller().run(cmd, indicator)
        val message =
            if (result.isSuccess) {
                "luasocket installed. Start the debug session again."
            } else {
                val tail = result.stderr.takeLast(MAX_TAIL)
                "`${LuaDebugSocketGuidance.INSTALL_COMMAND}` failed (exit ${result.exitCode}):\n$tail"
            }
        val type = if (result.isSuccess) NotificationType.INFORMATION else NotificationType.ERROR
        NotificationGroupManager
            .getInstance()
            .getNotificationGroup("notification.group.lunar.debugger")
            .createNotification("Install luasocket", message, type)
            .notify(targetProject)
    }

    private companion object {
        const val MAX_TAIL = 800
    }
}
