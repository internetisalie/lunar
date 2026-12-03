package net.internetisalie.lunar.run

import net.internetisalie.lunar.toolchain.model.LuaRegisteredTool
import net.internetisalie.lunar.toolchain.model.Origin
import net.internetisalie.lunar.toolchain.provision.LuaHostPlatform
import net.internetisalie.lunar.toolchain.provision.LuaSocketInstall
import java.nio.file.Path

/**
 * The debug preloader (`lua/debug.lua`) exits with [MARKER] on stderr when `require "socket"`
 * fails (BUG-538). This turns that line into a user-facing explanation.
 */
object LuaDebugSocketGuidance {
    const val MARKER = "debugging needs luasocket"
    const val INSTALL_COMMAND = "luarocks install luasocket"

    /**
     * The env root of [luarocks] when Lunar provisioned it (its binary is `<root>/bin/luarocks`),
     * else null: only a managed environment is safe to install into on the user's behalf.
     */
    fun managedRoot(luarocks: LuaRegisteredTool?): Path? {
        if (luarocks?.origin != Origin.PROVISIONED) return null
        return Path.of(luarocks.path).parent?.parent
    }

    /** The install argv for a managed [luarocks], targeting its own tree, or null for any other. */
    fun installArgv(
        luarocks: LuaRegisteredTool?,
        platform: LuaHostPlatform,
    ): List<String>? = managedRoot(luarocks)?.let { LuaSocketInstall.installArgv(it, platform) }

    fun matches(outputText: String): Boolean = outputText.contains(MARKER)

    fun message(canInstall: Boolean): String =
        if (canInstall) {
            "Debugging needs luasocket in this Lua environment. Install it into the active environment now?"
        } else {
            "Debugging needs luasocket in this Lua environment. Install it with `$INSTALL_COMMAND`."
        }
}
