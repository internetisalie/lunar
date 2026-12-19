package net.internetisalie.lunar.run

import com.intellij.openapi.vfs.LocalFileSystem
import com.intellij.openapi.vfs.VirtualFile
import java.io.File

/**
 * Resolves a stack frame's wire path to a local file through a [LuaPathMapper], memoising hits and
 * misses. Lives exactly as long as one [LuaRemoteStack], i.e. one suspend. Frames resolve lazily,
 * from whichever thread builds the frame list, so [resolve] is synchronized.
 */
class LuaFrameResolver(
    private val mapper: LuaPathMapper,
) {
    private val cache: MutableMap<String, VirtualFile?> = mutableMapOf()

    @Synchronized
    fun resolve(wireFile: String): VirtualFile? {
        if (wireFile.isBlank() || wireFile.startsWith("=") || wireFile == C_CHUNK) return null
        if (cache.containsKey(wireFile)) return cache[wireFile]
        val localPath = mapper.toLocalPath(wireFile)
        val resolved = LocalFileSystem.getInstance().findFileByPath(localPath)
        cache[wireFile] = resolved
        return resolved
    }

    companion object {
        private const val C_CHUNK = "[C]"

        fun identity(workingDirectory: File?): LuaFrameResolver =
            LuaFrameResolver(LuaPathMapper.identity(workingDirectory))
    }
}
