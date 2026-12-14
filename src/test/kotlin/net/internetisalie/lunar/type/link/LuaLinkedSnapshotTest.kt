package net.internetisalie.lunar.type.link

import com.intellij.openapi.util.registry.Registry
import com.intellij.openapi.vfs.VirtualFile
import net.internetisalie.lunar.lang.psi.types.LuaPrimitiveType
import net.internetisalie.lunar.lang.psi.types.LuaSnapshotBuildMeter
import net.internetisalie.lunar.lang.psi.types.LuaTypeEngineSwitch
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
}
