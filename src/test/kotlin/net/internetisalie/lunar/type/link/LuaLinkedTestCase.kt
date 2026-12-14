package net.internetisalie.lunar.type.link

import com.intellij.openapi.util.registry.Registry
import net.internetisalie.lunar.lang.psi.types.LuaTypeEngineSwitch
import net.internetisalie.lunar.lang.psi.types.link.LuaLinkService

/**
 * TYPE-25-05's switch-on tests: the switch set on for the test, and [linked], the project's service, which the
 * doors and snapshots read, reset first ([service] is a separate instance).
 */
abstract class LuaLinkedTestCase : LuaRelinkTestCase() {
    protected lateinit var linked: LuaLinkService

    override fun setUp() {
        super.setUp()
        linked = LuaLinkService.getInstance(project)
        linked.resetForTest()
        Registry.get(LuaTypeEngineSwitch.KEY).setValue(true, testRootDisposable)
    }
}
