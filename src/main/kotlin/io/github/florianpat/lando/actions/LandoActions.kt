package io.github.florianpat.lando.actions

import com.intellij.ide.BrowserUtil
import com.intellij.notification.NotificationAction
import com.intellij.notification.NotificationType
import com.intellij.openapi.actionSystem.ActionUpdateThread
import com.intellij.openapi.actionSystem.AnAction
import com.intellij.openapi.actionSystem.AnActionEvent
import com.intellij.openapi.application.ApplicationManager
import com.intellij.openapi.fileChooser.FileChooser
import com.intellij.openapi.fileChooser.FileChooserDescriptorFactory
import com.intellij.openapi.ide.CopyPasteManager
import com.intellij.openapi.progress.ProgressIndicator
import com.intellij.openapi.progress.ProgressManager
import com.intellij.openapi.progress.Task
import com.intellij.openapi.project.Project
import com.intellij.openapi.ui.Messages
import com.intellij.openapi.ui.popup.JBPopupFactory
import com.intellij.openapi.vfs.LocalFileSystem
import io.github.florianpat.lando.LandoIdeConfigurator
import io.github.florianpat.lando.LandoProjectService
import io.github.florianpat.lando.LandoRunner
import io.github.florianpat.lando.core.LandoInspector
import io.github.florianpat.lando.core.LandoModel
import io.github.florianpat.lando.core.LandoProjectInfo
import io.github.florianpat.lando.core.PathUtil
import java.awt.datatransfer.StringSelection

/** Enabled only in projects with a Landofile at the root */
abstract class LandoAction : AnAction() {
    override fun getActionUpdateThread(): ActionUpdateThread = ActionUpdateThread.BGT

    override fun update(e: AnActionEvent) {
        e.presentation.isEnabledAndVisible = e.project?.let { LandoProjectService.getInstance(it).hasApp } == true
    }

    protected fun inBackground(project: Project, title: String, work: (ProgressIndicator) -> Unit) {
        ProgressManager.getInstance().run(object : Task.Backgroundable(project, title, true) {
            override fun run(indicator: ProgressIndicator) {
                try {
                    work(indicator)
                } catch (e: Exception) {
                    LandoRunner.notify(project, "Lando: ${e.message}", NotificationType.ERROR)
                }
            }
        })
    }

    protected fun onUi(work: () -> Unit) = ApplicationManager.getApplication().invokeLater(work)
}

/** Runs a fixed Lando command */
abstract class LandoCommandAction(private val args: List<String>, private val confirm: String? = null) : LandoAction() {
    override fun actionPerformed(e: AnActionEvent) {
        val project = e.project ?: return
        if (confirm != null && Messages.showYesNoDialog(project, confirm, "Lando", null) != Messages.YES) return
        LandoRunner.run(project, args)
    }
}

class LandoStartAction : LandoCommandAction(listOf("start"))
class LandoStopAction : LandoCommandAction(listOf("stop"))
class LandoRestartAction : LandoCommandAction(listOf("restart"))
class LandoRebuildAction : LandoCommandAction(listOf("rebuild", "-y"), "Rebuild the containers of this app? Data in volumes is kept.")
class LandoPowerOffAction : LandoCommandAction(listOf("poweroff"))
class LandoExportDatabaseAction : LandoCommandAction(listOf("db-export"))

class LandoOpenUrlAction : LandoAction() {
    override fun actionPerformed(e: AnActionEvent) {
        val project = e.project ?: return
        inBackground(project, "Reading Lando URLs") {
            val urls = LandoProjectService.getInstance(project).inspect().urls
            onUi {
                when (urls.size) {
                    0 -> LandoRunner.notify(project, "Lando reports no URLs for this app.")
                    1 -> BrowserUtil.browse(urls.single())
                    else -> JBPopupFactory.getInstance().createPopupChooserBuilder(urls)
                        .setTitle("Open Lando URL")
                        .setItemChosenCallback { BrowserUtil.browse(it) }
                        .createPopup().showCenteredInCurrentWindow(project)
                }
            }
        }
    }
}

