package io.github.florianpat.lando.core

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertThrows
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Nested
import org.junit.jupiter.api.Test

class LandoModelTest {
    @Nested
    inner class ParseJson {
        @Test
        fun `skips build output printed before the JSON`() {
            val output = "#1 [internal] load build definition\n[+] Building 3.1s (12/12) FINISHED\n[{\"service\":\"php\"}]"
            assertEquals("php", LandoModel.parseJson(output).asJsonArray[0].asJsonObject["service"].asString)
        }

        @Test
        fun `fails without JSON`() {
            assertThrows(IllegalArgumentException::class.java) { LandoModel.parseJson("Error: app not found") }
        }
    }

    @Nested
    inner class Services {
        private val info = """
            [{"service":"appserver","type":"lamp-php","version":"8.2","meUser":"www-data","appMount":"/app","urls":["https://shop.lndo.site/"]},
             {"service":"database","type":"mariadb","version":"10.6","meUser":"www-data","appMount":"/app",
              "external_connection":{"host":"127.0.0.1","port":"52435"},"creds":{"database":"lamp","password":"lamp","user":"lamp"}},
             {"service":"cache","type":"redis","external_connection":{"host":"127.0.0.1","port":"not forwarded"}},
             {"service":"db2","type":"mysql","external_connection":{"host":"127.0.0.1","port":true},"creds":{"user":"a"}}]
        """.trimIndent()

        @Test
        fun `reads recipe services and their database endpoint`() {
            val services = LandoModel.parseServices(info)
            assertEquals(listOf("https://shop.lndo.site/"), services[0].urls)
            assertEquals(
                DatabaseEndpoint("database", DatabaseKind.MARIADB, "10.6", "127.0.0.1", 52435, "lamp", "lamp", "lamp"),
                services[1].database,
            )
        }

        @Test
        fun `ignores databases without a forwarded port`() {
            val services = LandoModel.parseServices(info)
            assertNull(services[2].database)
            assertNull(services[3].database)
        }

        @Test
        fun `prefers php over appserver and falls back to a PHP-typed service`() {
            val php = LandoService("php", "lando-compose", null, null, null, emptyList(), null)
            val appserver = LandoService("appserver", "lamp-php", null, null, null, emptyList(), null)
            val web = LandoService("web", "php:8.3", null, null, null, emptyList(), null)
            assertEquals("php", LandoModel.selectPhpService(listOf(appserver, php))?.name)
            assertEquals("web", LandoModel.selectPhpService(listOf(web))?.name)
            assertEquals("appserver", LandoModel.selectPhpService(listOf(appserver, php), "appserver")?.name)
        }
    }

    @Nested
    inner class Containers {
        private val containers = listOf(
            LandoContainer("php", "shop-php-1", "shop", listOf("/work/old-shop/.lando.yml"), false),
            LandoContainer("php", "shop-php-1", "shop", listOf("/work/shop/.lando.yml"), true),
            LandoContainer("database", "shop-database-1", "shop", listOf("/work/shop/.lando.yml"), true),
        )

        @Test
        fun `matches the service of the app with the same Landofile`() {
            assertTrue(LandoModel.findContainer(containers, "/work/shop/.lando.yml", "php")!!.running)
            assertNull(LandoModel.findContainer(containers, "/work/blog/.lando.yml", "php"))
            assertEquals(2, LandoModel.appContainers(containers, "/work/shop/.lando.yml").size)
        }

        @Test
        fun `matches Windows Landofile paths regardless of case`() {
            val windows = listOf(LandoContainer("php", "portal-php-1", "portal", listOf("C:\\Users\\dev\\portal\\.lando.yml"), true))
            assertEquals("portal-php-1", LandoModel.findContainer(windows, "c:\\Users\\dev\\portal\\.lando.yml", "php")?.name)
        }

        @Test
        fun `reads docker inspect output`() {
            val inspect = """
                [{"Name":"/portal-php-1",
                  "Mounts":[{"Type":"bind","Source":"/host_mnt/Users/dev/portal/app/api","Destination":"/var/www/html/api"}],
                  "Config":{"Env":["PHP_IDE_CONFIG=serverName=portal.lndo.site","EMPTY="],
                            "Labels":{"com.docker.compose.project":"portal"}},
                  "NetworkSettings":{"Ports":{"9000/tcp":null,"3306/tcp":[{"HostIp":"0.0.0.0","HostPort":"5442"}]}}}]
            """.trimIndent()
            val details = LandoModel.parseContainerDetails(inspect).single()
            assertEquals("portal-php-1", details.name)
            assertEquals("serverName=portal.lndo.site", details.env["PHP_IDE_CONFIG"])
            assertEquals("", details.env["EMPTY"])
            assertEquals(mapOf("3306/tcp" to 5442), details.publishedPorts)
            assertEquals("portal.lndo.site", LandoModel.phpIdeServerName(details.env))
        }
    }

