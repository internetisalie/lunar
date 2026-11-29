package net.internetisalie.lunar.run.test

import com.intellij.execution.configuration.EnvironmentVariablesData
import com.intellij.testFramework.fixtures.BasePlatformTestCase
import net.internetisalie.lunar.lang.LuaLanguageLevel
import net.internetisalie.lunar.platform.LuaPlatform
import net.internetisalie.lunar.toolchain.model.LuaRegisteredTool
import net.internetisalie.lunar.toolchain.model.LuaRuntimeInfo
import net.internetisalie.lunar.toolchain.model.LuaToolHealth
import net.internetisalie.lunar.toolchain.model.Origin
import net.internetisalie.lunar.toolchain.registry.LuaToolchainAppState
import net.internetisalie.lunar.toolchain.registry.LuaToolchainProjectSettings
import net.internetisalie.lunar.toolchain.registry.LuaToolchainProjectState
import net.internetisalie.lunar.toolchain.registry.LuaToolchainRegistry

class LuaTestRunConfigurationTest : BasePlatformTestCase() {
    /** BUG-128: a new test configuration passes the parent environment (HOME, PATH) to the process. */
    fun testPassParentEnvDefaultsOn() {
        val factory = LuaTestRunConfigurationType.getInstance().configurationFactories[0]
        val config = factory.createTemplateConfiguration(project) as LuaTestRunConfiguration
        assertTrue(config.environmentVariables?.isPassParentEnvs ?: false)
        config.environmentVariables = EnvironmentVariablesData.create(emptyMap(), false)
        assertFalse(config.environmentVariables?.isPassParentEnvs ?: true)
    }

    fun testConfigurationProperties() {
        val targetProject = project
        val type = LuaTestRunConfigurationType.getInstance()
        val factory = type.configurationFactories[0]
        val config = factory.createTemplateConfiguration(targetProject) as LuaTestRunConfiguration

        // Default values
        assertEquals(LuaTestFramework.BUSTED, config.testFramework)
        assertEquals("FILE", config.testTargetType)
        assertEquals("", config.testTarget)

        // Mutating fields
        config.testFramework = LuaTestFramework.LUNITY
        config.testTargetType = "DIRECTORY"
        config.testTarget = "/path/to/tests"
        config.extraTestArguments = "--verbose"
        config.failedTestNames = "test1,test2"

        // Env vars
        val envs = mapOf("VAR1" to "value1", "VAR2" to "value2")
        config.environmentVariables = EnvironmentVariablesData.create(envs, true)

        // Verification of getters/setters
        assertEquals(LuaTestFramework.LUNITY, config.testFramework)
        assertEquals("DIRECTORY", config.testTargetType)
        assertEquals("/path/to/tests", config.testTarget)
        assertEquals("--verbose", config.extraTestArguments)
        assertEquals("test1,test2", config.failedTestNames)
        assertEquals(envs, config.environmentVariables?.envs)
        assertTrue(config.environmentVariables?.isPassParentEnvs ?: false)

        // Options serialization/deserialization verification
        val state = config.options
        assertNotNull(state)
        assertEquals("LUNITY", state.testFramework)
        assertEquals("DIRECTORY", state.testTargetType)
        assertEquals("/path/to/tests", state.testTarget)
        assertEquals("--verbose", state.extraTestArguments)
        assertEquals("test1,test2", state.failedTestNames)
        assertEquals(envs, state.environmentVariables)
    }

    fun testRunLineMarkerProvider() {
        myFixture.configureByText(
            "my_spec.lua",
            """
            describe("suite", function()
                it("test", function()
                end)
            end)
            function test_lunity()
            end
            """.trimIndent(),
        )

        val gutters = myFixture.findAllGutters()
        val runGutters = gutters.filter { it.icon == com.intellij.icons.AllIcons.RunConfigurations.TestState.Run }
        assertEquals(3, runGutters.size)
    }

    fun testProducerFromContextBustedSpec() {
        val psiFile =
            myFixture.configureByText(
                "my_spec.lua",
                """
                describe("suite", function()
                    it("test", function()
                    end)
                end)
                """.trimIndent(),
            )

        val context =
            com.intellij.execution.actions
                .ConfigurationContext(psiFile)
        val producer = LuaTestRunConfigurationProducer()
        val configFromContext =
            producer.createConfigurationFromContext(context) ?: throw AssertionError("Expected config")
        val config = configFromContext.configuration as LuaTestRunConfiguration

        assertEquals(LuaTestFramework.BUSTED, config.testFramework)
        assertEquals("FILE", config.testTargetType)
        assertEquals(psiFile.virtualFile.path, config.testTarget)
        assertEquals("Lua Tests: my_spec.lua", config.name)
    }

    fun testProducerFromContextBustedDescribe() {
        val psiFile =
            myFixture.configureByText(
                "my_spec.lua",
                """
                describe("suite", function()
                    it("test", function()
                    end)
                end)
                """.trimIndent(),
            )

        val describeOffset = psiFile.text.indexOf("describe")
        val element = psiFile.findElementAt(describeOffset)!!
        val context =
            com.intellij.execution.actions
                .ConfigurationContext(element)
        val producer = LuaTestRunConfigurationProducer()
        val configFromContext =
            producer.createConfigurationFromContext(context) ?: throw AssertionError("Expected config")
        val config = configFromContext.configuration as LuaTestRunConfiguration

        assertEquals(LuaTestFramework.BUSTED, config.testFramework)
        assertEquals("PATTERN", config.testTargetType)
        assertEquals("suite", config.testTarget)
        assertEquals("Lua Tests: suite", config.name)
    }

