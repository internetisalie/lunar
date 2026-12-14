package net.internetisalie.lunar.type.link

import com.intellij.openapi.application.runReadAction
import com.intellij.openapi.util.registry.Registry
import com.intellij.openapi.vfs.VirtualFile
import com.intellij.psi.PsiElement
import com.intellij.util.concurrency.AppExecutorUtil
import net.internetisalie.lunar.lang.psi.types.ErrorSeverity
import net.internetisalie.lunar.lang.psi.types.LuaClassType
import net.internetisalie.lunar.lang.psi.types.LuaFunctionType
import net.internetisalie.lunar.lang.psi.types.LuaGraphType
import net.internetisalie.lunar.lang.psi.types.LuaPrimitiveType
import net.internetisalie.lunar.lang.psi.types.LuaType
import net.internetisalie.lunar.lang.psi.types.LuaTypeEngineSwitch
import net.internetisalie.lunar.lang.psi.types.LuaTypeManager
import net.internetisalie.lunar.lang.psi.types.LuaTypeReference
import net.internetisalie.lunar.lang.psi.types.LuaTypeSourceRecorder
import net.internetisalie.lunar.lang.psi.types.link.LuaExportKey
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Future
import java.util.concurrent.TimeUnit

/** TYPE-25-05 Phase 3: the linked doors of `LuaTypeManagerImpl`, with the switch on. */
class LuaLinkedDoorsTest : LuaLinkedTestCase() {
    private var ctx: PsiElement? = null

    /** Adds a file; the first one added is the doors' context. */
    private fun file(
        path: String,
        vararg lines: String,
    ): VirtualFile {
        val added = add(path, *lines)
        if (ctx == null) ctx = psiOf(added)
        return added
    }

    private fun context(): PsiElement = requireNotNull(ctx)

    private fun manager(): LuaTypeManager = LuaTypeManager.getInstance(project)

    private fun resolveType(name: String): LuaType? = runReadAction { manager().resolveType(name, context()) }

    private fun classOf(name: String): LuaClassType =
        requireNotNull(resolveType(name)) { "no class $name" } as LuaClassType

    private fun cyclicPair() {
        file("a.lua", "---@class A : B", "---@field a integer", "local A = {}")
        file("b.lua", "---@class B : A", "---@field b integer", "local B = {}")
    }

    private fun memberNames(type: LuaClassType): Set<String> = runReadAction { type.getMembers().keys }

    private fun baseNames(type: LuaClassType): List<String> = type.superTypes.map { it.name }

    /** Design §3.7, Cycle cut: members are the linker's flattened answer; only `B → A` leaves `superTypes`. */
    private fun assertCutPair(
        t: LuaClassType,
        u: LuaClassType,
    ) {
        assertEquals(setOf("a", "b"), memberNames(t))
        assertNull(runReadAction { t.resolveMember("zz") })
        assertFalse(runReadAction { t.isAssignableTo(LuaPrimitiveType.STRING) })
        assertEquals(listOf("B"), baseNames(t))
        assertEquals(emptyList<String>(), baseNames(u))
        assertEquals(setOf("a", "b"), memberNames(u))
        assertTrue(runReadAction { t.isAssignableTo(u) })
        assertFalse(runReadAction { u.isAssignableTo(t) })
    }

    fun testCyclicHierarchyTerminates() {
        cyclicPair()
        val t = classOf("A")
        val u = classOf("B")
        assertCutPair(t, u)
        linked.resetForTest()
        val u2 = classOf("B")
        val t2 = classOf("A")
        assertCutPair(t2, u2)
    }

    fun testConcurrentCycleResolution() {
        cyclicPair()
        val pool = AppExecutorUtil.getAppExecutorService()
        repeat(ROUNDS) { round ->
            linked.resetForTest()
            val latch = CountDownLatch(1)
            val a = pool.submit<String> { awaitShape(latch, "A") }
            val b = pool.submit<String> { awaitShape(latch, "B") }
            latch.countDown()
            assertEquals("round $round, A", "[a, b] bases=[B]", settled(a))
            assertEquals("round $round, B", "[a, b] bases=[]", settled(b))
        }
    }

