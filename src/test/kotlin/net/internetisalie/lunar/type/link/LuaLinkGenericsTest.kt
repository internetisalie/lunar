package net.internetisalie.lunar.type.link

import com.intellij.openapi.application.runReadAction
import com.intellij.openapi.progress.EmptyProgressIndicator
import com.intellij.openapi.progress.ProcessCanceledException
import com.intellij.openapi.progress.ProgressManager
import com.intellij.psi.PsiFile
import com.intellij.testFramework.fixtures.BasePlatformTestCase
import net.internetisalie.lunar.lang.psi.types.link.LuaLinkAtom
import net.internetisalie.lunar.lang.psi.types.link.LuaLinkRendering
import net.internetisalie.lunar.lang.psi.types.link.LuaLinkSession
import net.internetisalie.lunar.lang.psi.types.link.LuaLinkValue
import java.util.Timer
import java.util.TimerTask

/**
 * TYPE-25-03: R5, generic binding (implementation plan, TYPE-25-03 tests; requirements cases 8, 8b and 10b's
 * global cycle), through a fresh [LuaLinkSession] per query and compared by [LuaLinkRendering].
 */
class LuaLinkGenericsTest : BasePlatformTestCase() {
    private val wrap =
        arrayOf("---@generic T", "---@param x T", "---@return T[]", "function wrap(x) return { x } end")

    private fun add(
        path: String,
        vararg lines: String,
    ): PsiFile = myFixture.addFileToProject(path, lines.joinToString("\n", postfix = "\n"))

    private fun <T> inSession(block: (LuaLinkSession) -> T): T = runReadAction { block(LuaLinkSession(project)) }

    private fun LuaLinkSession.render(value: LuaLinkValue?): String =
        LuaLinkRendering.render(requireNotNull(value), reader)

    private fun LuaLinkSession.memberOf(
        value: LuaLinkValue?,
        name: String,
    ): String = render(reader.member(requireNotNull(value), name))

    /** The rendering of each named member of [file]'s export. */
    private fun members(
        file: PsiFile,
        vararg names: String,
    ): List<String> =
        inSession { session ->
            val export = session.export(file.virtualFile)
            names.map { session.memberOf(export, it) }
        }

    private fun exportOf(file: PsiFile): String = inSession { it.render(it.export(file.virtualFile)) }

    fun testCase8GenericCall() {
        add("g.lua", "---@generic T", "---@param x T", "---@return T", "function id(x) return x end")
        val h = add("h.lua", "return id(\"a\")")

        assertEquals("{string}", exportOf(h))
    }

    fun testCase8bReceiverAlignment() {
        add(
            "c.lua",
            "local C = {}",
            "---@generic T",
            "---@param x T",
            "---@return T",
            "function C:id(x) return x end",
            "---@generic T",
            "---@param x T",
            "---@return T",
            "function C.id2(self, x) return x end",
            "return C",
        )
        val h =
            add(
                "h.lua",
                "local C = require(\"c\")",
                "return { a = C:id(\"s\"), b = C.id(C, \"s\"), c = C:id2(\"s\"), d = C.id2(C, \"s\") }",
            )

        assertEquals(List(4) { "{string}" }, members(h, "a", "b", "c", "d"))
    }

    fun testCallMetamethodAlignment() {
        val c =
            add(
                "c.lua",
                "local mt = {}",
                "mt.__index = mt",
                "---@generic T",
                "---@param x T",
                "---@return T",
                "function mt:__call(x) return x end",
                "---@generic T",
                "---@param x T",
                "---@return T",
                "function mt.call2(self, x) return x end",
                "local c = {}",
                "setmetatable(c, mt)",
                "return { a = c(\"s\"), b = c:call2(\"s\"), c = c }",
            )

        assertEquals(listOf("{string}", "{string}"), members(c, "a", "b"))
    }

