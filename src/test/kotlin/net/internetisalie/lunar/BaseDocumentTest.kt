package net.internetisalie.lunar

import com.intellij.codeInsight.template.impl.TemplateManagerImpl
import com.intellij.psi.PsiFile
import com.intellij.testFramework.LightProjectDescriptor
import com.intellij.testFramework.fixtures.CodeInsightTestFixture
import com.intellij.testFramework.fixtures.IdeaTestFixtureFactory
import com.intellij.testFramework.fixtures.impl.LightTempDirTestFixtureImpl
import net.internetisalie.lunar.lang.LuaFileType
import net.internetisalie.lunar.settings.LuaProjectSettings
import org.junit.jupiter.api.TestInfo
import kotlin.test.AfterTest
import kotlin.test.BeforeTest

/**
 * Base class for Lua document-based tests with standard fixture setup.
 *
 * Provides:
 * - Fresh [CodeInsightTestFixture] for each test
 * - PSI tree access via [configureByText]
 * - Template testing support
 *
 * **Does NOT force stub index rebuild** to keep tests fast.
 * If your tests require indexed content (type resolution, documentation lookups),
 * extend [IndexedDocumentTest] instead.
 */
open class BaseDocumentTest {
    lateinit var myFixture: CodeInsightTestFixture
    lateinit var myProjectDescriptor: LightProjectDescriptor
    protected val luaFileType = LuaFileType
    protected val luaExtension = "lua"
    protected val luaFileName = "test.lua"

    @BeforeTest
    open fun before(testInfo: TestInfo) {
        myProjectDescriptor = SHARED_DESCRIPTOR

        val factory = IdeaTestFixtureFactory.getFixtureFactory()

        val lightFixtureBuilder =
            factory.createLightFixtureBuilder(
                myProjectDescriptor,
                testInfo.displayName,
            )

        myFixture =
            factory.createCodeInsightFixture(
                lightFixtureBuilder.getFixture(),
                LightTempDirTestFixtureImpl(false),
            )
        myFixture.setUp()
        TemplateManagerImpl.setTemplateTesting(myFixture.testRootDisposable)
    }

    @AfterTest
    fun after() {
        resetSharedProjectState()
        myFixture.tearDown()
    }

    /**
     * The light project is reused across tests, so project-level settings written by one test (source path,
     * language level, target) would otherwise leak into the next. Resets [LuaProjectSettings] only.
     */
    private fun resetSharedProjectState() {
        LuaProjectSettings.getInstance(myFixture.project).loadState(LuaProjectSettings.State())
    }

    fun configureByText(text: String): PsiFile = myFixture.configureByText(luaFileName, text)

    private companion object {
        // LightProjectDescriptor has no equals(): a new instance per test makes the platform open a fresh
        // light project for every test (LightPlatformTestCase.doSetup). One shared instance reuses it.
        val SHARED_DESCRIPTOR = LightProjectDescriptor()
    }
}
