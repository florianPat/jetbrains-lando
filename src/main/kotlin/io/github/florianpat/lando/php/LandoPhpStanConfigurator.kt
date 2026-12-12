package io.github.florianpat.lando.php

import com.intellij.openapi.application.ApplicationManager
import com.intellij.openapi.progress.ProgressIndicator
import com.intellij.openapi.project.Project
import com.jetbrains.php.config.interpreters.PhpInterpretersManagerImpl
import com.jetbrains.php.tools.quality.phpstan.PhpStanConfigurationManager
import com.jetbrains.php.tools.quality.phpstan.PhpStanOptionsConfiguration
import com.jetbrains.php.tools.quality.phpstan.PhpStanProjectConfiguration
import io.github.florianpat.lando.LandoIdeConfigurator
import io.github.florianpat.lando.core.LandoModel
import io.github.florianpat.lando.core.LandoProjectInfo
import io.github.florianpat.lando.core.PathUtil
import java.io.File

/** Points PHPStan at the app's own phpstan, run through the interpreter LandoPhpConfigurator created */
class LandoPhpStanConfigurator : LandoIdeConfigurator {
    override fun configure(project: Project, info: LandoProjectInfo, indicator: ProgressIndicator): List<String> {
        val service = info.phpService ?: return emptyList()
        val exists = { path: String -> File(path).exists() }
        val dir = LandoModel.composerDirectories(info.root, info.mappings, exists)
            .firstOrNull { exists(PathUtil.join(it, "vendor/bin/phpstan")) } ?: return emptyList()
        val tool = LandoModel.toRemotePath(PathUtil.join(dir, "vendor/bin/phpstan"), info.mappings) ?: return emptyList()
        val configFile = LandoModel.firstExisting(dir, listOf("phpstan.neon", "phpstan.neon.dist", "phpstan.dist.neon"), exists)
        var configured = false
        ApplicationManager.getApplication().invokeAndWait {
            val interpreter = PhpInterpretersManagerImpl.getInstance(project).findInterpreter(LandoPhpConfigurator.interpreterName(info.appName, service.name))
                ?: return@invokeAndWait
            val configuration = PhpStanConfigurationManager.getInstance(project).getOrCreateConfigurationByInterpreter(interpreter)
            configuration.toolPath = tool
            PhpStanProjectConfiguration.getInstance(project).selectedConfigurationId = configuration.id
            if (configFile != null) PhpStanOptionsConfiguration.getInstance(project).config = configFile
            configured = true
        }
        if (!configured) return listOf("PHPStan skipped: no Lando interpreter")
        return listOf("PHPStan through the interpreter: $tool" + (configFile?.let { ", ${PathUtil.relative(info.root, it)}" } ?: ""))
    }
}
