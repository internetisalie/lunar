package net.internetisalie.lunar.type

import com.intellij.openapi.application.runReadAction
import com.intellij.openapi.vfs.VirtualFile
import com.intellij.psi.PsiFile
import com.intellij.psi.PsiFileFactory
import com.intellij.psi.PsiManager
import com.intellij.testFramework.fixtures.BasePlatformTestCase
import net.internetisalie.lunar.lang.LuaFileType
import net.internetisalie.lunar.lang.psi.types.LuaSnapshotRetention
import net.internetisalie.lunar.lang.psi.types.LuaTypes
import net.internetisalie.lunar.lang.psi.types.LuaTypesSnapshot
import java.lang.ref.WeakReference

/** BUG-105: a file's type snapshot outlives an ordinary GC while no source it read has changed. */
class LuaSnapshotRetentionTest : BasePlatformTestCase() {
    fun testASnapshotSurvivesAnOrdinaryGc_BUG105() {
        val file =
            myFixture
                .addFileToProject(
                    "held.lua",
                    "local M = {}\nfunction M.f() return 1 end\nreturn M\n",
                ).virtualFile
        val before = WeakReference(snapshotOf(file))

        collectGarbage()

        val survivor = before.get()
        assertNotNull("the snapshot must survive a GC that reclaims only weakly held objects", survivor)
        assertSame("a read after the GC must be served the same snapshot", survivor, snapshotOf(file))
    }

    fun testAtMostCapacityFilesAreHeldAndTheLeastRecentlyReadGoesFirst_BUG105() {
        val capacity = LuaSnapshotRetention.CAPACITY
        val files = (0..capacity).map { myFixture.addFileToProject("f$it.lua", "return $it\n").virtualFile }
        files.forEach { snapshotOf(it) }

        assertEquals(capacity, LuaSnapshotRetention.getInstance(project).retainedCount())
        val evicted = WeakReference(psiOf(files.first()))
        val kept = WeakReference(psiOf(files.last()))
        collectGarbage()

        assertNull("the least recently read file must no longer be held", evicted.get())
        assertNotNull("the most recently read file must still be held", kept.get())
    }

    fun testAFileWithNoPhysicalBackingIsNotHeld_BUG105() {
        val retention = LuaSnapshotRetention.getInstance(project)
        val heldBefore = retention.retainedCount()
        val transient: PsiFile =
            PsiFileFactory.getInstance(project).createFileFromText("transient.lua", LuaFileType, "return 1\n")
        runReadAction { LuaTypesSnapshot.forFile(transient) }

        assertEquals("a file with no VirtualFile of its own must not be held", heldBefore, retention.retainedCount())
    }

    private fun psiOf(file: VirtualFile): PsiFile =
        runReadAction {
            checkNotNull(PsiManager.getInstance(project).findFile(file))
        }

    private fun snapshotOf(file: VirtualFile): LuaTypes = runReadAction { LuaTypesSnapshot.forFile(psiOf(file)) }

    /** Ordinary collections only: soft references survive them while the heap has room. */
    private fun collectGarbage() {
        repeat(GC_ROUNDS) {
            System.gc()
            Thread.sleep(GC_PAUSE_MS)
        }
    }

    private companion object {
        const val GC_ROUNDS = 3
        const val GC_PAUSE_MS = 100L
    }
}
