package net.internetisalie.lunar.run

import com.intellij.execution.ExecutionException
import com.intellij.execution.Executor
import com.intellij.execution.configuration.EnvironmentVariablesData
import com.intellij.execution.configuration.EnvironmentVariablesTextFieldWithBrowseButton
import com.intellij.execution.configurations.*
import com.intellij.execution.executors.DefaultDebugExecutor
import com.intellij.execution.process.ProcessHandler
import com.intellij.execution.process.ProcessHandlerFactory
import com.intellij.execution.process.ProcessTerminatedListener
import com.intellij.execution.runners.ExecutionEnvironment
import com.intellij.openapi.components.BaseState
import com.intellij.openapi.components.StoredProperty
import com.intellij.openapi.fileChooser.FileChooserDescriptorFactory
import com.intellij.openapi.options.SettingsEditor
import com.intellij.openapi.project.Project
import com.intellij.openapi.ui.ComboBox
import com.intellij.openapi.ui.TextFieldWithBrowseButton
import com.intellij.openapi.util.NotNullLazyValue
import com.intellij.ui.JBIntSpinner
import com.intellij.ui.RawCommandLineEditor
import com.intellij.ui.components.fields.ExpandableTextField
import com.intellij.util.execution.ParametersListUtil
import com.intellij.util.ui.FormBuilder
import net.internetisalie.lunar.lang.LuaIcons
import net.internetisalie.lunar.lang.path.PathConfiguration
import net.internetisalie.lunar.toolchain.exec.LuaExecutionEnvironmentBuilder
import net.internetisalie.lunar.toolchain.exec.LuaInterpreterCommandLines
import net.internetisalie.lunar.toolchain.model.LuaRegisteredTool
import net.internetisalie.lunar.toolchain.registry.LuaToolchainRegistry
import net.internetisalie.lunar.toolchain.ui.LuaRuntimeComboBox
import net.internetisalie.lunar.ui.addMnemonicLabeledComponent
import net.internetisalie.lunar.util.LuaFileUtil
import java.nio.file.Path
import javax.swing.JComponent
import javax.swing.JPanel

class LuaRunConfigurationType :
    ConfigurationTypeBase(
        ID,
        "Lua",
        "Lua run configuration type",
        NotNullLazyValue.createValue { LuaIcons.FILE },
    ) {
    init {
        addFactory(LuaRunConfigurationFactory(this))
    }

    companion object {
        const val ID: String = "LuaRunConfiguration"
    }
}

class LuaRunConfigurationFactory(
    type: ConfigurationTypeBase,
) : ConfigurationFactory(type) {
    override fun getId(): String = LuaRunConfigurationType.ID

    override fun createTemplateConfiguration(project: Project): RunConfiguration =
        LuaRunConfiguration(project, this, "Lua")

    override fun getOptionsClass(): Class<out BaseState> = LuaRunConfigurationOptions::class.java
}

class LuaRunConfigurationOptions : RunConfigurationOptions() {
    private val myScriptName: StoredProperty<String?> =
        string("").provideDelegate(
            this,
            "scriptName",
        )

    private val myInterpreter: StoredProperty<String?> =
        string("").provideDelegate(
            this,
            "interpreter",
        )

    private val myWorkingDirectory: StoredProperty<String?> =
        string("").provideDelegate(
            this,
            "workingDirectory",
        )

    private val mySourcePath: StoredProperty<String?> =
        string("").provideDelegate(
            this,
            "sourcePath",
        )

    private val myEnvironmentVariables: StoredProperty<MutableMap<String, String>> =
        map<String, String>().provideDelegate(
            this,
            "environmentVariables",
        )
    private val myEnvironmentFile: StoredProperty<String?> =
        string("").provideDelegate(
            this,
            "environmentFile",
        )

    // Pass the parent environment by default, as the platform does (BUG-128): HOME, PATH and LANG
    // must reach the process.
    private val myEnvironmentProcess: StoredProperty<String?> =
        string("true").provideDelegate(
            this,
            "environmentProcess",
        )

    private val myProgramArguments: StoredProperty<String?> =
        string("").provideDelegate(
            this,
            "programArguments",
        )

