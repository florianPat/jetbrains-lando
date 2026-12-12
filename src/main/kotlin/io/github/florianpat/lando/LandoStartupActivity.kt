package io.github.florianpat.lando

import com.intellij.ide.util.PropertiesComponent
import com.intellij.notification.NotificationAction
import com.intellij.notification.NotificationType
import com.intellij.openapi.project.Project
import com.intellij.openapi.startup.ProjectActivity
import io.github.florianpat.lando.actions.LandoConfigureIdeAction
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** Offers to configure the IDE once, when a project with a running Lando app opens */
class LandoStartupActivity : ProjectActivity {
    override suspend fun execute(project: Project) {
        val service = LandoProjectService.getInstance(project)
        if (!service.hasApp || PropertiesComponent.getInstance(project).getBoolean(LandoConfigureIdeAction.CONFIGURED_KEY)) return
        val info = withContext(Dispatchers.IO) { runCatching { service.inspect() }.getOrNull() } ?: return
        if (info.phpContainer == null && info.databases.isEmpty()) return
        LandoRunner.notify(
            project,
            "Lando app ${info.appName} is running. Configure the PHP interpreter, Xdebug server and database for it?",
            NotificationType.INFORMATION,
            NotificationAction.createSimpleExpiring("Configure") { LandoConfigureIdeAction.configure(project) },
            NotificationAction.createSimpleExpiring("Not now") {
                PropertiesComponent.getInstance(project).setValue(LandoConfigureIdeAction.CONFIGURED_KEY, true)
            },
        )
    }
}
