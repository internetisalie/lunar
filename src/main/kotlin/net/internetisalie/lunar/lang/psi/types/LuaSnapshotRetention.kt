package net.internetisalie.lunar.lang.psi.types

import com.intellij.openapi.components.service
import com.intellij.openapi.project.Project
import com.intellij.psi.PsiFile
import java.lang.ref.SoftReference

/**
 * Keeps the files whose type snapshots were read most recently softly reachable (BUG-105).
 *
 * A snapshot is a `CachedValue` on its `PsiFile`, and the platform holds a file's view provider
 * weakly, so a file that no editor holds is collected at the next GC and its snapshot goes with it,
 * although no source it read has changed. A snapshot is keyed by the file's own PSI elements, so
 * keeping the snapshot means keeping the file.
 *
 * The references are soft, so the collector still reclaims them before memory runs out, and at most
 * [CAPACITY] files are held, least recently read first out: a retained file costs about 1.6 MB of
 * heap with its snapshot (BUG-105 §5).
 */
class LuaSnapshotRetention {
    private val retained = RecentFiles()

    /** Records a read of [psiFile]'s snapshot; a file with no `VirtualFile` of its own is not held. */
    fun retain(psiFile: PsiFile) {
        if (!psiFile.isPhysical) return
        val url = psiFile.virtualFile?.url ?: return
        synchronized(retained) {
            if (retained[url]?.get() !== psiFile) retained[url] = SoftReference(psiFile)
        }
    }

    /** The number of retained files the collector has not reclaimed. */
    fun retainedCount(): Int = synchronized(retained) { retained.values.count { it.get() != null } }

    /** Access-ordered, so a read moves a file to the back and the eldest is the least recently read. */
    private class RecentFiles : LinkedHashMap<String, SoftReference<PsiFile>>(CAPACITY, LOAD_FACTOR, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, SoftReference<PsiFile>>): Boolean =
            size > CAPACITY
    }

    companion object {
        const val CAPACITY = 256
        private const val LOAD_FACTOR = 0.75f

        fun getInstance(project: Project): LuaSnapshotRetention = project.service()
    }
}
