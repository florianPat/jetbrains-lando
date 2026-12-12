package io.github.florianpat.lando

import com.intellij.openapi.components.Service
import com.intellij.openapi.project.Project
import com.intellij.openapi.project.guessProjectDir
import io.github.florianpat.lando.core.LandoInspector
import io.github.florianpat.lando.core.LandoModel
import io.github.florianpat.lando.core.LandoProjectInfo
import java.io.File

/** The Lando app at the project root, if there is one */
@Service(Service.Level.PROJECT)
class LandoProjectService(private val project: Project) {
    @Volatile
    var lastInfo: LandoProjectInfo? = null
        private set

    val landofile: File?
        get() = project.guessProjectDir()?.path?.let { File(it, ".lando.yml") }?.takeIf { it.isFile }

    val hasApp: Boolean get() = landofile != null

    val root: String? get() = landofile?.parent

    val appName: String?
        get() = landofile?.let { file -> LandoModel.appName(file.readText()) ?: file.parentFile.name }

    /** Asks Lando and Docker; slow, never call on the UI thread */
    fun inspect(): LandoProjectInfo {
        val file = landofile ?: throw IllegalStateException("No .lando.yml at the project root")
        return LandoInspector.inspect(file.parent, file.path, appName ?: file.parentFile.name).also { lastInfo = it }
    }

    companion object {
        fun getInstance(project: Project): LandoProjectService = project.getService(LandoProjectService::class.java)
    }
}