    @Nested
    inner class Mappings {
        private val lando = listOf(
            DockerMount("bind", "/host_mnt/Users/dev/.lando/scripts", "/helpers"),
            DockerMount("volume", "/var/lib/docker/volumes/x/_data", "/var/www/.composer"),
        )

        @Test
        fun `maps a whole-project mount`() {
            val mounts = lando + DockerMount("bind", "/host_mnt/Users/dev/shop", "/var/task")
            assertEquals(listOf(PathMapping("/Users/dev/shop", "/var/task")), LandoModel.mappingsFromMounts(mounts, listOf("/Users/dev/shop")))
        }

        @Test
        fun `maps several partial mounts, most specific first`() {
            val mounts = lando + listOf(
                DockerMount("bind", "/host_mnt/Users/dev/portal/app/api", "/var/www/html/api"),
                DockerMount("bind", "/host_mnt/Users/dev/portal/deploy", "/app/deploy"),
                DockerMount("bind", "/Users/dev/portal-shared", "/shared"),
            )
            assertEquals(
                listOf(PathMapping("/Users/dev/portal/app/api", "/var/www/html/api"), PathMapping("/Users/dev/portal/deploy", "/app/deploy")),
                LandoModel.mappingsFromMounts(mounts, listOf("/Users/dev/portal")),
            )
        }

        @Test
        fun `leaves out file mounts and reports paths under the known root`() {
            val mounts = listOf(
                DockerMount("bind", "/private/tmp/shop", "/app"),
                DockerMount("bind", "/private/tmp/shop/php.ini", "/usr/local/etc/php/conf.d/zz.ini"),
            )
            assertEquals(
                listOf(PathMapping("/tmp/shop", "/app")),
                LandoModel.mappingsFromMounts(mounts, listOf("/tmp/shop", "/private/tmp/shop")) { !it.endsWith(".ini") },
            )
        }

        @Test
        fun `maps Windows mounts and translates Windows paths`() {
            val mounts = listOf(DockerMount("bind", "/run/desktop/mnt/host/c/Users/dev/portal/app/api", "/var/www/html/api"))
            val mappings = LandoModel.mappingsFromMounts(mounts, listOf("C:\\Users\\dev\\portal"))
            assertEquals(listOf(PathMapping("C:\\Users\\dev\\portal\\app\\api", "/var/www/html/api")), mappings)
            assertEquals("/var/www/html/api/src/Kernel.php", LandoModel.toRemotePath("c:\\Users\\dev\\portal\\app\\api\\src\\Kernel.php", mappings))
        }

        @Test
        fun `translates with the most specific mapping and not into siblings`() {
            val mappings = listOf(PathMapping("/Users/dev/portal", "/app"), PathMapping("/Users/dev/portal/app/api", "/var/www/html/api"))
            assertEquals("/var/www/html/api/src/Kernel.php", LandoModel.toRemotePath("/Users/dev/portal/app/api/src/Kernel.php", mappings))
            assertEquals("/app", LandoModel.toRemotePath("/Users/dev/portal", mappings))
            assertNull(LandoModel.toRemotePath("/Users/dev/portal-2/x.php", mappings))
        }
    }

    @Nested
    inner class ComposerProjects {
        @Test
        fun `finds Composer projects at the root and in mounted directories`() {
            val mappings = listOf(
                PathMapping("/w/portal/app/api", "/var/www/html/api"),
                PathMapping("/w/portal/app/cms", "/var/www/html/cms"),
                PathMapping("/w/portal/deploy", "/app/deploy"),
            )
            val files = setOf("/w/portal/app/api/vendor/autoload.php", "/w/portal/app/cms/vendor/autoload.php", "/w/portal/vendor/autoload.php")
            assertEquals(listOf("/w/portal/app/api", "/w/portal/app/cms"), LandoModel.composerDirectories("/w/portal", mappings) { it in files })
            assertEquals(
                listOf("/w/shop"),
                LandoModel.composerDirectories("/w/shop", listOf(PathMapping("/w/shop", "/app"))) { it == "/w/shop/vendor/autoload.php" },
            )
        }

        @Test
        fun `picks the first existing file`() {
            assertEquals("/w/shop/phpunit.xml.dist", LandoModel.firstExisting("/w/shop", listOf("phpunit.xml", "phpunit.xml.dist")) { it.endsWith(".dist") })
            assertNull(LandoModel.firstExisting("/w/shop", listOf("phpunit.xml")) { false })
        }
    }

