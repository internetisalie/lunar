package net.internetisalie.lunar.lang.psi.types.link

/**
 * What a snapshot asks the linker (design §2, §3.5 Watches): a file's export, a global, a class or a
 * declaration path. Files are identified by index id, so a key holds no `VirtualFile`.
 */
sealed class LuaExportKey {
    data class Module(
        val fileId: Int,
    ) : LuaExportKey()

    data class Global(
        val name: String,
    ) : LuaExportKey()

    data class Class(
        val name: String,
    ) : LuaExportKey()

    data class Declaration(
        val fileId: Int,
        val path: String,
    ) : LuaExportKey()
}
