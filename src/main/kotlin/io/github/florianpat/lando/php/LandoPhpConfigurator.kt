package io.github.florianpat.lando.php

import com.intellij.docker.DockerCloudType
import com.intellij.docker.remote.DockerComposeCredentialsType
import com.intellij.docker.remote.DockerCredentialsEditor
import com.intellij.execution.configuration.EnvironmentVariablesData
import com.intellij.openapi.application.ApplicationManager
import com.intellij.openapi.progress.ProgressIndicator
import com.intellij.openapi.project.Project
import com.intellij.remoteServer.configuration.RemoteServersManager
import com.intellij.util.PathMappingSettings
import com.jetbrains.php.composer.ComposerDataService
import com.jetbrains.php.config.PhpLanguageLevel
import com.jetbrains.php.config.PhpProjectConfigurationFacade
import com.jetbrains.php.config.interpreters.PhpInterpreter
import com.jetbrains.php.config.interpreters.PhpInterpretersManagerImpl
import com.jetbrains.php.config.interpreters.PhpInterpretersPhpInfoCacheImpl
import com.jetbrains.php.config.phpInfo.PhpInfoUtil
import com.jetbrains.php.config.servers.PhpServer
import com.jetbrains.php.config.servers.PhpServersWorkspaceStateComponent
import com.jetbrains.php.debug.PhpProjectDebugConfiguration
import com.jetbrains.php.phpunit.PhpUnitSettings
import com.jetbrains.php.phpunit.PhpUnitSettingsManager
import com.jetbrains.php.remote.composer.ComposerRemoteInterpreterExecution
import com.jetbrains.php.remote.docker.compose.PhpDockerComposeStartCommand
import com.jetbrains.php.remote.docker.compose.PhpDockerComposeTypeData
import com.jetbrains.php.remote.interpreter.PhpRemoteSdkAdditionalData
import com.jetbrains.php.remote.phpunit.PhpUnitByInterpreterSettings
import io.github.florianpat.lando.LandoIdeConfigurator
import io.github.florianpat.lando.core.LandoCli
import io.github.florianpat.lando.core.LandoModel
import io.github.florianpat.lando.core.PathUtil
import io.github.florianpat.lando.core.LandoProjectInfo
import io.github.florianpat.lando.core.PathMapping
import java.io.File
import java.net.URI

/**
 * Configures PhpStorm for the app's PHP service: a Docker Compose interpreter
 * that execs into the container Lando started, the server Xdebug sessions are
 * matched against, the Xdebug port, the language level and Composer.
 */
class LandoPhpConfigurator : LandoIdeConfigurator {
    override fun configure(project: Project, info: LandoProjectInfo, indicator: ProgressIndicator): List<String> {
        val php = info.phpService ?: return listOf("No PHP service found")
        val lines = mutableListOf<String>()

        if (info.mappings.isNotEmpty()) {
            val server = configureServer(project, info)
            lines += "PHP server \"$server\" with ${info.mappings.size} path mapping(s)"
        }
        info.runtime?.let { runtime ->
            if (addXdebugPort(project, runtime.clientPort)) lines += "Xdebug port ${runtime.clientPort} added"
            PhpLanguageLevel.from(runtime.version.split('.').take(2).joinToString("."))?.let { level ->
                onUi { PhpProjectConfigurationFacade.getInstance(project).languageLevel = level }
                lines += "PHP language level ${level.versionString}"
            }
        }

        val compose = info.compose
        if (info.phpContainer == null || compose == null) {
            lines += "PHP interpreter skipped: start the app so its compose project can be read"
            return lines
        }
        indicator.text = "Configuring the PHP interpreter"
        val interpreter = registerInterpreter(project, info, php.name, compose.name, compose.configFiles)
        lines += "PHP interpreter \"${interpreter.name}\" (docker compose exec into ${info.phpContainer})"

        indicator.text = "Reading PHP information from the container"
        try {
            PhpInfoUtil.getPhpInfo(project, interpreter, null)?.let {
                PhpInterpretersPhpInfoCacheImpl.getInstance(project).setPhpInfo(interpreter.name, it)
            }
        } catch (e: Exception) {
            lines += "PHP information could not be read through the interpreter: ${e.message}"
        }

        configurePhpUnit(project, info, interpreter)?.let { lines += it }

        composerPath(info)?.let { composer ->
            onUi { ComposerDataService.getInstance(project).composerExecution = ComposerRemoteInterpreterExecution(interpreter.name, composer) }
            lines += "Composer runs $composer through the interpreter"
        }
        return lines
    }

