package net.internetisalie.lunar.type.link

import com.intellij.openapi.vfs.VirtualFile
import net.internetisalie.lunar.lang.psi.types.link.LuaExportKey

/** TYPE-25-05 Phase 2: a function's implicit `self` and generic names are in the digest rendering (design §3.5). */
class LuaLinkRenderingTest : LuaRelinkTestCase() {
    private fun bumpedAt(file: VirtualFile): Long =
        requireNotNull(service.watches()[LuaExportKey.Module(idOf(file))]).bumpedAt

    fun testSelfEditBumpsWatch() {
        val m = add("m.lua", "local M = {}", "function M:run(a) end", "return M")
        assertEquals("{T0{run={F1S(a:,)->I[]};}B[]}", exportOf(m))
        val w = bumpedAt(m)

        val generation = refreshEdit(m, lua("local M = {}", "function M.run(a) end", "return M"))

        assertEquals("{T0{run={F1(a:,)->I[]};}B[]}", exportOf(m))
        assertEquals(generation, bumpedAt(m))
        assertTrue("bumpedAt ${bumpedAt(m)} > $w", bumpedAt(m) > w)
    }

    fun testGenericRenameBumpsWatch() {
        val m =
            add(
                "m.lua",
                "local M = {}",
                "---@generic T",
                "---@param x T",
                "---@return T",
                "function M.id(x) return x end",
                "return M",
            )
        exportOf(m)
        val w = bumpedAt(m)

        val renamed =
            lua(
                "local M = {}",
                "---@generic U",
                "---@param x U",
                "---@return U",
                "function M.id(x) return x end",
                "return M",
            )
        val generation = refreshEdit(m, renamed)

        assertEquals(generation, bumpedAt(m))
        assertTrue("bumpedAt ${bumpedAt(m)} > $w", bumpedAt(m) > w)
        val rendered = exportOf(m)
        assertTrue(rendered, "G[U]" in rendered)
    }

    /** BUG-142: adding `...` to a function's parameters changes its rendering and bumps the watch. */
    fun testAddedVarargBumpsWatch() {
        val m = add("m.lua", "local M = {}", "function M.run(a) end", "return M")
        assertEquals("{T0{run={F1(a:,)->I[]};}B[]}", exportOf(m))
        val w = bumpedAt(m)

        val generation = refreshEdit(m, lua("local M = {}", "function M.run(a, ...) end", "return M"))

        assertEquals("{T0{run={F1(a:,...:,)->I[]};}B[]}", exportOf(m))
        assertEquals(generation, bumpedAt(m))
        assertTrue("bumpedAt ${bumpedAt(m)} > $w", bumpedAt(m) > w)
    }
}
