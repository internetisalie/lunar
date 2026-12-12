package net.internetisalie.lunar.lang.psi.types.link

import com.intellij.openapi.project.Project
import com.intellij.openapi.vfs.VirtualFile
import com.intellij.psi.search.GlobalSearchScope
import com.intellij.util.indexing.FileBasedIndex
import net.internetisalie.lunar.lang.indexing.LuaSummaryIndex
import org.jetbrains.annotations.TestOnly

/** Reads of the summary index (design §3.4). Each call runs in the caller's read action. */
internal object LuaSummaries {
    /** A test seam (TYPE-25-04 Phase 3): a file whose URL it accepts has no summary. Null outside tests. */
    @TestOnly
    @Volatile
    internal var hiddenForTest: ((String) -> Boolean)? = null

    /** The committed document's summary, or null when the file has none (not a Lua file, or its walk failed). */
    fun of(
        file: VirtualFile,
        project: Project,
    ): LuaFileSummary? {
        if (hiddenForTest?.invoke(file.url) == true) return null
        return (entriesOf(file, project)[LuaSummaryKeys.SUMMARY] as? LuaSummaryEntry.Summary)?.summary
    }

    /** The files whose summary declares [key], or carries the patch filed under it, sorted by URL. */
    fun owners(
        key: String,
        project: Project,
    ): List<VirtualFile> =
        FileBasedIndex
            .getInstance()
            .getContainingFiles(
                LuaSummaryIndex.NAME,
                key,
                GlobalSearchScope.allScope(project),
            ).sortedBy {
                it.url
            }

    /** Every key [file] is indexed under, `#` included. */
    fun keysOf(
        file: VirtualFile,
        project: Project,
    ): Set<String> = entriesOf(file, project).keys

    private fun entriesOf(
        file: VirtualFile,
        project: Project,
    ): Map<String, LuaSummaryEntry> = FileBasedIndex.getInstance().getFileData(LuaSummaryIndex.NAME, file, project)
}
