package net.internetisalie.lunar.run

import com.intellij.util.PathMappingSettings
import java.io.File

/**
 * The single translator between an IDE-local absolute path and the path mobdebug puts on the wire,
 * which is relative to [remoteRoot] (the `BASEDIR`) or absolute. Prefix arithmetic is delegated to
 * [PathMappingSettings.PathMapping], so segment boundaries and normalisation are the platform's.
 */
class LuaPathMapper(
    val localRoot: String?,
    val remoteRoot: String?,
) {
    private val mapping = PathMappingSettings.PathMapping(localRoot, remoteRoot)

    private val normalisedRemoteRoot: String =
        remoteRoot
            ?.takeIf { it.isNotBlank() }
            ?.let { PathMappingSettings.PathMapping(it, it).remoteRoot } ?: ""

    /** `PathMapping` keeps a `/` root slash-terminated, so joining needs the root without it. */
    private val remoteRootPrefix: String = normalisedRemoteRoot.removeSuffix("/")

    private val remoteRootMapping = PathMappingSettings.PathMapping(normalisedRemoteRoot, normalisedRemoteRoot)

    /** The `BASEDIR` argument: the remote root with exactly one trailing `/`, or null when unset. */
    fun baseDirArgument(): String? = if (normalisedRemoteRoot.isEmpty()) null else "$remoteRootPrefix/"

    /** An IDE-local absolute path to the path for `SETB`/`DELB`; a path outside the root stays absolute. */
    fun toWire(localPath: String): String {
        val remoteAbsolute = mapping.mapToRemote(localPath)
        if (normalisedRemoteRoot.isEmpty()) return remoteAbsolute
        if (!remoteRootMapping.canReplaceLocal(remoteAbsolute)) return remoteAbsolute
        return remoteAbsolute.removePrefix(normalisedRemoteRoot).removePrefix("/")
    }

    /** A wire path, relative to the remote root or absolute, to an IDE-local absolute path. */
    fun toLocalPath(wirePath: String): String {
        if (wirePath.isBlank()) return wirePath
        val remoteAbsolute = if (File(wirePath).isAbsolute) wirePath else joinRemote(wirePath)
        return mapping.mapToLocal(remoteAbsolute)
    }

    fun isIdentity(): Boolean = mapping.localRoot != null && mapping.localRoot == mapping.remoteRoot

    private fun joinRemote(wirePath: String): String =
        if (normalisedRemoteRoot.isEmpty()) wirePath else "$remoteRootPrefix/$wirePath"

    companion object {
        fun identity(workingDirectory: File?): LuaPathMapper =
            LuaPathMapper(workingDirectory?.path, workingDirectory?.path)
    }
}
