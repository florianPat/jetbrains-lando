package io.github.florianpat.lando.core

import com.google.gson.JsonArray
import com.google.gson.JsonElement
import com.google.gson.JsonObject
import com.google.gson.JsonParser

/** One host directory and where it appears inside a container */
data class PathMapping(val local: String, val remote: String)

/** A service entry of `lando info --format json` */
data class LandoService(
    val name: String,
    val type: String?,
    val version: String?,
    val meUser: String?,
    val appMount: String?,
    val urls: List<String>,
    val database: DatabaseEndpoint?,
)

/** How to reach a database from the host */
data class DatabaseEndpoint(
    val service: String,
    val kind: DatabaseKind,
    val version: String?,
    val host: String,
    val port: Int,
    val database: String?,
    val user: String?,
    val password: String?,
)

enum class DatabaseKind { MYSQL, MARIADB, POSTGRESQL }

/** An entry of `lando list --format json` */
data class LandoContainer(val service: String, val name: String, val app: String, val sources: List<String>, val running: Boolean)

/** A bind mount of `docker inspect` */
data class DockerMount(val type: String, val source: String, val destination: String)

/** What `docker inspect` tells about one container */
data class ContainerDetails(
    val name: String,
    val mounts: List<DockerMount>,
    val env: Map<String, String>,
    val labels: Map<String, String>,
    /** Container port (e.g. `3306/tcp`) to the first host port it is published on */
    val publishedPorts: Map<String, Int>,
)

/** The compose project Lando generated for an app */
data class ComposeProject(val name: String, val configFiles: List<String>, val workingDir: String?)

/** PHP facts read inside the container */
data class PhpRuntime(
    val version: String,
    val xdebugLoaded: Boolean,
    val xdebugMode: String,
    val clientPort: Int,
    val startWithRequest: String,
) {
    val stepDebugging: Boolean
        get() = xdebugLoaded && xdebugMode.split(',').map { it.trim() }.contains("debug")
}

/** A tooling command Lando offers for an app */
data class LandoTooling(val name: String, val description: String?)

object LandoModel {
    const val DEFAULT_XDEBUG_PORT = 9003

    /** Prints a JSON object with the PHP version and the effective Xdebug settings */
    const val PHP_PROBE_CODE =
        "echo json_encode(['version' => PHP_VERSION, 'xdebug' => extension_loaded('xdebug'), " +
            "'mode' => getenv('XDEBUG_MODE') !== false ? getenv('XDEBUG_MODE') : (string) ini_get('xdebug.mode'), " +
            "'port' => (string) (ini_get('xdebug.client_port') ?: ini_get('xdebug.remote_port')), " +
            "'start' => (string) ini_get('xdebug.start_with_request')]);"

    private val CORE_COMMANDS = setOf(
        "config", "destroy", "exec", "info", "init", "list", "logs", "poweroff", "rebuild", "restart",
        "share", "ssh", "start", "stop", "update", "version",
    )

    /**
     * Extracts the JSON document from Lando output. Lando may print build or pull
     * logs before the JSON when it has to prepare images.
     */
    fun parseJson(output: String): JsonElement {
        val lines = output.lines()
        for (i in lines.indices) {
            val trimmed = lines[i].trim()
            if (!trimmed.startsWith("[") && !trimmed.startsWith("{")) continue
            try {
                return JsonParser.parseString(lines.drop(i).joinToString("\n"))
            } catch (_: Exception) {
                // A log line that merely starts with a bracket; keep looking.
            }
        }
        throw IllegalArgumentException("No JSON found in Lando output")
    }

    fun parseServices(output: String): List<LandoService> =
        parseJson(output).asJsonArray.map { it.asJsonObject }.map { json ->
            val name = json.string("service") ?: ""
            LandoService(
                name = name,
                type = json.string("type"),
                version = json.string("version"),
                meUser = json.string("meUser"),
                appMount = json.string("appMount"),
                urls = json.array("urls").mapNotNull { it.takeIf { e -> e.isJsonPrimitive }?.asString },
                database = databaseFromInfo(name, json),
            )
        }

