package net.internetisalie.lunar.type.link

import com.intellij.psi.util.PsiTreeUtil
import com.intellij.testFramework.fixtures.BasePlatformTestCase
import net.internetisalie.lunar.lang.psi.types.link.LuaRawSummary
import net.internetisalie.lunar.lang.psi.types.link.LuaSummaryTypeReader
import net.internetisalie.lunar.lang.psi.types.link.LuaSummaryTypeScope
import net.internetisalie.lunar.luacats.lang.psi.LuaCatsType

/** TYPE-25-01 phase 2: LuaCATS type PSI to symbolic types (design §3.2, I8 and I9). */
class LuaSummaryTypeReaderTest : BasePlatformTestCase() {
    fun testReaderForms() {
        val file =
            myFixture.configureByText(
                "types.lua",
                "---@type string|Box<T>[]|(fun(x: T): T)|{ k: integer }\nlocal v\n",
            )
        val type = PsiTreeUtil.findChildOfType(file, LuaCatsType::class.java)
        val raw = LuaRawSummary()

        val read = LuaSummaryTypeReader.read(requireNotNull(type), LuaSummaryTypeScope(mapOf("T" to "f0"), null, raw))

        assertEquals("Union([Prim(\"string\"), TableRef(0), FunctionRef(0), TableRef(1)])", LuaSymRender.render(read))
        assertEquals("[ClassRef(\"Box\", [Generic(\"T\")])]", LuaSymRender.list(raw.tables[0].index))
        val function = raw.functions[0]
        assertEquals(listOf("x"), function.params.map { it.name })
        assertEquals("Generic(\"T\")", LuaSymRender.render(requireNotNull(function.params.single().type)))
        assertEquals("[Generic(\"T\")]", LuaSymRender.list(requireNotNull(function.declaredReturns)))
        assertTrue(function.declaredSignature)
        assertEquals("[Prim(\"integer\")]", LuaSymRender.list(raw.tables[1].fields.getValue("k")))
    }
}