    fun testCapture() {
        add(
            "f.lua",
            "---@class Dog",
            "---@field bark number",
            "local Dog = {}",
            "---@generic T",
            "---@param name `T`",
            "---@return T",
            "function new(name) end",
            "---@generic T",
            "---@param name T",
            "---@return T",
            "function plain(name) end",
            "return Dog",
        )
        val h =
            add(
                "h.lua",
                "local n = \"Dog\"",
                "return { a = new(\"Dog\"), b = new(n), c = plain(\"Dog\"), d = new(\"Dog\").bark }",
            )

        assertEquals(
            listOf("{C:Dog}", "{}", "{string}", "{number}"),
            members(h, "a", "b", "c", "d"),
        )
    }

    fun testStructuralBindings() {
        add(
            "s.lua",
            "---@class Box<T>",
            "local Box = {}",
            "---@generic T",
            "---@param list T[]",
            "---@return T",
            "function first(list) end",
            "---@generic K, V",
            "---@param t table<K, V>",
            "---@return K",
            "---@return V",
            "function pick(t) end",
            "---@generic T",
            "---@param f fun(): T",
            "---@return T",
            "function run(f) end",
            "---@generic T",
            "---@param b Box<T>",
            "---@return T",
            "function unbox(b) end",
            "---@generic T",
            "---@param o { item: T }",
            "---@return T",
            "function item(o) end",
            "---@generic T",
            "---@param x T|nil",
            "---@return T",
            "function opt(x) end",
            "return Box",
        )
        val h =
            add(
                "h.lua",
                "local k, v = pick({ a = 1 })",
                "---@type Box<string>",
                "local b = nil",
                "return { first = first({ 1, 2 }), k = k, v = v, run = run(function() return \"s\" end),",
                "unbox = unbox(b), item = item({ item = true }), opt = opt(\"s\") }",
            )

        assertEquals(
            listOf("{number}", "{string}", "{number}", "{string}", "{C:string}", "{boolean}", "{string}"),
            members(h, "first", "k", "v", "run", "unbox", "item", "opt"),
        )
    }

    fun testGenericDepthBound() {
        add("wrap.lua", *wrap)
        val h =
            add(
                "h.lua",
                "return { d1 = wrap(1), d2 = wrap(wrap(1)), d3 = wrap(wrap(wrap(1))),",
                "d4 = wrap(wrap(wrap(wrap(1)))) }",
            )

        assertEquals(
            listOf(
                "{T0{}B[]I{number}}",
                "{T0{}B[]I{T1{}B[]I{T2{}B[]I{number}}}}",
                "{?generic-depth}",
            ),
            members(h, "d1", "d3", "d4"),
        )
    }

    fun testReturnThroughParameter() {
        add(
            "g.lua",
            "---@generic T",
            "---@param x T",
            "function id(x) return x end",
            "---@generic T",
            "---@param x T",
            "function box(x) return { x } end",
        )
        val h = add("h.lua", "return { a = id(\"a\"), b = box(\"a\") }")

        assertEquals(listOf("{string}", "{T0{}B[]I{string}}"), members(h, "a", "b"))
    }

    fun testRecursiveFunctionValue() {
        val h =
            add(
                "h.lua",
                "---@generic T",
                "---@param x T",
                "function loop(x) return loop({ x }) end",
                "return loop(1)",
            )

        assertEquals("{}", exportOf(h))
    }

    /** `A.w` and `B.w` of the global cycle `ga`/`gb`; [first] sorts before [second]. */
    private fun globalCycle(
        first: String,
        second: String,
        function: Array<String> = wrap,
        args: String = "B.name",
    ): List<String> {
        add("wrap.lua", *function)
        add("$first.lua", "A = { name = \"a\", w = ${call(args)} }")
        add("$second.lua", "B = { name = \"b\", w = ${call(args.replace("B", "A"))} }")
        return inSession { s -> listOf("A", "B").map { s.memberOf(s.global(it), "w") } }
    }

    private fun call(args: String): String = if (args.startsWith("1,")) "f($args)" else "wrap($args)"