    private val myInterpreterArguments: StoredProperty<String?> =
        string("").provideDelegate(
            this,
            "interpreterArguments",
        )

    private val myDebugPort: StoredProperty<Int> =
        property(DEFAULT_DEBUG_PORT).provideDelegate(
            this,
            "debugPort",
        )

    var interpreter: String?
        get() = myInterpreter.getValue(this)
        set(interpreter) {
            myInterpreter.setValue(this, interpreter)
        }

    var scriptName: String?
        get() = myScriptName.getValue(this)
        set(scriptName) {
            myScriptName.setValue(this, scriptName)
        }

    var workingDirectory: String?
        get() = myWorkingDirectory.getValue(this)
        set(workingDirectory) {
            myWorkingDirectory.setValue(this, workingDirectory)
        }

    var sourcePath: String?
        get() = mySourcePath.getValue(this)
        set(sourcePath) {
            mySourcePath.setValue(this, sourcePath)
        }

    var environmentVariables: MutableMap<String, String>
        get() = myEnvironmentVariables.getValue(this)
        set(environmentVariables) {
            myEnvironmentVariables.setValue(this, environmentVariables)
        }

    var environmentFile: String?
        get() = myEnvironmentFile.getValue(this)
        set(environmentFile) {
            myEnvironmentFile.setValue(this, environmentFile)
        }

    var environmentProcess: String?
        get() = myEnvironmentProcess.getValue(this)
        set(environmentProcess) {
            myEnvironmentProcess.setValue(this, environmentProcess)
        }

    var programArguments: String?
        get() = myProgramArguments.getValue(this)
        set(programArguments) {
            myProgramArguments.setValue(this, programArguments)
        }

    var interpreterArguments: String?
        get() = myInterpreterArguments.getValue(this)
        set(interpreterArguments) {
            myInterpreterArguments.setValue(this, interpreterArguments)
        }

    var debugPort: Int
        get() = myDebugPort.getValue(this)
        set(debugPort) {
            myDebugPort.setValue(this, debugPort)
        }

    companion object {
        const val DEFAULT_DEBUG_PORT: Int = 8172
    }
}