    private fun databaseFromInfo(service: String, json: JsonObject): DatabaseEndpoint? {
        val creds = json.obj("creds") ?: return null
        val external = json.obj("external_connection") ?: return null
        val port = external.get("port")?.takeIf { it.isJsonPrimitive }?.asString?.toIntOrNull() ?: return null
        val kind = databaseKind(json.string("type")) ?: return null
        return DatabaseEndpoint(
            service = service,
            kind = kind,
            version = json.string("version"),
            host = external.string("host") ?: "127.0.0.1",
            port = port,
            database = creds.string("database"),
            user = creds.string("user"),
            password = creds.string("password"),
        )
    }

    /** Lando types such as `mariadb`, `mysql:8.0`, `drupal-mysql` or `postgres` */
    fun databaseKind(type: String?): DatabaseKind? {
        val t = type?.lowercase() ?: return null
        return when {
            "mariadb" in t -> DatabaseKind.MARIADB
            "postgres" in t -> DatabaseKind.POSTGRESQL
            "mysql" in t -> DatabaseKind.MYSQL
            else -> null
        }
    }

    fun parseContainers(output: String): List<LandoContainer> =
        parseJson(output).asJsonArray.map { it.asJsonObject }.map { json ->
            LandoContainer(
                service = json.string("service") ?: "",
                name = json.string("name") ?: "",
                app = json.string("app") ?: "",
                sources = json.array("src").map { it.asString },
                running = json.get("running")?.asBoolean ?: false,
            )
        }

    fun parseContainerDetails(output: String): List<ContainerDetails> =
        parseJson(output).asJsonArray.map { it.asJsonObject }.map { json ->
            val config = json.obj("Config")
            val ports = json.obj("NetworkSettings")?.obj("Ports")
            ContainerDetails(
                name = (json.string("Name") ?: "").removePrefix("/"),
                mounts = json.array("Mounts").map { it.asJsonObject }.map {
                    DockerMount(it.string("Type") ?: "", it.string("Source") ?: "", it.string("Destination") ?: "")
                },
                env = config?.array("Env").orEmpty().mapNotNull { entry ->
                    val text = entry.asString
                    val eq = text.indexOf('=')
                    if (eq <= 0) null else text.substring(0, eq) to text.substring(eq + 1)
                }.toMap(),
                labels = config?.obj("Labels")?.entrySet()?.associate { it.key to it.value.asString }.orEmpty(),
                publishedPorts = ports?.entrySet()?.mapNotNull { (port, bindings) ->
                    val hostPort = bindings.takeIf { it.isJsonArray }?.asJsonArray
                        ?.firstNotNullOfOrNull { it.asJsonObject.string("HostPort")?.toIntOrNull() }
                    hostPort?.let { port to it }
                }?.toMap().orEmpty(),
            )
        }

    /**
     * Picks the PHP service: the configured one, else `php`, else `appserver`,
     * else the first service whose type mentions php.
     */
    fun selectPhpService(services: List<LandoService>, configured: String? = null): LandoService? {
        if (!configured.isNullOrBlank()) return services.firstOrNull { it.name == configured }
        return services.firstOrNull { it.name == "php" }
            ?: services.firstOrNull { it.name == "appserver" }
            ?: services.firstOrNull { Regex("(^|[-:])php").containsMatchIn(it.type ?: "") }
    }

    /** Finds a service container of the app defined by [landofile]; matching by path keeps apps with the same name apart */
    fun findContainer(containers: List<LandoContainer>, landofile: String, service: String): LandoContainer? {
        val target = PathUtil.key(landofile)
        return containers.firstOrNull { c -> c.service == service && c.sources.any { PathUtil.key(it) == target } }
    }

    /** All containers of the app defined by [landofile] */
    fun appContainers(containers: List<LandoContainer>, landofile: String): List<LandoContainer> {
        val target = PathUtil.key(landofile)
        return containers.filter { c -> c.sources.any { PathUtil.key(it) == target } }
    }