    @Nested
    inner class Php {
        @Test
        fun `reads the probe and detects step debugging`() {
            val runtime = LandoModel.parsePhpProbe("""{"version":"8.2.30","xdebug":true,"mode":"debug,develop","port":"9000","start":"yes"}""")
            assertEquals(PhpRuntime("8.2.30", true, "debug,develop", 9000, "yes"), runtime)
            assertTrue(runtime.stepDebugging)
        }

        @Test
        fun `defaults the port and sees coverage mode as off`() {
            val runtime = LandoModel.parsePhpProbe("""{"version":"8.4.1","xdebug":true,"mode":"coverage","port":"","start":""}""")
            assertEquals(9003, runtime.clientPort)
            assertFalse(runtime.stepDebugging)
        }
    }

    @Nested
    inner class Compose {
        @Test
        fun `keeps only generated files that still exist`() {
            val labels = mapOf(
                "com.docker.compose.project" to "portal",
                "com.docker.compose.project.config_files" to "/h/.lando/compose/portal/globals-0.yml,/h/.lando/compose/portal/combined-0.yml,/h/.lando/compose/portal/php-0.yml",
                "com.docker.compose.project.working_dir" to "/h/.lando/compose/portal",
            )
            val project = LandoModel.composeProject(labels) { !it.endsWith("combined-0.yml") }
            assertEquals(
                ComposeProject("portal", listOf("/h/.lando/compose/portal/globals-0.yml", "/h/.lando/compose/portal/php-0.yml"), "/h/.lando/compose/portal"),
                project,
            )
            assertNull(LandoModel.composeProject(mapOf("com.docker.compose.project" to "x")) { true })
        }
    }

    @Nested
    inner class Databases {
        private fun details(env: Map<String, String>, ports: Map<String, Int>) = ContainerDetails("db", emptyList(), env, emptyMap(), ports)

        @Test
        fun `reads a published MariaDB from the image environment`() {
            val db = LandoModel.databaseFromContainer(
                "database",
                details(mapOf("MYSQL_DATABASE" to "db", "MYSQL_USER" to "db", "MYSQL_PASSWORD" to "secret", "MARIADB_MAJOR" to "10.3"), mapOf("3306/tcp" to 3307)),
            )
            assertEquals(DatabaseEndpoint("database", DatabaseKind.MARIADB, "10.3", "127.0.0.1", 3307, "db", "db", "secret"), db)
        }

        @Test
        fun `reads a published PostgreSQL`() {
            val db = LandoModel.databaseFromContainer(
                "database",
                details(mapOf("POSTGRES_USER" to "app", "POSTGRES_PASSWORD" to "pw", "PG_MAJOR" to "16"), mapOf("5432/tcp" to 5442)),
            )
            assertEquals(DatabaseEndpoint("database", DatabaseKind.POSTGRESQL, "16", "127.0.0.1", 5442, "app", "app", "pw"), db)
        }

        @Test
        fun `skips databases whose port is not published`() {
            assertNull(LandoModel.databaseFromContainer("database", details(mapOf("MYSQL_USER" to "db"), emptyMap())))
        }

        @Test
        fun `maps Lando service types to database kinds`() {
            assertEquals(DatabaseKind.MYSQL, LandoModel.databaseKind("drupal-mysql"))
            assertEquals(DatabaseKind.POSTGRESQL, LandoModel.databaseKind("postgres:16"))
            assertNull(LandoModel.databaseKind("redis"))
        }
    }

    @Nested
    inner class Tooling {
        @Test
        fun `lists tooling without core commands and argument placeholders`() {
            val help = """
                Usage:
                  lando <command> [args] [options]

                Commands:
                  lando composer          Runs composer commands
                  lando db-export [file]  Exports database from a database service to a file
                  lando db-import <file>  Imports a dump file into a database service
                  lando start             Starts your app
                  lando xdebug-on         Enable Xdebug

                Options:
                  --channel      Sets the update channel
            """.trimIndent()
            assertEquals(
                listOf(
                    LandoTooling("composer", "Runs composer commands"),
                    LandoTooling("db-export", "Exports database from a database service to a file"),
                    LandoTooling("db-import", "Imports a dump file into a database service"),
                    LandoTooling("xdebug-on", "Enable Xdebug"),
                ),
                LandoModel.parseTooling(help),
            )
        }

        @Test
        fun `reads the app name from a Landofile`() {
            assertEquals("shop", LandoModel.appName("# comment\nname: shop\nrecipe: lamp\n"))
            assertEquals("my-app", LandoModel.appName("name: 'my-app' # quoted\n"))
            assertNull(LandoModel.appName("services:\n  name: nested\n"))
        }

        @Test
        fun `puts the service into the Xdebug snippet`() {
            assertEquals(2, Regex("service: appserver").findAll(LandoModel.xdebugToolingSnippet("appserver")).count())
        }
    }
}
