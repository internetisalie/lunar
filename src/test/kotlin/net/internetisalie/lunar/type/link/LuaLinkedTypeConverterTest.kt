package net.internetisalie.lunar.type.link

import com.intellij.openapi.application.runReadAction
import com.intellij.openapi.vfs.VirtualFile
import com.intellij.psi.PsiElement
import com.intellij.psi.util.PsiTreeUtil
import com.intellij.testFramework.DumbModeTestUtils
import net.internetisalie.lunar.lang.psi.LuaFuncDecl
import net.internetisalie.lunar.lang.psi.LuaFuncNameProperty
import net.internetisalie.lunar.lang.psi.types.LuaAliasType
import net.internetisalie.lunar.lang.psi.types.LuaArrayType
import net.internetisalie.lunar.lang.psi.types.LuaClassType
import net.internetisalie.lunar.lang.psi.types.LuaFunctionType
import net.internetisalie.lunar.lang.psi.types.LuaGenericType
import net.internetisalie.lunar.lang.psi.types.LuaLinkedTypes
import net.internetisalie.lunar.lang.psi.types.LuaParameterizedType
import net.internetisalie.lunar.lang.psi.types.LuaPrimitiveType
import net.internetisalie.lunar.lang.psi.types.LuaTableLiteralType
import net.internetisalie.lunar.lang.psi.types.LuaType
import net.internetisalie.lunar.lang.psi.types.LuaTypeMember
import net.internetisalie.lunar.lang.psi.types.LuaTypeReference
import net.internetisalie.lunar.lang.psi.types.LuaTypeSourceRecorder
import net.internetisalie.lunar.lang.psi.types.LuaUnionType
import net.internetisalie.lunar.lang.psi.types.link.LuaExportKey
import net.internetisalie.lunar.lang.psi.types.link.LuaLinkAtom
import net.internetisalie.lunar.lang.psi.types.link.LuaLinkValue
import net.internetisalie.lunar.lang.psi.types.link.LuaLinkedTypeConverter

/** TYPE-25-05 Phase 2: design §3.7's Conversion, through the doors with the switch on. */
class LuaLinkedTypeConverterTest : LuaLinkedTestCase() {
    private var ctx: PsiElement? = null

    /** Adds a file; the first one added is the doors' context. */
    private fun file(
        path: String,
        vararg lines: String,
    ): VirtualFile {
        val added = add(path, *lines)
        if (ctx == null) ctx = requireNotNull(psiManager.findFile(added))
        return added
    }

    private fun context(): PsiElement = requireNotNull(ctx)

    private fun module(name: String): LuaType = runReadAction { LuaLinkedTypes.moduleType(name, context()) }

    private fun classType(name: String): LuaType? = runReadAction { LuaLinkedTypes.classType(name, context()) }

    private fun member(
        type: LuaType,
        name: String,
    ): LuaTypeMember = requireNotNull(runReadAction { type.resolveMember(name) }) { "no member $name in $type" }

    private fun convert(value: LuaLinkValue): LuaType =
        runReadAction { LuaLinkedTypeConverter(linked.publishedReader(), context()).toLuaType(value) }

    private fun bumpedAt(key: LuaExportKey): Long = requireNotNull(linked.watchOf(key)).bumpedAt

    private fun names(types: Collection<LuaType>): List<String> = types.map { it.name }

    fun testStringExport() {
        file("p.lua", "return \"s\"")
        assertSame(LuaPrimitiveType.STRING, module("p"))
    }

    fun testTableExportMembers() {
        file("t.lua", "return { a = \"s\", f = function(x) return x end }")
        val export = module("t")
        assertInstanceOf(export, LuaTableLiteralType::class.java)
        assertSame(LuaPrimitiveType.STRING, member(export, "a").type)
        val f = member(export, "f").type as LuaFunctionType
        assertEquals(listOf("x"), f.params.map { it.name })
    }

    fun testArrayExport() {
        file("r.lua", "return { \"a\", \"b\" }")
        val export = module("r") as LuaArrayType
        assertSame(LuaPrimitiveType.STRING, export.elementType)
    }