class LuaRunConfiguration(
    project: Project,
    factory: ConfigurationFactory?,
    name: String?,
) : RunConfigurationBase<LuaRunConfigurationOptions?>(project, factory, name) {
    override fun getOptions(): LuaRunConfigurationOptions = super.getOptions() as LuaRunConfigurationOptions

    var scriptName: String?
        get() = options.scriptName
        set(scriptName) {
            options.scriptName = scriptName
        }

    var interpreter: LuaRegisteredTool?
        get() {
            val interpreterPath = options.interpreter ?: return null
            if (interpreterPath.isEmpty()) return null
            return LuaToolchainRegistry.getInstance().findByPath(interpreterPath)
                ?: adHocRuntime(interpreterPath)
        }
        set(interpreter) {
            options.interpreter = interpreter?.path
        }

    /**
     * The RUNTIME tool to actually run with (TOOLING-05 §3.2, ROCKS-16 follow-up): an explicit
     * stored path always wins, otherwise the project-resolved runtime. Kept as an execution-time
     * resolution — deliberately NOT folded into [interpreter] — so an unset config tracks the
     * project default dynamically instead of freezing a snapshot into the run configuration.
     */
    fun resolveInterpreter(): LuaRegisteredTool? = resolveConfiguredRuntime(project, options.interpreter)

    var workingDirectory: String?
        get() = options.workingDirectory
        set(workingDirectory) {
            options.workingDirectory = workingDirectory
        }

    /** The working directory to launch in, falling back to the project base path when unset (#56). */
    fun effectiveWorkDirectory(): String? = workingDirectory?.takeIf { it.isNotEmpty() } ?: project.basePath

    var sourcePath: String?
        get() = options.sourcePath
        set(sourcePath) {
            options.sourcePath = sourcePath
        }

    var debugPort: Int
        get() = options.debugPort
        set(debugPort) {
            options.debugPort = debugPort
        }

    var environmentVariables: EnvironmentVariablesData?
        get() =
            EnvironmentVariablesData.create(
                options.environmentVariables,
                options.environmentProcess.toBoolean(),
                options.environmentFile,
            )
        set(environmentVariables) {
            if (environmentVariables != null) {
                options.environmentVariables = environmentVariables.envs.toMutableMap()
                options.environmentProcess = environmentVariables.isPassParentEnvs.toString()
                options.environmentFile = environmentVariables.environmentFile
            } else {
                options.environmentVariables = mutableMapOf()
                options.environmentProcess = null
                options.environmentFile = null
            }
        }

    var programArguments: String?
        get() = options.programArguments
        set(programArguments) {
            options.programArguments = programArguments
        }

    var interpreterArguments: String?
        get() = options.interpreterArguments
        set(interpreterArguments) {
            options.interpreterArguments = interpreterArguments
        }

    override fun getConfigurationEditor(): SettingsEditor<out RunConfiguration?> = LuaRunSettingsEditor(project)

    override fun checkConfiguration() {
        if (resolveInterpreter() == null) {
            throw RuntimeConfigurationException(
                "No Lua runtime is configured. Add one under " +
                    "Settings | Languages & Frameworks | Lua | Toolchain.",
            )
        }
        if (options.scriptName.isNullOrEmpty()) {
            throw RuntimeConfigurationWarning("No script file configured")
        }
    }

    override fun getState(
        executor: Executor,
        environment: ExecutionEnvironment,
    ): RunProfileState {
        return object : CommandLineState(environment) {
            override fun startProcess(): ProcessHandler {
                val interpreter =
                    resolveInterpreter()
                        ?: throw ExecutionException(
                            "No Lua runtime is configured. Add one under " +
                                "Settings | Languages & Frameworks | Lua | Toolchain.",
                        )
                val commandLine = LuaInterpreterCommandLines.forBinary(Path.of(interpreter.path))

                val interpreterArguments = ParametersListUtil.parse(interpreterArguments.orEmpty())
                commandLine.withParameters(interpreterArguments)

                val scriptName = options.scriptName.orEmpty()
                if (!scriptName.isEmpty()) {
                    commandLine.withParameters(scriptName)
                } else {
                    commandLine.withParameters("-v", "-i")
                }

                val programArguments = ParametersListUtil.parse(programArguments.orEmpty())
                commandLine.withParameters(programArguments)

                val workDir = effectiveWorkDirectory()
                if (!workDir.isNullOrEmpty()) commandLine.withWorkDirectory(workDir)

                environmentVariables?.configureCommandLine(commandLine, true)

                // Debugging support
                if (executor.getId() == DefaultDebugExecutor.EXECUTOR_ID) {
                    val pluginLuaPath =
                        LuaFileUtil.getPluginVirtualDirectoryChild("lua")
                            ?: throw ExecutionException("Failed to locate plugin directory")
                    val debuggerPreloaderFile =
                        pluginLuaPath.findChild(DEBUGGER_PRELOADER_FILE)
                            ?: throw ExecutionException("Failed to locate debugger preloader")

                    commandLine.withEnvironment(
                        ENV_LUNAR_LUA_PATH_TEMPLATE,
                        pluginLuaPath.path + "/?/init.lua;" + pluginLuaPath.path + "/?.lua",
                    )
                    commandLine.withEnvironment(ENV_LUNAR_DEBUGGER_PACKAGE, DEBUGGER_PACKAGE)
                    commandLine.withEnvironment(ENV_LUA_INIT, "@${debuggerPreloaderFile.path}")
                    commandLine.withEnvironment(ENV_MOBDEBUG_PORT, debugPort.toString())
                }

                // TOOLING-05 §2.5: PATH prepend + LUA_PATH/LUA_CPATH from the env builder, honoring
                // the run-config sourcePath override (verbatim LUA_PATH, PATH prepend still applies).
                LuaExecutionEnvironmentBuilder
                    .getInstance(project)
                    .build(sourcePath)
                    .applyTo(commandLine)

                val processHandler =
                    ProcessHandlerFactory
                        .getInstance()
                        .createColoredProcessHandler(commandLine)

                ProcessTerminatedListener.attach(processHandler)
                if (executor.getId() == DefaultDebugExecutor.EXECUTOR_ID) {
                    processHandler.addProcessListener(LuaMissingSocketListener(project))
                }
                return processHandler
            }
        }
    }

    companion object {
        const val DEBUGGER_PRELOADER_FILE = "debug.lua"
        const val DEBUGGER_PACKAGE = "mobdebug"
        const val ENV_LUA_INIT = "LUA_INIT"
        const val ENV_LUNAR_LUA_PATH_TEMPLATE = "LUNAR_LUA_PATH_TEMPLATE"
        const val ENV_LUNAR_DEBUGGER_PACKAGE = "LUNAR_DEBUGGER_PACKAGE"
        const val ENV_MOBDEBUG_PORT = "MOBDEBUG_PORT"
    }
}

