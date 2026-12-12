package io.github.florianpat.lando

import com.intellij.execution.process.ColoredProcessHandler
import com.intellij.execution.process.ProcessHandler
import com.intellij.execution.process.ProcessTerminatedListener
import com.intellij.execution.RunContentExecutor
import com.intellij.notification.NotificationGroupManager
import com.intellij.notification.NotificationType
import com.intellij.notification.NotificationAction
import com.intellij.openapi.project.Project
import io.github.florianpat.lando.core.LandoCli

/** Runs Lando commands visibly, in the Run tool window */
object LandoRunner {
    fun processHandler(root: String, args: List<String>): ProcessHandler =
        ColoredProcessHandler(LandoCli.commandLine(root, "lando", args)).also { ProcessTerminatedListener.attach(it) }

    fun run(project: Project, args: List<String>, afterCompletion: (() -> Unit)? = null) {
        val root = LandoProjectService.getInstance(project).root ?: return
        val handler = processHandler(root, args)
        RunContentExecutor(project, handler)
            .withTitle("lando ${args.joinToString(" ")}")
            .withActivateToolWindow(true)
            .withAfterCompletion { afterCompletion?.invoke() }
            .run()
    }

    fun notify(project: Project, content: String, type: NotificationType = NotificationType.INFORMATION, vararg actions: NotificationAction) {
        val notification = NotificationGroupManager.getInstance().getNotificationGroup("Lando").createNotification(content, type)
        actions.forEach { notification.addAction(it) }
        notification.notify(project)
    }
}