class LandoRunToolingAction : LandoAction() {
    override fun actionPerformed(e: AnActionEvent) {
        val project = e.project ?: return
        val root = LandoProjectService.getInstance(project).root ?: return
        inBackground(project, "Reading Lando tooling") {
            val tooling = LandoInspector.tooling(root)
            onUi {
                if (tooling.isEmpty()) {
                    LandoRunner.notify(project, "Lando lists no tooling for this app.")
                    return@onUi
                }
                JBPopupFactory.getInstance().createPopupChooserBuilder(tooling)
                    .setTitle("Run Lando Tooling")
                    .setRenderer(com.intellij.ui.SimpleListCellRenderer.create("") { t -> t.description?.let { "${t.name} — $it" } ?: t.name })
                    .setNamerForFiltering { it.name }
                    .setItemChosenCallback { tool ->
                        val args = Messages.showInputDialog(project, "Arguments for lando ${tool.name}:", "Lando", null) ?: return@setItemChosenCallback
                        LandoRunner.run(project, listOf(tool.name) + com.intellij.util.execution.ParametersListUtil.parse(args))
                    }
                    .createPopup().showCenteredInCurrentWindow(project)
            }
        }
    }
}

class LandoImportDatabaseAction : LandoAction() {
    override fun actionPerformed(e: AnActionEvent) {
        val project = e.project ?: return
        val root = LandoProjectService.getInstance(project).root ?: return
        val descriptor = FileChooserDescriptorFactory.createSingleFileDescriptor().withTitle("Import Database Dump")
        val file = FileChooser.chooseFile(descriptor, project, LocalFileSystem.getInstance().findFileByPath(root)) ?: return
        if (!PathUtil.isWithin(file.path, root)) {
            Messages.showErrorDialog(project, "lando db-import reads the dump inside the container: pick a file inside the app folder.", "Lando")
            return
        }
        LandoRunner.run(project, listOf("db-import", PathUtil.relative(root, file.path).replace('\\', '/')))
    }
}

class LandoToggleXdebugAction : LandoAction() {
    override fun actionPerformed(e: AnActionEvent) {
        val project = e.project ?: return
        inBackground(project, "Reading Xdebug state") {
            val service = LandoProjectService.getInstance(project)
            val info = service.inspect()
            if (info.phpContainer == null) {
                LandoRunner.notify(project, "Start ${info.appName} first: the PHP container is not running.", NotificationType.WARNING)
                return@inBackground
            }
            val enable = info.runtime?.stepDebugging != true
            val tooling = LandoInspector.tooling(info.root).map { it.name }.toSet()
            val command = if (enable) "xdebug-on" else "xdebug-off"
            onUi {
                when {
                    command in tooling -> LandoRunner.run(project, listOf(command))
                    "xdebug" in tooling -> LandoRunner.run(project, listOf("xdebug", if (enable) "debug" else "off"))
                    else -> LandoRunner.notify(
                        project,
                        "${info.appName} has no xdebug-on/xdebug-off tooling (${describe(info)}). Add it to the Landofile to switch Xdebug without a rebuild.",
                        NotificationType.INFORMATION,
                        NotificationAction.createSimpleExpiring("Copy tooling snippet") {
                            CopyPasteManager.getInstance().setContents(StringSelection(LandoModel.xdebugToolingSnippet(info.phpService!!.name)))
                        },
                    )
                }
            }
        }
    }

    private fun describe(info: LandoProjectInfo): String = info.runtime?.let {
        if (!it.xdebugLoaded) "PHP ${it.version}, Xdebug not loaded" else "PHP ${it.version}, Xdebug mode \"${it.xdebugMode.ifEmpty { "off" }}\""
    } ?: "PHP settings unknown"
}

class LandoConfigureIdeAction : LandoAction() {
    override fun actionPerformed(e: AnActionEvent) {
        configure(e.project ?: return)
    }

    companion object {
        const val CONFIGURED_KEY = "io.github.florianpat.lando.configured"

        fun configure(project: Project) {
            ProgressManager.getInstance().run(object : Task.Backgroundable(project, "Configuring the IDE for Lando", true) {
                override fun run(indicator: ProgressIndicator) {
                    try {
                        indicator.text = "Inspecting the Lando app"
                        val info = LandoProjectService.getInstance(project).inspect()
                        val lines = LandoIdeConfigurator.EP_NAME.extensionList.flatMap { configurator ->
                            try {
                                configurator.configure(project, info, indicator)
                            } catch (e: Exception) {
                                listOf("${configurator.javaClass.simpleName} failed: ${e.message}")
                            }
                        }
                        com.intellij.ide.util.PropertiesComponent.getInstance(project).setValue(CONFIGURED_KEY, true)
                        val note = if (info.mappingsApproximate) "<br>Path mappings are approximate: start the app and configure again." else ""
                        LandoRunner.notify(project, "Configured for ${info.appName}:<br>" + lines.joinToString("<br>") { "• $it" } + note)
                    } catch (e: Exception) {
                        LandoRunner.notify(project, "Lando: ${e.message}", NotificationType.ERROR)
                    }
                }
            })
        }
    }
}
