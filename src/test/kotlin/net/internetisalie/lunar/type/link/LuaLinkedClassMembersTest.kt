package net.internetisalie.lunar.type.link

import com.intellij.openapi.application.runReadAction
import com.intellij.openapi.vfs.VirtualFile
import net.internetisalie.lunar.lang.psi.types.LuaClassType
import net.internetisalie.lunar.lang.psi.types.LuaFunctionType
import net.internetisalie.lunar.lang.psi.types.LuaLinkedTypes
import net.internetisalie.lunar.lang.psi.types.link.LuaExportKey

/** BUG-152, BUG-162, BUG-163: a linked class's members as the recursive engine's class door reads them. */
class LuaLinkedClassMembersTest : LuaLinkedTestCase() {
    private fun classOf(
        name: String,
        context: VirtualFile,
    ): LuaClassType = requireNotNull(runReadAction { LuaLinkedTypes.classType(name, psiOf(context)) } as? LuaClassType)

    private fun returnOf(
        type: LuaClassType,
        member: String,
    ): String? = runReadAction { (type.resolveMember(member)?.type as? LuaFunctionType)?.returnType?.name }

    /** BUG-162: the method's `self.v` write comes first in source order, so it wins over the later `P.v`. */
    fun testFirstWriteWinsAcrossReceiverAndSelfWrites() {
        val p = add("p.lua", "---@class P", "local P = {}", "function P:m() self.v = \"s\" end", "P.v = 1")
        val v = runReadAction { classOf("P", p).resolveMember("v")?.type?.name }
        assertEquals("string", v)
    }

    /** BUG-152: a bare `@class` above the file's first statement names the table the file assigns to that global. */
    fun testABareClassOnTheFirstGlobalAssignmentHasItsMembers() {
        val wx =
            add(
                "wx.lua",
                "---@meta",
                "",
                "---@class wx",
                "wx = {}",
                "",
                "---@type number",
                "wx.wxID_ANY = nil",
                "",
                "---@return boolean",
                "function wx.wxFileExists() end",
            )
        val type = classOf("wx", wx)
        assertEquals(listOf("wxFileExists", "wxID_ANY"), runReadAction { type.getMembers().keys.sorted() })
        assertEquals("number", runReadAction { type.resolveMember("wxID_ANY")?.type?.name })
    }

    private fun widgetFiles(): VirtualFile {
        val widget =
            add(
                "widget.lua",
                "---@class Widget",
                "local w = {}",
                "",
                "---@return number",
                "function w.shared() end",
            )
        add("widget-extra.lua", "---@return string", "function Widget.shared() end", "function Widget.extra() end")
        return widget
    }

    /** BUG-163: `function Widget.shared` in a file with no `@class Widget` outranks the declaring local's `w.shared`. */
    fun testAFunctionOnTheClassNameOutranksTheDeclaringLocal() {
        val type = classOf("Widget", widgetFiles())
        assertEquals("string", returnOf(type, "shared"))
    }

    /** BUG-163: a function declared only on the class name, in a file with no `@class`, is enumerated as a member. */
    fun testAFunctionOnlyOnTheClassNameIsAMember() {
        val type = classOf("Widget", widgetFiles())
        assertEquals(listOf("extra", "shared"), runReadAction { type.getMembers().keys.sorted() })
    }

    /**
     * BUG-163: a new `function Widget.later()` in a file that already patches `Widget` moves no owners, so only the
     * file's path-less `pg:Widget|` entry bumps the class's watch.
     */
    fun testANewFunctionInAnAlreadyPatchingFileBumpsTheClassWatch() {
        val extra = requireNotNull(widgetFiles().parent.findChild("widget-extra.lua"))
        val key = LuaExportKey.Class("Widget")
        assertFalse("later" in requireNotNull(runReadAction { service.linkedClass("Widget") }).members)
        val before = requireNotNull(service.watches()[key]).bumpedAt

        val generation = refreshEdit(extra, textOf(extra) + "function Widget.later() end\n")

        assertTrue("later" in requireNotNull(runReadAction { service.linkedClass("Widget") }).members)
        assertEquals(generation, requireNotNull(service.watches()[key]).bumpedAt)
        assertTrue(requireNotNull(service.watches()[key]).bumpedAt > before)
    }
}
