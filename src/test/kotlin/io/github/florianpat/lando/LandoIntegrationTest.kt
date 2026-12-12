package io.github.florianpat.lando

import com.intellij.database.dataSource.LocalDataSourceManager
import com.intellij.openapi.progress.EmptyProgressIndicator
import com.intellij.testFramework.PlatformTestUtil
import com.intellij.testFramework.fixtures.BasePlatformTestCase
import com.jetbrains.php.config.PhpProjectConfigurationFacade
import com.jetbrains.php.config.interpreters.PhpInterpretersManagerImpl
import com.jetbrains.php.config.interpreters.PhpInterpretersPhpInfoCacheImpl
import com.jetbrains.php.config.servers.PhpServersWorkspaceStateComponent
import com.jetbrains.php.debug.PhpProjectDebugConfiguration
import com.jetbrains.php.remote.interpreter.PhpRemoteSdkAdditionalData
import io.github.florianpat.lando.core.LandoInspector
import io.github.florianpat.lando.core.LandoModel
import io.github.florianpat.lando.database.LandoDatabaseConfigurator
import io.github.florianpat.lando.php.LandoPhpConfigurator
import io.github.florianpat.lando.php.LandoPhpStanConfigurator
import com.jetbrains.php.phpunit.PhpUnitSettingsManager
import com.jetbrains.php.remote.phpunit.PhpUnitByInterpreterSettings
import com.jetbrains.php.tools.quality.phpstan.PhpStanConfigurationManager
import com.jetbrains.php.tools.quality.phpstan.PhpStanProjectConfiguration
import java.io.File

/**
 * Configures a headless IDE for a real, running Lando app. Runs only when
 * LANDO_IT_ROOT names the app's directory, e.g.
 * `LANDO_IT_ROOT=~/work/shop ./gradlew test --tests '*LandoIntegrationTest*'`; LANDO_IT_SERVICE picks
 * another PHP service than the default.
 */
class LandoIntegrationTest : BasePlatformTestCase() {
    private val root: String? = System.getenv("LANDO_IT_ROOT")?.takeIf { File(it, ".lando.yml").isFile }

    fun testConfiguresTheIdeForARunningApp() {
        val root = root ?: return
        val landofile = File(root, ".lando.yml")
        val info = LandoInspector.inspect(root, landofile.path, LandoModel.appName(landofile.readText()) ?: "app", System.getenv("LANDO_IT_SERVICE"))
        println("Lando app: $info")
        assertNotNull("PHP container not running", info.phpContainer)
        assertFalse(info.mappings.isEmpty())

        val lines = LandoPhpConfigurator().configure(project, info, EmptyProgressIndicator()) +
            LandoPhpStanConfigurator().configure(project, info, EmptyProgressIndicator()) +
            LandoDatabaseConfigurator().configure(project, info, EmptyProgressIndicator())
        PlatformTestUtil.dispatchAllEventsInIdeEventQueue()
        lines.forEach { println("configured: $it") }

        val interpreter = PhpInterpretersManagerImpl.getInstance(project).interpreters.single { it.name.startsWith("Lando: ") }
        val sdkData = interpreter.phpSdkAdditionalData as PhpRemoteSdkAdditionalData
        assertEquals(info.mappings.size, sdkData.pathMappings.pathMappings.size)
        assertEquals(interpreter.name, PhpProjectConfigurationFacade.getInstance(project).projectConfiguration.interpreterName)
        val phpInfo = PhpInterpretersPhpInfoCacheImpl.getInstance(project).getPhpInfo(interpreter.name)
        assertEquals("PHP info not read through the interpreter: $lines", info.runtime!!.version, phpInfo?.version)

        val server = PhpServersWorkspaceStateComponent.getInstance(project).servers.single()
        assertEquals(info.mappings.size, server.mappings.size)
        assertTrue(info.runtime!!.clientPort in PhpProjectDebugConfiguration.getInstance(project).state.getXDebugDebugPorts())

        val phpUnit = PhpUnitSettingsManager.getInstance(project).allSettings
            .singleOrNull { (it as? PhpUnitByInterpreterSettings)?.getInterpreterId() == interpreter.id }
        println("phpunit: ${phpUnit?.customLoaderPath} ${phpUnit?.configurationFilePath}")
        assertEquals(lines.any { it.startsWith("PHPUnit") }, phpUnit?.customLoaderPath?.endsWith("/vendor/autoload.php") == true)

        val phpStan = PhpStanConfigurationManager.getInstance(project).getConfigurationByInterpreter(interpreter)
        println("phpstan: ${phpStan?.toolPath} selected=${PhpStanProjectConfiguration.getInstance(project).selectedConfigurationId == phpStan?.id}")
        assertEquals(lines.any { it.startsWith("PHPStan through") }, phpStan?.toolPath?.endsWith("/vendor/bin/phpstan") == true)

        val dataSources = LocalDataSourceManager.getInstance(project).dataSources.filter { it.name.startsWith("Lando: ") }
        assertEquals(info.databases.size, dataSources.size)
        dataSources.forEach { println("data source: ${it.name} ${it.url} ${it.username} ${it.databaseDriver?.id}") }
    }
}