    fun testBaseMembersMerged() {
        file(
            "o.lua",
            "local M = { hit = 1 }",
            "local o = setmetatable({ own = \"s\" }, { __index = M })",
            "return o",
        )
        val export = module("o")
        assertInstanceOf(export, LuaTableLiteralType::class.java)
        assertSame(LuaPrimitiveType.STRING, member(export, "own").type)
        assertSame(LuaPrimitiveType.NUMBER, member(export, "hit").type)
    }

    fun testNamedTableIsClass() {
        file("k.lua", "---@class K", "local K = {}", "K.v = 1", "return K")
        val export = module("k") as LuaClassType
        assertEquals("K", export.name)
        val base = export.superTypes.single() as LuaTypeReference
        assertEquals("K", base.name)
        member(export, "v")
    }

    fun testSeveralNamesUnion() {
        file(
            "x.lua",
            "---@class A",
            "local A = {}",
            "---@class B",
            "local B = {}",
            "local base = A",
            "if math.random() > 0.5 then base = B end",
            "return base:extend()",
        )
        val export = module("x") as LuaUnionType
        assertTrue(export.types.all { it is LuaClassType })
        assertEquals(listOf("A", "B"), names(export.types))
    }

    fun testClassArgsParameterized() {
        file("b.lua", "---@class Box<T>", "---@field value T", "local Box = {}", "return Box")
        file("u.lua", "---@type Box<string>", "local x", "return x")
        val export = module("u") as LuaParameterizedType
        assertEquals("Box", (export.baseType as LuaTypeReference).name)
        assertEquals(listOf("string"), names(export.arguments))
        assertEquals("string", member(export, "value").type.name)
        val box = requireNotNull(classType("Box")) as LuaClassType
        assertEquals("T", (requireNotNull(box.localMembers["value"]).type as LuaGenericType).name)
    }

    fun testAliasTarget() {
        file("a.lua", "---@alias Id string")
        val alias = classType("Id") as LuaAliasType
        assertEquals("Id", alias.name)
        assertSame(LuaPrimitiveType.STRING, alias.targetType)
    }

    fun testAliasAddedToOwner() {
        val x = file("x.lua", "---@class K", "local K = {}", "return K")
        classType("K")
        val w = bumpedAt(LuaExportKey.Class("K"))

        refreshEdit(x, lua("---@alias K string", "", "---@class K", "local K = {}", "return K"))
        runReadAction { linked.refresh() }

        assertTrue(bumpedAt(LuaExportKey.Class("K")) > w)
        assertInstanceOf(classType("K"), LuaAliasType::class.java)
    }

    fun testShapeInClassWatch() {
        val s = file("s.lua", "---@class S : P", "local S = {}")
        file("p.lua", "---@class P", "local P = {}")
        file("q.lua", "---@class Q", "local Q = {}")
        val type = requireNotNull(classType("S")) as LuaClassType
        assertEquals(listOf("P"), names(type.superTypes))
        classType("Q")
        val w = bumpedAt(LuaExportKey.Class("S"))

        refreshEdit(s, lua("---@class S : Q", "local S = {}"))
        runReadAction { linked.refresh() }

        assertTrue(bumpedAt(LuaExportKey.Class("S")) > w)
    }

    fun testGenericFunction() {
        file(
            "g.lua",
            "---@generic T",
            "---@param x T",
            "---@return T",
            "local function id(x) return x end",
            "return { id = id }",
        )
        val id = member(module("g"), "id").type as LuaFunctionType
        val param = id.params.single().type as LuaGenericType
        val returned = id.returnType as LuaGenericType
        assertEquals("T" to false, param.name to param.capture)
        assertEquals("T" to false, returned.name to returned.capture)
        assertEquals(listOf("T"), names(id.typeParameters))
    }

    fun testCaptureParameter() {
        file(
            "c.lua",
            "---@generic T",
            "---@param name `T`",
            "---@return T",
            "local function make(name) end",
            "return { make = make }",
        )
        val make = member(module("c"), "make").type as LuaFunctionType
        val param = make.params.single().type as LuaGenericType
        assertEquals("T" to true, param.name to param.capture)
    }

