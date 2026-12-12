package io.github.florianpat.lando

import com.intellij.openapi.extensions.ExtensionPointName
import com.intellij.openapi.progress.ProgressIndicator
import com.intellij.openapi.project.Project
import io.github.florianpat.lando.core.LandoProjectInfo

/**
 * Applies a Lando app to one area of the IDE. Implementations live in optional
 * parts of the plugin, so each runs only in IDEs that have its plugin (PHP,
 * Database Tools).
 */
interface LandoIdeConfigurator {
    /** Called on a background thread; returns one line per thing configured, or why nothing was */
    fun configure(project: Project, info: LandoProjectInfo, indicator: ProgressIndicator): List<String>

    companion object {
        val EP_NAME: ExtensionPointName<LandoIdeConfigurator> = ExtensionPointName.create("io.github.florianpat.lando.ideConfigurator")
    }
}