    /**
     * Turns the bind mounts of a container into path mappings for the app root.
     * Only directories at or below the app root count; Lando's own mounts
     * (scripts, certificates) and named volumes are left out.
     */
    fun mappingsFromMounts(
        mounts: List<DockerMount>,
        appRoots: List<String>,
        isDirectory: (String) -> Boolean = { true },
    ): List<PathMapping> {
        val mappings = mutableListOf<PathMapping>()
        for (mount in mounts) {
            if (mount.type != "bind") continue
            val source = PathUtil.normalizeMountSource(mount.source)
            val root = appRoots.firstOrNull { PathUtil.isWithin(source, it) } ?: continue
            if (!isDirectory(source)) continue
            // Report paths under the root the caller knows, not a resolved symlink target.
            val local = PathUtil.join(appRoots.first(), PathUtil.relative(root, source))
            if (mappings.none { it.local == local }) mappings += PathMapping(local, mount.destination)
        }
        return sortMappings(mappings)
    }

    fun sortMappings(mappings: List<PathMapping>): List<PathMapping> = mappings.sortedByDescending { it.local.length }

    /** Translates a host path into the container, using the most specific mapping */
    fun toRemotePath(localPath: String, mappings: List<PathMapping>): String? {
        for (mapping in sortMappings(mappings)) {
            if (!PathUtil.isWithin(localPath, mapping.local)) continue
            val relative = PathUtil.relative(mapping.local, localPath)
            return if (relative.isEmpty()) mapping.remote else mapping.remote.trimEnd('/') + "/" + relative.replace('\\', '/')
        }
        return null
    }

    /** Composer projects the container sees: the app root and each mounted directory below it */
    fun composerDirectories(root: String, mappings: List<PathMapping>, exists: (String) -> Boolean): List<String> =
        (listOf(root) + mappings.map { it.local }).distinct()
            .filter { PathUtil.isWithin(it, root) && toRemotePath(it, mappings) != null && exists(PathUtil.join(it, "vendor/autoload.php")) }

    /** The first of [names] that exists in [dir] */
    fun firstExisting(dir: String, names: List<String>, exists: (String) -> Boolean): String? =
        names.map { PathUtil.join(dir, it) }.firstOrNull(exists)

    fun parsePhpProbe(output: String): PhpRuntime {
        val json = parseJson(output).asJsonObject
        val port = json.string("port")?.toIntOrNull()?.takeIf { it > 0 }
        return PhpRuntime(
            version = json.string("version") ?: "",
            xdebugLoaded = json.get("xdebug")?.asBoolean ?: false,
            xdebugMode = json.string("mode") ?: "",
            clientPort = port ?: DEFAULT_XDEBUG_PORT,
            startWithRequest = json.string("start") ?: "",
        )
    }

    /**
     * The compose project behind a container, from the labels Docker Compose sets.
     * Lando deletes some generated files after start, so only existing ones are kept.
     */
    fun composeProject(labels: Map<String, String>, exists: (String) -> Boolean): ComposeProject? {
        val name = labels["com.docker.compose.project"] ?: return null
        val files = labels["com.docker.compose.project.config_files"].orEmpty()
            .split(',').map { it.trim() }.filter { it.isNotEmpty() && exists(it) }
        if (files.isEmpty()) return null
        return ComposeProject(name, files, labels["com.docker.compose.project.working_dir"])
    }

    /** The server name PhpStorm matches debug sessions against, from `PHP_IDE_CONFIG=serverName=...` */
    fun phpIdeServerName(env: Map<String, String>): String? =
        env["PHP_IDE_CONFIG"]?.split('&')?.map { it.trim() }
            ?.firstOrNull { it.startsWith("serverName=") }?.removePrefix("serverName=")?.takeIf { it.isNotBlank() }

