package io.github.florianpat.lando.core

import com.intellij.execution.configurations.GeneralCommandLine
import com.intellij.execution.configurations.PathEnvironmentVariableUtil
import com.intellij.execution.process.CapturingProcessHandler
import com.intellij.util.EnvironmentUtil
import java.io.File

/** Runs the Lando and Docker CLIs with the user's shell environment */
object LandoCli {
    class CommandFailedException(message: String) : Exception(message)

    /**
     * Resolves a binary on the login shell's PATH: an IDE started from the Dock
     * inherits a PATH without the directories installers add in shell profiles.
     */
    fun executable(name: String): String {
        val path = EnvironmentUtil.getValue("PATH")
        PathEnvironmentVariableUtil.findInPath(name, path, null)?.let { return it.absolutePath }
        val home = System.getProperty("user.home")
        return listOf("$home/.lando/bin/$name", "/usr/local/bin/$name", "/opt/homebrew/bin/$name", "$home/.docker/bin/$name")
            .firstOrNull { File(it).canExecute() } ?: name
    }

    fun commandLine(workDir: String, binary: String, args: List<String>): GeneralCommandLine =
        GeneralCommandLine(listOf(executable(binary)) + args)
            .withWorkDirectory(workDir)
            .withParentEnvironmentType(GeneralCommandLine.ParentEnvironmentType.CONSOLE)
            .withCharset(Charsets.UTF_8)

    /** Runs a command to completion and returns its standard output */
    fun run(workDir: String, binary: String, args: List<String>, timeoutMs: Int = 120_000): String {
        val output = CapturingProcessHandler(commandLine(workDir, binary, args)).runProcess(timeoutMs)
        if (output.isTimeout) throw CommandFailedException("$binary ${args.joinToString(" ")} timed out")
        if (output.exitCode != 0 && output.stdout.isBlank()) {
            throw CommandFailedException("$binary ${args.joinToString(" ")} failed: ${output.stderr.trim().take(500)}")
        }
        return output.stdout
    }
}
