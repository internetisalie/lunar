package net.internetisalie.lunar.lang.psi.types.link

import com.intellij.openapi.components.service
import com.intellij.openapi.project.DumbService
import com.intellij.openapi.project.Project
import com.intellij.openapi.vfs.VirtualFile
import com.intellij.util.concurrency.ThreadingAssertions

/**
 * The linker's queries (design §2, §3.8). Each runs in the caller's read action and links its whole
 * closure in a fresh [LuaLinkSession]; null is no answer: dumb mode, a file with no summary, a path its
 * summary does not hold, or a class with no owner. TYPE-25-04 adds published state and `refresh`.
 */
class LuaLinkService(
    private val project: Project,
) {
    fun export(file: VirtualFile): LuaLinkValue? = query { it.export(file) }

    fun global(name: String): LuaLinkValue? = query { it.global(name) }

    fun linkedClass(name: String): LuaLinkedClass? = query { it.linkedClass(name) }

    fun declaration(
        file: VirtualFile,
        path: String,
    ): LuaLinkValue? = query { it.declaration(file, path) }

    private fun <T> query(answer: (LuaLinkSession) -> T?): T? {
        ThreadingAssertions.assertReadAccess()
        if (DumbService.isDumb(project)) return null
        return answer(LuaLinkSession(project))
    }

    companion object {
        fun getInstance(project: Project): LuaLinkService = project.service()
    }
}