    private fun registerInterpreter(
        project: Project,
        info: LandoProjectInfo,
        service: String,
        composeProject: String,
        composeFiles: List<String>,
    ): PhpInterpreter {
        ensureDockerServer()
        val credentials = DockerComposeCredentialsType.getInstance().createCredentials().apply {
            accountName = DOCKER_SERVER
            composeFilePaths = composeFiles
            composeServiceName = service
            remoteProjectPath = info.remoteRoot ?: DockerCredentialsEditor.DEFAULT_DOCKER_PROJECT_PATH
            // The generated files live in ~/.lando/compose/<app>; without this compose would name the project after that directory.
            envs = EnvironmentVariablesData.create(mapOf("COMPOSE_PROJECT_NAME" to composeProject), true)
        }
        val name = interpreterName(info.appName, service)
        var result: PhpInterpreter? = null
        onUi(wait = true) {
            val manager = PhpInterpretersManagerImpl.getInstance(project)
            val interpreters = manager.interpreters
            val interpreter = interpreters.firstOrNull { it.name == name } ?: PhpInterpreter().also {
                it.setIsProjectLevel(true)
                interpreters.add(it)
            }
            val sdkData = PhpRemoteSdkAdditionalData("php").apply {
                interpreterId = interpreter.id
                setHelpersPath(HELPERS_PATH)
                setTypeData(PhpDockerComposeTypeData(PhpDockerComposeStartCommand.EXEC))
                setCredentials(DockerComposeCredentialsType.getInstance().credentialsKey, credentials)
                setPathMappings(PathMappingSettings(info.mappings.map { PathMappingSettings.PathMapping(it.local, it.remote) }))
            }
            interpreter.name = name
            interpreter.phpSdkAdditionalData = sdkData
            interpreter.homePath = sdkData.sdkId
            manager.interpreters = interpreters
            PhpProjectConfigurationFacade.getInstance(project).projectConfiguration.interpreterName = name
            result = interpreter
        }
        return result!!
    }

    private fun configurePhpUnit(project: Project, info: LandoProjectInfo, interpreter: PhpInterpreter): String? {
        val exists = { path: String -> File(path).exists() }
        val dirs = LandoModel.composerDirectories(info.root, info.mappings, exists).filter { exists(PathUtil.join(it, "vendor/phpunit/phpunit")) }
        val dir = dirs.firstOrNull() ?: return null
        val autoload = LandoModel.toRemotePath(PathUtil.join(dir, "vendor/autoload.php"), info.mappings) ?: return null
        val configFile = LandoModel.firstExisting(dir, listOf("phpunit.xml", "phpunit.xml.dist", "phpunit.dist.xml"), exists)
            ?.let { LandoModel.toRemotePath(it, info.mappings) }
        onUi(wait = true) {
            val manager = PhpUnitSettingsManager.getInstance(project)
            val settings = PhpUnitByInterpreterSettings()
            settings.setInterpreterId(interpreter.id)
            manager.setSettings(manager.allSettings.filterNot { (it as? PhpUnitByInterpreterSettings)?.getInterpreterId() == interpreter.id } + settings)
            settings.loadMethod = PhpUnitSettings.LoadMethod.CUSTOM_LOADER
            settings.customLoaderPath = autoload
            settings.isUseConfigurationFile = configFile != null
            if (configFile != null) settings.configurationFilePath = configFile
        }
        val skipped = if (dirs.size > 1) " (one per interpreter: ${dirs.drop(1).joinToString { PathUtil.relative(info.root, it) }} not configured)" else ""
        return "PHPUnit through the interpreter: $autoload" + (configFile?.let { ", $it" } ?: "") + skipped
    }

    private fun ensureDockerServer() {
        val type = DockerCloudType.getInstance()
        val servers = RemoteServersManager.getInstance()
        if (servers.findByName(DOCKER_SERVER, type) == null) {
            servers.addServer(servers.createServer(type, DOCKER_SERVER))
        }
    }

    private fun configureServer(project: Project, info: LandoProjectInfo): String {
        val url = info.urls.firstOrNull()?.let { runCatching { URI(it) }.getOrNull() }
        val name = info.serverName ?: url?.host ?: info.appName
        val host = if (name.contains('.')) name else url?.host ?: name
        val port = url?.let { if (it.port > 0) it.port else if (it.scheme == "https") 443 else 80 } ?: 80
        onUi(wait = true) {
            val servers = PhpServersWorkspaceStateComponent.getInstance(project).servers
            val server = servers.firstOrNull { it.name == name } ?: PhpServer().also { servers.add(it) }
            server.name = name
            server.setHost(host)
            server.setPort(port)
            server.setUsePathMappings(true)
            server.mappings.clear()
            server.mappings.addAll(info.mappings.map(::toPlatformMapping))
        }
        return name
    }

    private fun addXdebugPort(project: Project, port: Int): Boolean {
        val state = PhpProjectDebugConfiguration.getInstance(project).state
        val ports = state.getXDebugDebugPorts()
        if (port in ports) return false
        onUi(wait = true) { state.setXDebugDebugPorts(ports + port) }
        return true
    }

    private fun composerPath(info: LandoProjectInfo): String? = try {
        val user = info.user?.let { listOf("-u", it) } ?: emptyList()
        LandoCli.run(info.root, "docker", listOf("exec") + user + listOf(info.phpContainer!!, "sh", "-c", "command -v composer"), 30_000)
            .trim().takeIf { it.startsWith("/") }
    } catch (_: Exception) {
        null
    }

    private fun toPlatformMapping(mapping: PathMapping) = PathMappingSettings.PathMapping(mapping.local, mapping.remote)

    private fun onUi(wait: Boolean = false, work: () -> Unit) {
        val app = ApplicationManager.getApplication()
        if (wait) app.invokeAndWait(work) else app.invokeLater(work)
    }

    companion object {
        fun interpreterName(appName: String, service: String) = "Lando: $appName ($service)"

        private const val DOCKER_SERVER = "Docker"
        private const val HELPERS_PATH = "/opt/.phpstorm_helpers"
    }
}
