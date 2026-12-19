package net.internetisalie.lunar.lang.insight.hint

import com.intellij.openapi.util.registry.Registry
import net.internetisalie.lunar.lang.psi.types.LuaTypeEngineSwitch
import net.internetisalie.lunar.lang.psi.types.link.LuaLinkService

/** BUG-155: a method's return hint under the linked engine, where its class member comes from the class door. */
class LuaLinkedReturnHintTest : LuaInlayHintsTestCase() {
    override fun setUp() {
        super.setUp()
        Registry.get(LuaTypeEngineSwitch.KEY).setValue(true, testRootDisposable)
        LuaLinkService.getInstance(project).resetForTest()
    }

    fun testAnEmptyMethodHasNoReturnHint() {
        doLuaTestProvider(
            "test.lua",
            """
            ---@class Handler
            local Handler = {}

            ---@param posX number
            ---@param posY number
            function Handler:move(posX, posY) end

            ---@type Handler | nil
            local obj
            if obj then
                obj:move(/*<# posX: #>*/10, /*<# posY: #>*/20)
            end
            """.trimIndent(),
            LuaTypeInlayHintProvider(),
        )
    }

    fun testAMethodThatReturnsAValueKeepsItsHint() {
        doLuaTestProvider(
            "test.lua",
            """
            ---@class Counter
            local Counter = {}

            function Counter:size()/*<# : number #>*/ return 1 end

            ---@type Counter
            local counter
            local n/*<# : number #>*/ = counter:size()
            """.trimIndent(),
            LuaTypeInlayHintProvider(),
        )
    }
}