    fun testEmptyBindingIsPending() {
        assertEquals(List(2) { "{T0{}B[]I{string}}" }, globalCycle("ga", "gb"))
    }

    fun testEmptyBindingIsPendingSwapped() {
        assertEquals(List(2) { "{T0{}B[]I{string}}" }, globalCycle("gb", "ga"))
    }

    fun testPendingOnlyForReturnedNames() {
        add("f.lua", "---@generic T, U", "---@param a T", "---@param b U", "---@return T[]", "function f(a, b) end")
        val h = add("h.lua", "local t = {}", "return { r = f(1, t.nope), e = t.nope }")

        assertEquals(listOf("{T0{}B[]I{number}}", "{}"), members(h, "r", "e"))
    }

    private fun unmentioned(
        first: String,
        second: String,
    ) {
        val two =
            arrayOf("---@generic T, U", "---@param a T", "---@param b U", "---@return T[]", "function f(a, b) end")
        globalCycle(first, second, two, "1, B.name")
        inSession { s ->
            listOf("A", "B").forEach { name ->
                val value = s.reader.member(s.global(name), "w")
                assertEquals("{T0{}B[]I{number}}", s.render(value))
                val key = value.atoms.single().key
                assertTrue(key, key.endsWith("[T@f0={0:number}]"))
            }
        }
    }

    fun testUnmentionedArgumentIsProjected() = unmentioned("ga", "gb")

    fun testUnmentionedArgumentIsProjectedSwapped() = unmentioned("gb", "ga")

    fun testNonEmptyArgumentWithEmptyBinding() {
        add(
            "s.lua",
            "---@generic T",
            "---@param t T[]",
            "---@return T[]",
            "function copy(t) end",
            "---@generic T",
            "---@param o { item: T }",
            "---@return T",
            "function item(o) end",
            "---@generic K, V",
            "---@param t table<K, V>",
            "---@return K[]",
            "function keys(t) end",
            "---@generic T",
            "---@param list T[]",
            "---@return T",
            "function first(list) end",
        )
        val h = add("h.lua", "return { c = copy({}), i = item({}), k = keys({}), f = first({}) }")

        assertEquals(
            listOf("{T0{}B[]I{?generic}}", "{}", "{T0{}B[]I{?generic}}", "{}"),
            members(h, "c", "i", "k", "f"),
        )
    }

    /** TYPE-25-04 Phase 0: an unbound generic is the empty value in a link and `Unknown("generic")` in the reader. */
    fun testUnboundGenericEmptyInLink() {
        val m =
            add(
                "m.lua",
                "---@generic T",
                "---@return T[]",
                "local function mk() end",
                "local e = mk()[1]",
                "return { e = e, l = mk() }",
            )

        inSession { session ->
            val export = session.export(m.virtualFile)
            assertEquals("{}", session.memberOf(export, "e"))
            assertTrue(session.memberOf(export, "l").contains("I{?generic}"))
        }
    }

    /** TYPE-25-04 Phase 0: the returned term is evaluated once per single atom of `T`, not under the union. */
    fun testMonotoneInstantiation() {
        add("wrap.lua", *wrap)
        val h = add("h.lua", "local v = 1", "v = \"s\"", "return { w = wrap(v) }")

        inSession { session ->
            val w = session.reader.member(requireNotNull(session.export(h.virtualFile)), "w")
            assertEquals(
                listOf("{T0{}B[]I{number}}", "{T0{}B[]I{string}}"),
                w.atoms.map { session.render(LuaLinkValue.of(it)) },
            )
        }
    }

    /** TYPE-25-04 Phase 0: a zero-argument call to a function returning a generic class keeps the bare class. */
    fun testZeroArgGenericClassKept() {
        val r =
            add(
                "r.lua",
                "---@class Result<T>",
                "local R = {}",
                "---@generic T",
                "---@return Result<T>",
                "function R.ok() end",
                "return R.ok()",
            )

        inSession { session ->
            val export = requireNotNull(session.export(r.virtualFile))
            assertTrue(export.toString(), export.atoms.any { it is LuaLinkAtom.Class && it.name == "Result" })
        }
    }

