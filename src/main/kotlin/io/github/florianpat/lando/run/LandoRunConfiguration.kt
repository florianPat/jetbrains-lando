package io.github.florianpat.lando.run

import com.intellij.execution.ExecutionException
import com.intellij.execution.Executor
import com.intellij.execution.configurations.CommandLineState
import com.intellij.execution.configurations.ConfigurationFactory
import com.intellij.execution.configurations.ConfigurationTypeBase
import com.intellij.execution.configurations.RunConfiguration
import com.intellij.execution.configurations.RunConfigurationBase
import com.intellij.execution.configurations.RunConfigurationOptions
import com.intellij.execution.configurations.RunProfileState
import com.intellij.execution.configurations.RuntimeConfigurationError
import com.intellij.execution.process.ProcessHandler
import com.intellij.execution.runners.ExecutionEnvironment
import com.intellij.icons.AllIcons
import com.intellij.openapi.components.BaseState
import com.intellij.openapi.options.SettingsEditor
import com.intellij.openapi.project.Project
import com.intellij.ui.components.JBTextField
import com.intellij.util.execution.ParametersListUtil
import com.intellij.util.ui.FormBuilder
import io.github.florianpat.lando.LandoProjectService
import io.github.florianpat.lando.LandoRunner
import javax.swing.JComponent

/** Runs a Lando tooling command, the counterpart of a VS Code task; usable as a before-launch step */
class LandoRunConfigurationType : ConfigurationTypeBase(ID, "Lando", "Runs a Lando command such as composer, drush or db-import", AllIcons.Nodes.Console) {
    init {
        addFactory(object : ConfigurationFactory(this) {
            override fun getId(): String = ID
            override fun createTemplateConfiguration(project: Project): RunConfiguration = LandoRunConfiguration(project, this, "Lando")
            override fun getOptionsClass(): Class<out BaseState> = LandoRunConfigurationOptions::class.java
        })
    }

    companion object {
        const val ID = "LandoRunConfiguration"
    }
}

class LandoRunConfigurationOptions : RunConfigurationOptions() {
    private val commandProperty = string("").provideDelegate(this, "command")
    private val argumentsProperty = string("").provideDelegate(this, "arguments")

    var command: String?
        get() = commandProperty.getValue(this)
        set(value) = commandProperty.setValue(this, value)

    var arguments: String?
        get() = argumentsProperty.getValue(this)
        set(value) = argumentsProperty.setValue(this, value)
}

class LandoRunConfiguration(project: Project, factory: ConfigurationFactory, name: String) :
    RunConfigurationBase<LandoRunConfigurationOptions>(project, factory, name) {

    public override fun getOptions(): LandoRunConfigurationOptions = super.getOptions() as LandoRunConfigurationOptions

    override fun getConfigurationEditor(): SettingsEditor<out RunConfiguration> = LandoSettingsEditor()

    override fun checkConfiguration() {
        if (options.command.isNullOrBlank()) throw RuntimeConfigurationError("Enter the Lando command to run, e.g. composer")
        if (!LandoProjectService.getInstance(project).hasApp) throw RuntimeConfigurationError("The project has no .lando.yml at its root")
    }

    override fun getState(executor: Executor, environment: ExecutionEnvironment): RunProfileState = object : CommandLineState(environment) {
        override fun startProcess(): ProcessHandler {
            val root = LandoProjectService.getInstance(project).root ?: throw ExecutionException("The project has no .lando.yml at its root")
            val args = listOf(options.command!!.trim()) + ParametersListUtil.parse(options.arguments ?: "")
            return LandoRunner.processHandler(root, args)
        }
    }
}

private class LandoSettingsEditor : SettingsEditor<LandoRunConfiguration>() {
    private val command = JBTextField()
    private val arguments = JBTextField()

    override fun resetEditorFrom(configuration: LandoRunConfiguration) {
        command.text = configuration.options.command.orEmpty()
        arguments.text = configuration.options.arguments.orEmpty()
    }

    override fun applyEditorTo(configuration: LandoRunConfiguration) {
        configuration.options.command = command.text
        configuration.options.arguments = arguments.text
    }

    override fun createEditor(): JComponent = FormBuilder.createFormBuilder()
        .addLabeledComponent("Command:", command)
        .addLabeledComponent("Arguments:", arguments)
        .panel
}