    fun testMethodTemplate() {
        file(
            "t.lua",
            "---@class T",
            "local T = {}",
            "---@generic V",
            "---@param v V",
            "---@return V",
            "function T:keep(v) return v end",
            "return T",
        )
        val type = requireNotNull(classType("T")) as LuaClassType
        val keep = requireNotNull(type.genericMethod("keep"))
        assertEquals(listOf("V"), names(keep.typeParameters))
    }

    /** BUG-155: a function that declares and infers no return is `unknown`; a `fun()` that declares none is `void`. */
    fun testReturnSlots() {
        file(
            "f.lua",
            "local function none() end",
            "local function inferred() return \"s\" end",
            "---@return number",
            "local function declared() return \"s\" end",
            "---@type fun()",
            "local signature",
            "return { none = none, inferred = inferred, declared = declared, signature = signature }",
        )
        val export = module("f")
        val returns =
            listOf(
                "none",
                "inferred",
                "declared",
                "signature",
            ).map { (member(export, it).type as LuaFunctionType).returnType }
        val expected =
            listOf(LuaPrimitiveType.UNKNOWN, LuaPrimitiveType.STRING, LuaPrimitiveType.NUMBER, LuaPrimitiveType.VOID)
        assertEquals(expected, returns)
    }

    fun testCyclicTable() {
        file("c.lua", "local t = {}", "t.self = t", "return t")
        val export = module("c")
        assertSame(export, member(export, "self").type)
    }

    /** BUG-150: a value's method member is anchored on its name inside `LuaFuncName`, as the recursive engine's is. */
    fun testFunctionMemberSource() {
        file("m.lua", "local M = {}", "function M.run() end", "M.n = 1", "return M")
        val export = module("m")
        val source = member(export, "run").sourceElement
        assertInstanceOf(source, LuaFuncNameProperty::class.java)
        val decl = runReadAction { PsiTreeUtil.getParentOfType(source, LuaFuncDecl::class.java) }
        assertTrue(runReadAction { requireNotNull(decl).text }.startsWith("function M.run()"))
        assertNull(member(export, "n").sourceElement)
    }

    fun testDumbDoorRecordsNothing() {
        file("g.lua", "g = 1")
        DumbModeTestUtils.runInDumbModeSynchronously(project) {
            val (answer, frame) =
                runReadAction { LuaTypeSourceRecorder.recording { LuaLinkedTypes.globalType("g", context()) } }
            assertNull(answer)
            assertEquals(emptySet<LuaExportKey>(), frame.linkKeys.toSet())
        }
    }

    fun testAtomsDistinctTypes() {
        file("e.lua", "return 1")
        val type = convert(LuaLinkValue.of(listOf(LuaLinkAtom.Prim("number"), LuaLinkAtom.Prim("string"))))
        assertEquals(listOf(LuaPrimitiveType.NUMBER, LuaPrimitiveType.STRING), (type as LuaUnionType).types.toList())
    }

    fun testAtomsSameTypeDeduped() {
        file("e.lua", "return 1")
        val type = convert(LuaLinkValue.of(listOf(LuaLinkAtom.Unknown("a"), LuaLinkAtom.Unknown("b"))))
        assertSame(LuaPrimitiveType.UNKNOWN, type)
    }

    fun testBareClassAtomIsReference() {
        file("e.lua", "return 1")
        file("k.lua", "---@class K", "local K = {}")
        val type = convert(LuaLinkValue.of(LuaLinkAtom.Class("K", emptyList())))
        assertEquals("K", (type as LuaTypeReference).name)
    }

    fun testUnknownAtom() {
        file("e.lua", "return 1")
        assertSame(LuaPrimitiveType.UNKNOWN, convert(LuaLinkValue.of(LuaLinkAtom.Unknown("x"))))
    }

    fun testUnionTermKeepsGeneric() {
        file(
            "o.lua",
            "---@generic T",
            "---@param x T|nil",
            "---@return T",
            "local function opt(x) return x end",
            "return { opt = opt }",
        )
        val opt = member(module("o"), "opt").type as LuaFunctionType
        val param = opt.params.single().type as LuaUnionType
        val generic = param.types.filterIsInstance<LuaGenericType>().single()
        assertEquals("T", generic.name)
        assertTrue(param.types.contains(LuaPrimitiveType.NIL))
    }
}