    /** The export of [file], linked under an indicator that [cancelAfterMs] cancels; a cancelled link throws. */
    private fun cancellableExport(
        file: PsiFile,
        cancelAfterMs: Long,
    ): String {
        val indicator = EmptyProgressIndicator()
        val timer = Timer(true)
        timer.schedule(
            object : TimerTask() {
                override fun run() = indicator.cancel()
            },
            cancelAfterMs,
        )
        try {
            return ProgressManager.getInstance().runProcess<String>({ exportOf(file) }, indicator)
        } catch (e: ProcessCanceledException) {
            return fail("the link was cancelled: $e").toString()
        } finally {
            timer.cancel()
        }
    }

    fun testDoubleRecursionIsMemoised() {
        val h =
            add(
                "h.lua",
                "---@generic T",
                "---@param n T",
                "function walk(n) return walk(n.left) or walk(n.right) end",
                "local t = {}",
                "t.left = t",
                "t.right = t",
                "return walk(t)",
            )

        assertEquals("{}", cancellableExport(h, 10_000))
    }

    fun testVariableDiamondIsRecorded() {
        val lines = mutableListOf("---@generic T", "---@param x T", "function d(x)", "local a0 = x")
        (1..22).forEach { i ->
            lines += "local b$i = a${i - 1}"
            lines += "local c$i = a${i - 1}"
            lines += "local a$i = b$i or c$i"
        }
        lines += listOf("return a22", "end", "return d(\"s\")")
        val h = add("h.lua", *lines.toTypedArray())

        assertEquals("{string}", cancellableExport(h, 2_000))
    }

    fun testClassGenericNotCaptured() {
        add(
            "s.lua",
            "---@class Box<T>",
            "---@field v T",
            "local Box = {}",
            "Box.__index = Box",
            "---@generic T",
            "---@param x T",
            "function f(x) local b = Box return b end",
            "---@generic T",
            "---@param x T",
            "function g(x) local o = {} setmetatable(o, Box) return o end",
            "return Box",
        )
        val h =
            add(
                "h.lua",
                "local Box = require(\"s\")",
                "local fb = f(\"s\")",
                "local go = g(\"s\")",
                "return { fb = fb, fv = fb.v, go = go, gv = go.v, box = Box, bv = Box.v }",
            )

        inSession { s ->
            val export = requireNotNull(s.export(h.virtualFile))
            val box = s.reader.member(export, "box")
            val fb = s.reader.member(export, "fb")
            assertEquals("{T0:Box{__index={#0};!v={?generic};}B[]}", s.render(fb))
            assertEquals(s.render(box), s.render(fb))
            assertEquals(box.atoms.single().key, fb.atoms.single().key)
            assertFalse(
                fb.atoms
                    .single()
                    .key
                    .contains("["),
            )
            listOf("fv", "gv", "bv").forEach { assertEquals("{}", s.memberOf(export, it)) }
        }
    }

    fun testScopeNumbering() {
        add(
            "s.lua",
            "---@class Box<T>",
            "---@field v T",
            "local Box = {}",
            "---@generic T",
            "---@param x T",
            "---@return T",
            "local function f(x) return x end",
            "---@generic T",
            "---@param x T",
            "---@return T",
            "local function g(x) return x end",
            "return { a = g, b = f, box = Box }",
        )
        val h = add("h.lua", "local s = require(\"s\")", "return { a = s.a(1), b = s.b(\"x\") }")

        assertEquals("{T0{a={number};b={string};}B[]}", exportOf(h))
    }

    /** TYPE-25-04 Phase 1: an argument that stays empty at the fixpoint leaves the call empty (R5, Pending). */
    fun testPendingArgumentNeverFilled() {
        add("wrap.lua", *wrap)
        val h = add("h.lua", "local t = {}", "return { w = wrap(t.nope) }")

        assertEquals(listOf("{}"), members(h, "w"))
    }
}
