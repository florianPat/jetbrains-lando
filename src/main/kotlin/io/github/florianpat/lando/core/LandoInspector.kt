package io.github.florianpat.lando.core

import java.io.File

/** Everything the IDE integration needs about one Lando app */
data class LandoProjectInfo(
    val appName: String,
    val root: String,
    val landofile: String,
    val services: List<LandoService>,
    val phpService: LandoService?,
    val phpContainer: String?,
    val user: String?,
    /** Most specific first */
    val mappings: List<PathMapping>,
    /** True when the PHP container is not running and mappings come from `lando info` alone */
    val mappingsApproximate: Boolean,
    val compose: ComposeProject?,
    /** From PHP_IDE_CONFIG in the PHP container */
    val serverName: String?,
    val runtime: PhpRuntime?,
    val databases: List<DatabaseEndpoint>,
) {
    val remoteRoot: String? get() = LandoModel.toRemotePath(root, mappings)
    val urls: List<String> get() = services.flatMap { it.urls }.distinct()
}

/** Reads a Lando app from the Lando and Docker CLIs */
object LandoInspector {
    fun inspect(root: String, landofile: String, appName: String, phpServiceName: String? = null): LandoProjectInfo {
        val services = LandoModel.parseServices(LandoCli.run(root, "lando", listOf("info", "--format", "json")))
        val phpService = LandoModel.selectPhpService(services, phpServiceName)

        val containers = try {
            LandoModel.parseContainers(LandoCli.run(root, "lando", listOf("list", "--format", "json"), 30_000))
        } catch (_: Exception) {
            emptyList()
        }
        val running = LandoModel.appContainers(containers, landofile).filter { it.running }
        val details = if (running.isEmpty()) emptyMap() else try {
            LandoModel.parseContainerDetails(LandoCli.run(root, "docker", listOf("inspect") + running.map { it.name }, 30_000))
                .associateBy { it.name }
        } catch (_: Exception) {
            emptyMap()
        }

        val phpContainer = phpService?.let { LandoModel.findContainer(running, landofile, it.name) }?.name
        val phpDetails = phpContainer?.let { details[it] }
        val roots = listOf(root, realPath(root)).distinct()
        var mappings = phpDetails?.let { LandoModel.mappingsFromMounts(it.mounts, roots) { p -> File(p).isDirectory } }.orEmpty()
        var approximate = phpDetails == null
        // A compose service reports a single appMount, which need not cover the app root when it mounts several directories.
        val isCompose = phpService?.type?.contains("compose") == true
        if (mappings.isEmpty() && !isCompose && phpService?.appMount != null && phpService.appMount != "/") {
            mappings = listOf(PathMapping(root, phpService.appMount))
            approximate = true
        }

        val user = phpService?.meUser
        val runtime = phpContainer?.let {
            try {
                val args = listOf("exec") + (user?.let { u -> listOf("-u", u) } ?: emptyList()) +
                    listOf(it, "php", "-r", LandoModel.PHP_PROBE_CODE)
                LandoModel.parsePhpProbe(LandoCli.run(root, "docker", args, 30_000))
            } catch (_: Exception) {
                null
            }
        }

        val databases = services.mapNotNull { it.database } + running
            .filter { c -> services.none { it.name == c.service && it.database != null } }
            .mapNotNull { c -> details[c.name]?.let { LandoModel.databaseFromContainer(c.service, it) } }

        return LandoProjectInfo(
            appName = appName,
            root = root,
            landofile = landofile,
            services = services,
            phpService = phpService,
            phpContainer = phpContainer,
            user = user,
            mappings = mappings,
            mappingsApproximate = approximate,
            compose = phpDetails?.let { LandoModel.composeProject(it.labels) { f -> File(f).isFile } },
            serverName = phpDetails?.let { LandoModel.phpIdeServerName(it.env) },
            runtime = runtime,
            databases = databases,
        )
    }

    fun tooling(root: String): List<LandoTooling> = try {
        LandoModel.parseTooling(LandoCli.run(root, "lando", emptyList(), 30_000))
    } catch (_: Exception) {
        emptyList()
    }

    private fun realPath(path: String): String = try {
        File(path).toPath().toRealPath().toString()
    } catch (_: Exception) {
        path
    }
}
