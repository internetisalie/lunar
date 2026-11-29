package net.internetisalie.lunar.lang.psi.types

import com.intellij.openapi.project.Project
import com.intellij.openapi.vfs.VirtualFile
import com.intellij.openapi.vfs.VirtualFileWithId
import com.intellij.psi.search.GlobalSearchScope
import com.intellij.psi.stubs.StubIndex
import com.intellij.psi.stubs.StubIndexKey
import com.intellij.util.indexing.FileBasedIndex
import com.intellij.util.indexing.ID
import net.internetisalie.lunar.lang.indexing.LuaAliasIndex
import net.internetisalie.lunar.lang.indexing.LuaCatsTypeNameIndex
import net.internetisalie.lunar.lang.indexing.LuaClassNameIndex
import net.internetisalie.lunar.lang.indexing.LuaGlobalAssignmentIndex
import net.internetisalie.lunar.lang.indexing.LuaGlobalDeclarationIndex
import net.internetisalie.lunar.lang.indexing.LuaMemberFieldIndex
import net.internetisalie.lunar.lang.indexing.LuaReceiverMemberIndex

/** MAINT-69 design §2.1 — the search scope an index lookup ran in. */
enum class LuaLookupScope { ALL, PROJECT }

/** MAINT-69 design §2.1 — the indexes a snapshot build queries for another file's declarations. */
enum class LuaLookupIndex {
    GLOBAL_ASSIGNMENT,
    CATS_TYPE_NAME,
    MEMBER_FIELD,
    RECEIVER_MEMBER,
    GLOBAL_DECLARATION,
    CLASS_NAME,
    ALIAS,
}

/** One index query: which index, which scope, which key. */
data class LuaLookupKey(
    val index: LuaLookupIndex,
    val scope: LuaLookupScope,
    val key: String,
)

/**
 * The files that answered a [LuaLookupKey]: their ids, sorted, and their URLs, index for index:
 * `urls[i]` is the file whose id is `fileIds[i]` (MAINT-67 design §3.5). The ids are compared
 * exactly, not hashed, so two different answers never compare equal (BUG-125).
 */
data class LuaLookupAnswer(
    val fileIds: List<Int>,
    val urls: List<String>,
)

/** A lookup a build made, with the answering file ids it saw. */
data class LuaIndexLookup(
    val key: LuaLookupKey,
    val fileIds: List<Int>,
)

/**
 * MAINT-69 design §3.1 — answers a [LuaLookupKey] with the set of files that hold the key.
 *
 * Only which files answer is recorded: what an answering file says is covered by its URL,
 * which the recorder adds to the frame as a source (design §3.2). Runs in a read action; in dumb
 * mode the index queries throw `IndexNotReadyException`, which the callers handle.
 */
object LuaIndexLookups {
    fun answer(
        targetProject: Project,
        lookupKey: LuaLookupKey,
    ): LuaLookupAnswer {
        val scope = searchScopeOf(targetProject, lookupKey.scope)
        return when (lookupKey.index) {
            LuaLookupIndex.GLOBAL_ASSIGNMENT -> containingFiles(LuaGlobalAssignmentIndex.KEY, lookupKey.key, scope)
            LuaLookupIndex.CATS_TYPE_NAME -> containingFiles(LuaCatsTypeNameIndex.KEY, lookupKey.key, scope)
            LuaLookupIndex.MEMBER_FIELD -> containingFiles(LuaMemberFieldIndex.KEY, lookupKey.key, scope)
            LuaLookupIndex.RECEIVER_MEMBER -> containingFiles(LuaReceiverMemberIndex.KEY, lookupKey.key, scope)
            LuaLookupIndex.GLOBAL_DECLARATION -> stubFiles(LuaGlobalDeclarationIndex.KEY, lookupKey, targetProject)
            LuaLookupIndex.CLASS_NAME -> stubFiles(LuaClassNameIndex.KEY, lookupKey, targetProject)
            LuaLookupIndex.ALIAS -> stubFiles(LuaAliasIndex.KEY, lookupKey, targetProject)
        }
    }

    private fun searchScopeOf(
        targetProject: Project,
        scope: LuaLookupScope,
    ): GlobalSearchScope =
        when (scope) {
            LuaLookupScope.ALL -> GlobalSearchScope.allScope(targetProject)
            LuaLookupScope.PROJECT -> GlobalSearchScope.projectScope(targetProject)
        }

    private fun <V> containingFiles(
        id: ID<String, V>,
        key: String,
        scope: GlobalSearchScope,
    ): LuaLookupAnswer = answerOf(FileBasedIndex.getInstance().getContainingFiles(id, key, scope).iterator())

    private fun stubFiles(
        indexKey: StubIndexKey<String, *>,
        lookupKey: LuaLookupKey,
        targetProject: Project,
    ): LuaLookupAnswer {
        val scope = searchScopeOf(targetProject, lookupKey.scope)
        val files = StubIndex.getInstance().getContainingFilesIterator(indexKey, lookupKey.key, targetProject, scope)
        return answerOf(files)
    }

    private fun answerOf(files: Iterator<VirtualFile>): LuaLookupAnswer {
        val answering = mutableListOf<VirtualFile>()
        files.forEach { answering.add(it) }
        val pairs = answering.map { fileIdOf(it) to it.url }.sortedBy { it.first }
        return LuaLookupAnswer(pairs.map { it.first }, pairs.map { it.second })
    }

    private fun fileIdOf(file: VirtualFile): Int = (file as? VirtualFileWithId)?.id ?: file.url.hashCode()
}
