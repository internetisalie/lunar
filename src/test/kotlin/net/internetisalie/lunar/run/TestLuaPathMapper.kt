package net.internetisalie.lunar.run

import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** DEBUG-05 design §9: the pure IDE-path <-> wire-path translation of [LuaPathMapper]. */
class TestLuaPathMapper {
    private val differingRoots = LuaPathMapper("/ide/proj", "/srv/app")

    /** TC-05-03a: a sibling sharing the root's character prefix is not under the root. */
    @Test
    fun testSegmentBoundaryIsNotACharacterPrefix_TC_05_03a() {
        assertEquals("/ide/projekt/a.lua", differingRoots.toWire("/ide/projekt/a.lua"))
    }

    /** TC-05-03b: capability A — an identity mapper strips its root and sends it as `BASEDIR`. */
    @Test
    fun testIdentityMapperIsRootRelative_TC_05_03b() {
        val mapper = LuaPathMapper.identity(File("/ide/proj"))

        assertEquals("sub/a.lua", mapper.toWire("/ide/proj/sub/a.lua"))
        assertEquals("/ide/proj/", mapper.baseDirArgument())
        assertTrue(mapper.isIdentity())
    }

    /** TC-05-03d: a `/` root yields `BASEDIR /`, never `//`. */
    @Test
    fun testFilesystemRootIsNotDoubled_TC_05_03d() {
        val mapper = LuaPathMapper.identity(File("/"))

        assertEquals("/", mapper.baseDirArgument())
        assertEquals("/sub/a.lua", mapper.toLocalPath("sub/a.lua"))
        assertEquals("/home/u/a.lua", mapper.toWire("/home/u/a.lua"))
        assertTrue(mapper.isIdentity())
    }

    /** TC-05-07a: a local path under the local root is rewritten relative to the remote root. */
    @Test
    fun testLocalPathMapsAcrossDifferingRoots_TC_05_07a() {
        assertEquals("sub/a.lua", differingRoots.toWire("/ide/proj/sub/a.lua"))
    }

    /** TC-05-07b: a path outside the root goes out absolute, the only form mobdebug can bind. */
    @Test
    fun testPathOutsideRootStaysAbsolute_TC_05_07b() {
        assertEquals("/elsewhere/x.lua", differingRoots.toWire("/elsewhere/x.lua"))
    }
}