    /**
     * A database a compose service runs, read from the official images' environment
     * variables; only reachable from the host when its port is published.
     */
    fun databaseFromContainer(service: String, details: ContainerDetails): DatabaseEndpoint? {
        val env = details.env
        val (kind, containerPort) = when {
            env.keys.any { it.startsWith("POSTGRES_") } -> DatabaseKind.POSTGRESQL to "5432/tcp"
            env.keys.any { it.startsWith("MARIADB_") } -> DatabaseKind.MARIADB to "3306/tcp"
            env.keys.any { it.startsWith("MYSQL_") } -> DatabaseKind.MYSQL to "3306/tcp"
            else -> return null
        }
        val hostPort = details.publishedPorts[containerPort] ?: return null
        return when (kind) {
            DatabaseKind.POSTGRESQL -> DatabaseEndpoint(
                service, kind, env["PG_MAJOR"], "127.0.0.1", hostPort,
                env["POSTGRES_DB"] ?: env["POSTGRES_USER"] ?: "postgres",
                env["POSTGRES_USER"] ?: "postgres", env["POSTGRES_PASSWORD"],
            )
            else -> DatabaseEndpoint(
                service, kind, env["MARIADB_MAJOR"] ?: env["MYSQL_MAJOR"], "127.0.0.1", hostPort,
                env["MARIADB_DATABASE"] ?: env["MYSQL_DATABASE"],
                env["MARIADB_USER"] ?: env["MYSQL_USER"] ?: "root",
                env["MARIADB_PASSWORD"] ?: env["MYSQL_PASSWORD"] ?: env["MARIADB_ROOT_PASSWORD"] ?: env["MYSQL_ROOT_PASSWORD"],
            )
        }
    }

    /** Tooling from the help Lando prints when run without arguments in an app */
    fun parseTooling(help: String): List<LandoTooling> {
        val result = mutableListOf<LandoTooling>()
        var inCommands = false
        for (raw in help.lines()) {
            val line = raw.replace(Regex("\u001B\\[[0-9;]*m"), "")
            when (line.trim()) {
                "Commands:" -> { inCommands = true; continue }
                "Options:", "Examples:" -> { inCommands = false; continue }
            }
            if (!inCommands) continue
            val match = Regex("^\\s+lando\\s+(\\S+)(?:\\s+[\\[<][^\\]>]*[\\]>])*\\s*(.*?)\\s*$").find(line) ?: continue
            val name = match.groupValues[1]
            if (name !in CORE_COMMANDS) result += LandoTooling(name, match.groupValues[2].ifBlank { null })
        }
        return result
    }

    /** The app name from a Landofile, without a YAML parser: `name:` is a top-level scalar */
    fun appName(landofile: String): String? =
        Regex("^name:\\s*['\"]?([^'\"#\\n]+?)['\"]?\\s*(#.*)?$", RegexOption.MULTILINE).find(landofile)?.groupValues?.get(1)

    /** A tooling snippet that switches Xdebug on and off without a rebuild */
    fun xdebugToolingSnippet(service: String): String {
        val reload = "kill -USR2 \$(pgrep -o php-fpm) 2>/dev/null || apachectl -k graceful"
        return """
            |tooling:
            |  xdebug-on:
            |    service: $service
            |    description: Enable Xdebug
            |    user: root
            |    cmd: docker-php-ext-enable xdebug && ($reload)
            |  xdebug-off:
            |    service: $service
            |    description: Disable Xdebug
            |    user: root
            |    cmd: rm -f /usr/local/etc/php/conf.d/docker-php-ext-xdebug.ini && ($reload)
            |""".trimMargin()
    }
}

private fun JsonObject.string(key: String): String? = get(key)?.takeIf { it.isJsonPrimitive }?.asString
private fun JsonObject.obj(key: String): JsonObject? = get(key)?.takeIf { it.isJsonObject }?.asJsonObject
private fun JsonObject.array(key: String): JsonArray = get(key)?.takeIf { it.isJsonArray }?.asJsonArray ?: JsonArray()
private fun JsonArray?.orEmpty(): JsonArray = this ?: JsonArray()
