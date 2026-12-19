package net.internetisalie.lunar.type.link

import com.intellij.openapi.application.runReadAction
import com.intellij.openapi.util.registry.Registry
import com.intellij.openapi.vfs.VirtualFile
import com.intellij.psi.util.PsiTreeUtil
import net.internetisalie.lunar.lang.psi.LuaNameRef
import net.internetisalie.lunar.lang.psi.types.LuaPrimitiveType
import net.internetisalie.lunar.lang.psi.types.LuaSnapshotBuildMeter
import net.internetisalie.lunar.lang.psi.types.LuaTypeEngineSwitch
import net.internetisalie.lunar.lang.psi.types.LuaTypeSourceRecorder
import net.internetisalie.lunar.lang.psi.types.LuaTypes
import java.util.Collections

/** TYPE-25-05 Phase 3, DR-16: a linked snapshot's dependencies (requirements cases 11 to 14, Gap 2.4). */
class LuaLinkedSnapshotTest : LuaLinkedTestCase() {
    private val records = Collections.synchronizedList(mutableListOf<LuaSnapshotBuildMeter.BuildRecord>())

    override fun tearDown() {
        try {
            LuaSnapshotBuildMeter.sink = null
        } catch (failure: Throwable) {
            addSuppressedException(failure)
        } finally {
            super.tearDown()
        }
    }

    private fun collect() {
        records.clear()
        LuaSnapshotBuildMeter.sink = { records += it }
    }

    private fun recorded(): List<Pair<String, Int>> = records.map { it.path.substringAfterLast('/') to it.depth }

    /** Case 5's files: `c.lua` reads `d.lua`'s export through `require`. */
    private fun caseFive(): Pair<VirtualFile, VirtualFile> {
        val c = add("c.lua", "local d = require(\"d\")", "local n = d.name")
        val d = add("d.lua", "local function helper() return 1 end", "return { name = \"s\" }")
        return c to d
    }

    private fun setLinked(value: Boolean) = Registry.get(LuaTypeEngineSwitch.KEY).setValue(value, testRootDisposable)

    fun testNoNestedBuild() {
        val (c, _) = caseFive()
        collect()
        val types = read(c)
        assertEquals(listOf("c.lua" to 0), recorded())
        assertSame(LuaPrimitiveType.STRING, localType(types, c, "n"))
    }

    fun testBodyEditKeepsSnapshot() {
        val (c, d) = caseFive()
        val first = read(c)
        refreshEdit(d, textOf(d).replace("helper() return 1", "helper() local _ = 0; return 1"))
        assertSame(first, read(c))
    }

    fun testExportEditRebuilds() {
        val (c, d) = caseFive()
        val first = read(c)
        refreshEdit(d, textOf(d).replace("name = \"s\"", "name = 1"))
        val second = read(c)
        assertNotSame(first, second)
        assertSame(LuaPrimitiveType.NUMBER, localType(second, c, "n"))
    }

    fun testFlipRebuilds() {
        val (c, _) = caseFive()
        setLinked(false)
        val first = read(c)
        setLinked(true)
        val second = read(c)
        assertNotSame(first, second)
        assertSame(LuaPrimitiveType.STRING, localType(second, c, "n"))
    }

    fun testFlipDuringBuild() {
        val (c, _) = caseFive()
        var flipped = false
        LuaSnapshotBuildMeter.sink = {
            if (!flipped) {
                flipped = true
                setLinked(false)
                LuaTypeEngineSwitch.isLinked()
            }
        }
        val first = read(c)
        collect()
        val second = read(c)
        assertNotSame(first, second)
        assertTrue(recorded().toString(), "d.lua" to 1 in recorded())
    }

    fun testClassChangeAfterBuild() {
        add("k.lua", "---@class K", "local K = {}", "return K")
        val x = add("x.lua", "---@class K", "local X = {}", "X.w = true")
        val r = add("r.lua", "local k = require(\"k\")", "local z = k.z")
        val first = read(r)
        assertSame(LuaPrimitiveType.UNKNOWN, localType(first, r, "z"))
        refreshEdit(x, textOf(x) + "X.z = 1\n")
        val second = read(r)
        assertNotSame(first, second)
        assertSame(LuaPrimitiveType.NUMBER, localType(second, r, "z"))
    }

    /** The last name `name` in [file], typed by [snapshot]. */
    private fun nameType(
        snapshot: LuaTypes,
        file: VirtualFile,
        name: String,
    ): String =
        runReadAction {
            val ref = PsiTreeUtil.findChildrenOfType(psiOf(file), LuaNameRef::class.java).last { it.text == name }
            snapshot.getValueType(ref).displayName()
        }

    private fun lookupsOf(snapshot: LuaTypes): Int =
        checkNotNull(LuaTypeSourceRecorder.snapshotFrames[snapshot]).lookups.size

    /** Gap 2.13 (BUG-147 TC11): a callee resolved by name, not by the graph, follows the edit that changes it. */
    fun testACalleeResolvedByNameFollowsItsDeclaringFile() {
        val od =
            add("od.lua", "---@param cb fun(x: string)", "function O69.f(cb) end", "function O69.f(cb) return 1 end")
        val ob = add("ob.lua", "O69.f(function(x) print(x) end)")
        val first = read(ob)
        assertEquals("undefined", nameType(first, ob, "x"))
        assertTrue("the fallback records its lookups", lookupsOf(first) > 0)
        refreshEdit(od, textOf(od).replace("function O69.f(cb) return 1 end\n", ""))
        val second = read(ob)
        assertNotSame(first, second)
        assertEquals("string", nameType(second, ob, "x"))
    }

    /**
     * Gap 2.13's cost: a callback's callee is always looked up by name during the build, but no file declares the
     * name `d.f`, so a body edit to the callee's file keeps the snapshot as before.
     */
    fun testABodyEditToARequiredCalleeKeepsTheCallbackReader() {
        val cd = add("cd.lua", "local M = {}", "---@param cb fun(x: string)", "function M.f(cb) end", "return M")
        val cb = add("cb.lua", "local d = require(\"cd\")", "d.f(function(x) print(x) end)")
        val first = read(cb)
        assertEquals("string", nameType(first, cb, "x"))
        refreshEdit(cd, textOf(cd).replace("function M.f(cb) end", "function M.f(cb) local _ = 0 end"))
        assertSame(first, read(cb))
    }
}
