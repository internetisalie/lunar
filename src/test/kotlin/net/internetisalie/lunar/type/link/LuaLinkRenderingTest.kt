package net.internetisalie.lunar.type.link

import com.intellij.openapi.vfs.VirtualFile
import net.internetisalie.lunar.lang.psi.types.link.LuaExportKey

/** TYPE-25-05 Phase 2: a function's implicit `self` and generic names are in the digest rendering (design §3.5). */
class LuaLinkRenderingTest : LuaRelinkTestCase() {
    private fun bumpedAt(file: VirtualFile): Long =
        requireNotNull(service.watches()[LuaExportKey.Module(idOf(file))]).bumpedAt

    private fun boundedIdentity(bound: String): Array<String> =
        arrayOf(
            "local M = {}",
            "---@generic T : $bound",
            "---@param x T",
            "---@return T",
            "function M.id(x) return x end",
            "return M",
        )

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

    /** BUG-151: a generic's bound is in the rendering, so changing only the bound moves the digest. */
    fun testGenericBoundEditMovesTheRendering() {
        val m = add("m.lua", *boundedIdentity("number"))
        val before = exportOf(m)
        assertTrue(before, "G[T:{number}]" in before)

        refreshEdit(m, lua(*boundedIdentity("string")))

        val after = exportOf(m)
        assertTrue(after, "G[T:{string}]" in after)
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

    /** TYPE-25-06 S-1: an optional parameter renders as `name?:`, so adding or removing `?` moves the digest. */
    fun testOptionalParamMovesTheRendering() {
        val f = add("f.lua", "---@param t? table", "function f(t) end")
        val optional = globalOf("f")
        refreshEdit(f, lua("---@param t table", "function f(t) end"))
        val required = globalOf("f")
        assertTrue(optional, "t?:" in optional)
        assertFalse(optional == required)
    }

    /** TYPE-25-06 S-2: a declared field renders as `!name=`, so declaring a written field moves the digest. */
    fun testDeclaredFieldMovesTheRendering() {
        val c = add("c.lua", "---@class C", "---@field n number", "local C = {}", "return C")
        val declared = exportOf(c)
        refreshEdit(c, lua("---@class C", "local C = {}", "C.n = 1", "return C"))
        val written = exportOf(c)
        assertTrue(declared, "!n=" in declared)
        assertFalse(written, declared == written)
    }

    /** TYPE-25-06 S-3: a `---@param`-tagged function's flags hold `P`, so removing the last tag moves the digest. */
    fun testParamTaggedFunctionMovesTheRendering() {
        val f = add("f.lua", "---@param s string", "function f(s) end")
        val tagged = globalOf("f")
        refreshEdit(f, lua("function f(s) end"))
        val untagged = globalOf("f")
        assertTrue(tagged, Regex("F[0-9]+S?P\\(").containsMatchIn(tagged))
        assertFalse(untagged, tagged == untagged)
    }
}
