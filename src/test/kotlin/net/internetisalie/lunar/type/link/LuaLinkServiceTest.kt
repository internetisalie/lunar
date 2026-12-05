package net.internetisalie.lunar.type.link

import com.intellij.openapi.application.runReadAction
import com.intellij.openapi.progress.EmptyProgressIndicator
import com.intellij.openapi.progress.ProcessCanceledException
import com.intellij.openapi.progress.ProgressManager
import com.intellij.psi.PsiFile
import com.intellij.testFramework.DumbModeTestUtils
import com.intellij.testFramework.fixtures.BasePlatformTestCase
import com.intellij.util.indexing.FileBasedIndex
import net.internetisalie.lunar.lang.psi.types.link.LuaLinkAtom
import net.internetisalie.lunar.lang.psi.types.link.LuaLinkMeter
import net.internetisalie.lunar.lang.psi.types.link.LuaLinkService
import net.internetisalie.lunar.lang.psi.types.link.LuaLinkValue

/** TYPE-25-02 phase 3: [LuaLinkService]'s no-answer gates, its meter and its cancellation (design §3.8). */
class LuaLinkServiceTest : BasePlatformTestCase() {
    private val service: LuaLinkService get() = LuaLinkService.getInstance(project)

    override fun tearDown() {
        try {
            LuaLinkMeter.sink = null
        } finally {
            super.tearDown()
        }
    }

    private fun add(
        path: String,
        text: String,
    ): PsiFile = myFixture.addFileToProject(path, text)

    private fun idOf(file: PsiFile): List<Int> = listOf(FileBasedIndex.getFileId(file.virtualFile))

    fun testNoSummaryOrPathIsNoAnswer() {
        val text = add("n.txt", "x")
        val m = add("m.lua", "local a = 1\n")

        runReadAction {
            assertNull(service.export(text.virtualFile))
            assertNull(service.declaration(m.virtualFile, "local:zz#0"))
            assertEquals(LuaLinkValue.of(LuaLinkAtom.Prim("number")), service.declaration(m.virtualFile, "local:a#0"))
        }
    }

    fun testOwnerlessClassIsNoAnswer() {
        add("m.lua", "---@class Here\nlocal Here = {}\n")

        runReadAction {
            assertNull(service.linkedClass("Nope"))
            assertEquals(emptyList<String>(), requireNotNull(service.linkedClass("Here")).members.keys.toList())
        }
    }

    fun testDumbModeIsNoAnswer() {
        val m = add("m.lua", "return 1\n")

        DumbModeTestUtils.runInDumbModeSynchronously(project) {
            runReadAction { assertNull(service.export(m.virtualFile)) }
        }
        runReadAction { assertNotNull(service.export(m.virtualFile)) }
    }

    fun testMeterAndCancellation() {
        val c = add("c.lua", "local d = require(\"d\"); local n = d.name\n")
        val d = add("d.lua", "local function helper() return 1 end; return { name = \"s\" }\n")
        val recorded = mutableListOf<List<Int>>()
        LuaLinkMeter.sink = { recorded += it.toList() }

        runReadAction { service.export(c.virtualFile) }

        assertTrue(recorded.toString(), recorded.indexOf(idOf(d)) in 0 until recorded.indexOf(idOf(c)))
        recorded.clear()
        val indicator = EmptyProgressIndicator()
        LuaLinkMeter.sink = { ids ->
            recorded += ids.toList()
            if (ids.toList() == idOf(d)) indicator.cancel()
        }
        assertThrows(ProcessCanceledException::class.java) {
            ProgressManager.getInstance().runProcess({ runReadAction { service.export(c.virtualFile) } }, indicator)
        }
        assertTrue(recorded.toString(), idOf(d) in recorded)
        assertFalse(recorded.toString(), idOf(c) in recorded)
    }
}