class LuaRunSettingsEditor(
    project: Project,
) : SettingsEditor<LuaRunConfiguration>() {
    private val myPanel: JPanel
    private val interpreterField = ComboBox<LuaRegisteredTool>()
    private val scriptPathField = TextFieldWithBrowseButton()
    private val workingDirectoryField = TextFieldWithBrowseButton()
    private val sourcePathField =
        ExpandableTextField(
            { value -> value.split(PathConfiguration.TEMPLATE_SEPARATOR) },
            { entries -> entries.joinToString(PathConfiguration.TEMPLATE_SEPARATOR) },
        )
    private val environmentVariablesField = EnvironmentVariablesTextFieldWithBrowseButton()
    private val interpreterArgumentsField = RawCommandLineEditor()
    private val programArgumentsField = RawCommandLineEditor()
    private val debugPortField = JBIntSpinner(LuaRunConfigurationOptions.DEFAULT_DEBUG_PORT, 1, 65535)

    init {
        LuaRuntimeComboBox.customize(project, interpreterField)

        scriptPathField.addBrowseFolderListener(
            project,
            FileChooserDescriptorFactory.singleFileOrDir(),
        )

        workingDirectoryField.addBrowseFolderListener(
            project,
            FileChooserDescriptorFactory.singleDir(),
        )

        myPanel =
            FormBuilder
                .createFormBuilder()
                .addMnemonicLabeledComponent("&Runtime:", interpreterField)
                .addMnemonicLabeledComponent("&Script file:", scriptPathField)
                .addMnemonicLabeledComponent("&Working directory:", workingDirectoryField)
                .addMnemonicLabeledComponent("Source path &templates:", sourcePathField)
                .addMnemonicLabeledComponent("&Environment variables:", environmentVariablesField)
                .addMnemonicLabeledComponent("Runtime &arguments:", interpreterArgumentsField)
                .addMnemonicLabeledComponent("&Program arguments:", programArgumentsField)
                .addMnemonicLabeledComponent("&Debug port:", debugPortField)
                .panel
    }

    override fun resetEditorFrom(runConfiguration: LuaRunConfiguration) {
        scriptPathField.text = runConfiguration.scriptName ?: ""
        interpreterField.item = runConfiguration.interpreter
        workingDirectoryField.text = runConfiguration.workingDirectory ?: ""
        sourcePathField.text = runConfiguration.sourcePath ?: ""
        environmentVariablesField.data = runConfiguration.environmentVariables ?: EnvironmentVariablesData.DEFAULT
        interpreterArgumentsField.text = runConfiguration.interpreterArguments ?: ""
        programArgumentsField.text = runConfiguration.programArguments ?: ""
        debugPortField.number = runConfiguration.debugPort
    }

    override fun applyEditorTo(runConfiguration: LuaRunConfiguration) {
        runConfiguration.scriptName = scriptPathField.text
        runConfiguration.interpreter = interpreterField.item
        runConfiguration.workingDirectory = workingDirectoryField.text
        runConfiguration.sourcePath = sourcePathField.text
        runConfiguration.environmentVariables = environmentVariablesField.data
        runConfiguration.interpreterArguments = interpreterArgumentsField.text
        runConfiguration.programArguments = programArgumentsField.text
        runConfiguration.debugPort = debugPortField.number
    }

    override fun createEditor(): JComponent = myPanel
}