    /** [name]'s member names and base names, read once [latch] releases both threads together. */
    private fun awaitShape(
        latch: CountDownLatch,
        name: String,
    ): String {
        latch.await()
        return runReadAction {
            val type = classOf(name)
            "${type.getMembers().keys.sorted()} bases=${baseNames(type)}"
        }
    }

    private fun settled(future: Future<String>): String = future.get(TIMEOUT_SECONDS, TimeUnit.SECONDS)

    private fun builderFiles() {
        file("lib.lua", "local _ = 0", "---@class Builder", "Builder = {}", "function Builder:m() return self end")
    }

    fun testSameInstanceWithinState() {
        builderFiles()
        runReadAction {
            assertSame(manager().resolveGlobal("Builder", context()), manager().resolveGlobal("Builder", context()))
            assertSame(manager().resolveType("Builder", context()), manager().resolveType("Builder", context()))
        }
    }

    fun testSelfReturningGlobalTerminates() {
        builderFiles()
        val use = file("use.lua", "local b = Builder", "local r = b:m():m()")
        val global = requireNotNull(runReadAction { manager().resolveGlobal("Builder", context()) })
        assertNotNull(runReadAction { LuaGraphType.materialize(global, context()) })
        assertEquals("Builder", localType(read(use), use, "r").name)
    }

    fun testEditedClassReconverted() {
        val k = file("k.lua", "---@class K", "local K = {}", "K.a = 1", "return K")
        val t1 = requireNotNull(resolveType("K"))
        refreshEdit(k, textOf(k) + "K.b = 2\n")
        val t2 = requireNotNull(resolveType("K"))
        assertNotSame(t1, t2)
        assertSame(LuaPrimitiveType.NUMBER, requireNotNull(runReadAction { t2.resolveMember("b") }).type)
    }

    fun testMemoizedReferenceReplaysKey() {
        file("s.lua", "---@class S : P", "local S = {}")
        file("p.lua", "---@class P", "local P = {}")
        val ref = runReadAction { classOf("S").superTypes.single() as LuaTypeReference }
        runReadAction { ref.resolved }
        val (_, frame) = runReadAction { LuaTypeSourceRecorder.recording { ref.resolved } }
        assertTrue("linkKeys=${frame.linkKeys}", LuaExportKey.Class("P") in frame.linkKeys)
    }

    fun testDeclaredSignatureParity() {
        file(
            "lib.lua",
            "---@class L",
            "local L = {}",
            "---@param a number",
            "---@param b number",
            "function L.f(a, b) end",
            "return L",
        )
        val use = file("use.lua", "local L = require(\"lib\")", "L.f(1)", "L.f(\"x\", 2)", "L.f(1, 2, 3)")
        Registry.get(LuaTypeEngineSwitch.KEY).setValue(false, testRootDisposable)
        assertFalse(LuaTypeEngineSwitch.isLinked())
        val f0 = memberFunction("L", "f")
        Registry.get(LuaTypeEngineSwitch.KEY).setValue(true, testRootDisposable)
        val f1 = memberFunction("L", "f")
        assertTrue(f0.declaredSignature)
        assertTrue(f1.declaredSignature)
        assertEquals(signature(f0), signature(f1))
        assertEquals(listOf("a:number", "b:number"), signature(f1))
        val errors = runReadAction { read(use).getErrors().map { "${it.severity}:${it.message}" } }
        assertTrue(
            errors.toString(),
            errors.any { it.startsWith("${ErrorSeverity.ERROR}:string is not assignable to number") },
        )
        assertTrue(errors.toString(), errors.any { it.startsWith("${ErrorSeverity.WARNING}:Too few arguments") })
        assertTrue(errors.toString(), errors.any { it.startsWith("${ErrorSeverity.WARNING}:Too many arguments") })
    }

    private fun memberFunction(
        className: String,
        member: String,
    ): LuaFunctionType =
        runReadAction {
            requireNotNull(resolveType(className)?.resolveMember(member)).type as LuaFunctionType
        }

    private fun signature(function: LuaFunctionType): List<String> =
        function.params.map { "${it.name}:${it.type.name}" }

    private companion object {
        const val ROUNDS = 50
        const val TIMEOUT_SECONDS = 10L
    }
}