    fun testProducerFromContextLunity() {
        val psiFile =
            myFixture.configureByText(
                "test_math.lua",
                """
                function test_addition()
                end
                """.trimIndent(),
            )

        val context =
            com.intellij.execution.actions
                .ConfigurationContext(psiFile)
        val producer = LuaTestRunConfigurationProducer()
        val configFromContext =
            producer.createConfigurationFromContext(context) ?: throw AssertionError("Expected config")
        val config = configFromContext.configuration as LuaTestRunConfiguration

        assertEquals(LuaTestFramework.LUNITY, config.testFramework)
        assertEquals("FILE", config.testTargetType)
        assertEquals(psiFile.virtualFile.path, config.testTarget)
    }

    /** BUG-129: a file the gutter marks is runnable whatever its name. */
    fun testProducerAcceptsMarkedTestFunctionInAnyFile() {
        val psiFile =
            myFixture.configureByText(
                "exits.lua",
                "local function track() end\n\nfunction test_exits()\nend\n",
            )
        val element = psiFile.findElementAt(psiFile.text.indexOf("test_exits")) ?: throw AssertionError("no element")
        val context =
            com.intellij.execution.actions
                .ConfigurationContext(element)
        val configFromContext =
            LuaTestRunConfigurationProducer().createConfigurationFromContext(context)
                ?: throw AssertionError("Expected config")
        val config = configFromContext.configuration as LuaTestRunConfiguration

        assertEquals(LuaTestFramework.LUNITY, config.testFramework)
        assertEquals("FILE", config.testTargetType)
        assertEquals(psiFile.virtualFile.path, config.testTarget)
    }

    /** A file with no test in it still gets no test configuration. */
    fun testProducerIgnoresFileWithoutTests() {
        val psiFile = myFixture.configureByText("helpers.lua", "local function track() end\nreturn track\n")
        val context =
            com.intellij.execution.actions
                .ConfigurationContext(psiFile)
        assertNull(LuaTestRunConfigurationProducer().createConfigurationFromContext(context))
    }

    /** BUG-129: a configuration made from context keeps the interpreter set on the template. */

    /** BUG-129: `on_exit(` contains `it(`, which must not make a Lunity file look like busted. */
    fun testProducerDetectsLunityDespiteItSubstring() {
        val psiFile = myFixture.configureByText("exits.lua", "function test_role_on_exit()\nend\n")
        val context =
            com.intellij.execution.actions
                .ConfigurationContext(psiFile)
        val configFromContext =
            LuaTestRunConfigurationProducer().createConfigurationFromContext(context)
                ?: throw AssertionError("Expected config")
        val config = configFromContext.configuration as LuaTestRunConfiguration
        assertEquals(LuaTestFramework.LUNITY, config.testFramework)
    }

    fun testProducerKeepsTemplateInterpreter() {
        val factory = LuaTestRunConfigurationType.getInstance().configurationFactories[0]
        val template =
            com.intellij.execution.RunManager
                .getInstance(project)
                .getConfigurationTemplate(factory)
                .configuration as LuaTestRunConfiguration
        val saved = template.options.interpreter
        template.options.interpreter = "/opt/runner/scenario"
        bindProjectRuntime("/opt/lua/bin/lua5.4")
        try {
            val psiFile = myFixture.configureByText("test_math.lua", "function test_addition()\nend\n")
            val context =
                com.intellij.execution.actions
                    .ConfigurationContext(psiFile)
            val configFromContext =
                LuaTestRunConfigurationProducer().createConfigurationFromContext(context)
                    ?: throw AssertionError("Expected config")
            val config = configFromContext.configuration as LuaTestRunConfiguration
            assertEquals("/opt/runner/scenario", config.options.interpreter)
        } finally {
            template.options.interpreter = saved
            LuaToolchainRegistry.getInstance().loadState(LuaToolchainAppState())
            LuaToolchainProjectSettings.getInstance(project).loadState(LuaToolchainProjectState())
        }
    }

    /** Binds a project-default runtime, which the producer must not copy over the template's interpreter. */
    private fun bindProjectRuntime(path: String) {
        val tool =
            LuaRegisteredTool(
                id = "bug-129-runtime",
                kindId = "lua",
                path = path,
                version = "5.4.0",
                luaVersion = "5.4",
                runtime = LuaRuntimeInfo("Lua", "5.4.0", LuaLanguageLevel.LUA54, LuaPlatform.STANDARD, "Lua 5.4.0"),
                origin = Origin.MANUAL,
                environmentId = null,
                health =
                    LuaToolHealth(
                        fileExists = true,
                        executable = true,
                        probeOk = true,
                        probedAtMtime = 1L,
                        reason = null,
                    ),
            )
        LuaToolchainRegistry.getInstance().registerProvisioned(tool)
        LuaToolchainProjectSettings.getInstance(project).setBinding("lua", tool.id)
    }

    fun testValidationFailsWhenTargetEmpty() {
        val targetProject = project
        val type = LuaTestRunConfigurationType.getInstance()
        val factory = type.configurationFactories[0]
        val config = factory.createTemplateConfiguration(targetProject) as LuaTestRunConfiguration

        config.options.interpreter = "/usr/bin/lua5.4"
        config.testTarget = "" // Empty target

        try {
            config.checkConfiguration()
            fail("Expected RuntimeConfigurationException")
        } catch (e: Exception) {
            // Expected
        }
    }
}
