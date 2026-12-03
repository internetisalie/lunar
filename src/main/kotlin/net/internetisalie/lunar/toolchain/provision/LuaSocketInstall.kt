package net.internetisalie.lunar.toolchain.provision

import com.intellij.execution.configurations.GeneralCommandLine
import com.intellij.openapi.progress.ProgressIndicator
import net.internetisalie.lunar.toolchain.provision.feed.LuaFeedRock
import java.io.File
import java.nio.file.Path
import kotlin.io.path.exists

/**
 * Installs luasocket into a provisioned environment through that environment's own `luarocks`
 * (BUG-538): the MobDebug debugger cannot load without it, so an environment Lunar creates must
 * be debuggable as created. Best-effort by design: a failure is reported, never thrown, so the
 * provisioning that already succeeded stays successful.
 *
 * Runs only on the provisioning task's background thread (blocking subprocess).
 */
class LuaSocketInstall(
    private val installer: LuaRockInstaller = ExecServiceRockInstaller(),
) {
    /** Installs luasocket under [rootDir]; returns a failure description, or null on success or when there is no luarocks. */
    fun installInto(
        rootDir: Path,
        platform: LuaHostPlatform,
        indicator: ProgressIndicator,
    ): String? {
        val argv = installArgv(rootDir, platform)
        if (!Path.of(argv.first()).exists()) return null
        val cmd = GeneralCommandLine(argv).withWorkDirectory(File(rootDir.toString()))
        if (platform.os == LuaOs.WINDOWS) {
            cmd.withEnvironment(mapOf("LUAROCKS_CONFIG" to "$rootDir/luarocks-config.lua"))
        }
        val result =
            runCatching { installer.run(cmd, indicator) }.getOrElse { error ->
                return error.message ?: error.javaClass.simpleName
            }
        if (result.isSuccess) return null
        return LuaRocksInstallStrategy.classify(result, LUASOCKET).message
    }

    companion object {
        /** `luarocks install luasocket` aimed at the environment under [rootDir] (`--tree` on Windows). */
        fun installArgv(
            rootDir: Path,
            platform: LuaHostPlatform,
        ): List<String> = LuaRocksInstallStrategy.buildArgv(rootDir, LUASOCKET, platform)

        const val ROCK_NAME = "luasocket"
        private val LUASOCKET = LuaFeedRock(ROCK_NAME, null, ROCK_NAME, true)
    }
}
