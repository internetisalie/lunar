package net.internetisalie.lunar.run

import com.intellij.openapi.application.ApplicationManager
import com.intellij.openapi.vfs.LocalFileSystem
import net.internetisalie.lunar.BaseDocumentTest
import java.io.File
import java.nio.file.Files
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** DEBUG-05 design §9: wire paths from frames and pause lines resolve to real local files. */
class TestLuaFrameResolver : BaseDocumentTest() {
    private lateinit var scratch: File

    @BeforeTest
    fun createScratch() {
        scratch = Files.createTempDirectory("lunar-debug05").toFile().canonicalFile
    }

    @AfterTest
    fun deleteScratch() {
        scratch.deleteRecursively()
    }

    /** TC-05-08a: a relative wire path is joined to the remote root, then mapped to the local root. */
    @Test
    fun testRelativeWirePathResolvesUnderLocalRoot_TC_05_08a() {
        treeWith("ide/sub/a.lua")
        val resolver = LuaFrameResolver(LuaPathMapper("${scratch.path}/ide", "/srv/app"))

        assertEquals("${scratch.path}/ide/sub/a.lua", resolver.resolve("sub/a.lua")?.path)
    }

    /** TC-05-08b: an absolute wire path under the remote root maps to the local root. */
    @Test
    fun testAbsoluteRemotePathResolvesUnderLocalRoot_TC_05_08b() {
        treeWith("ide/sub/a.lua")
        val resolver = LuaFrameResolver(LuaPathMapper("${scratch.path}/ide", "/srv/app"))

        assertEquals("${scratch.path}/ide/sub/a.lua", resolver.resolve("/srv/app/sub/a.lua")?.path)
    }

    /** TC-05-08c (BUG-463): a step pause's relative path resolves; the fixture must be nested, not at `/`. */
    @Test
    fun testPausePositionResolvesRelativePath_TC_05_08c() {
        treeWith("ide/sub/a.lua")
        val mapper = LuaPathMapper.identity(File("${scratch.path}/ide"))

        val position = assertNotNull(LuaPosition("sub/a.lua", 2).localPosition(mapper))

        assertEquals("${scratch.path}/ide/sub/a.lua", position.file.path)
        assertEquals(1, position.line)
    }

    /** TC-05-09a: a `...`-truncated `short_src` (field 7) is not what the frame resolves from. */
    @Test
    fun testTruncatedShortSrcFrameResolves_TC_05_09a() {
        treeWith("proj/src/module/target.lua")
        val shortSrc = "...ted_project_directory_name/src/module/target.lua"

        val stack = stackOf("""{ nil, "src/module/target.lua", 0, 5, "main", "", "$shortSrc" }""", "proj")

        val frame = stack.entries.first().frame
        assertEquals("target.lua", frame.virtualFile?.name)
    }

    /** TC-05-09b: a C frame never reaches the VFS, even when a file named `=[C]` exists. */
    @Test
    fun testCFrameIsNeverResolved_TC_05_09b() {
        treeWith("proj/=[C]")

        val stack = stackOf("""{ nil, "=[C]", -1, -1, "C", "", "[C]" }""", "proj")

        val frame = stack.entries.last().frame
        assertNull(frame.virtualFile)
        assertEquals("=[C]", frame.file)
    }

    /** DEBUG-05-08, golua traffic 2026-12-19: field 7 is relative to `BASEDIR`, like field 2. */
    @Test
    fun testGoluaRelativeFrameResolvesAgainstBaseDir_DEBUG_05_08() {
        treeWith("proj/lunardbg/init.lua")

        val stack = stackOf("""{"shout","lunardbg/init.lua",6,9,"Lua","","lunardbg/init.lua"}""", "proj")

        val frame = stack.entries.first().frame
        assertEquals("${scratch.path}/proj/lunardbg/init.lua", frame.virtualFile?.path)
        assertEquals(9, frame.line)
    }

    /** DEBUG-05-08, golua traffic 2026-12-19: `202 Paused lunardbg/init.lua 9` gets a current-line position. */
    @Test
    fun testGoluaPausedLineResolvesAgainstBaseDir_DEBUG_05_08() {
        treeWith("proj/lunardbg/init.lua")
        val data = "202 Paused lunardbg/init.lua 9".removePrefix(DebuggerStatus.PausedBreakpoint.message).trim()
        val matcher = LuaDebugConnection.breakpointDataPattern.matcher(data)
        assertTrue(matcher.matches())
        val pause = LuaPosition(matcher.group(1), matcher.group(2).toInt())

        val position = assertNotNull(pause.localPosition(LuaPathMapper.identity(File("${scratch.path}/proj"))))

        assertEquals("${scratch.path}/proj/lunardbg/init.lua", position.file.path)
        assertEquals(8, position.line)
    }

    private fun treeWith(relative: String): File {
        val file = File(scratch, relative)
        file.parentFile.mkdirs()
        file.writeText("local a = 1\nlocal b = 2\n")
        val root =
            LocalFileSystem.getInstance().refreshAndFindFileByNioFile(scratch.toPath())
                ?: error("temp dir not found in VFS")
        root.refresh(false, true)
        return file
    }

    private fun stackOf(
        frame: String,
        root: String,
    ): LuaRemoteStack {
        val text = "do local _={{$frame,{},{}}};return _;end"
        val resolver = LuaFrameResolver.identity(File(scratch, root))
        return ApplicationManager.getApplication().runReadAction<LuaRemoteStack> {
            LuaRemoteStack.create(myFixture.project, text, resolver)
        }
    }
}
