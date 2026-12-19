package net.internetisalie.lunar.type.link

import junit.framework.TestCase
import net.internetisalie.lunar.lang.psi.types.link.LuaCanonicalForm
import net.internetisalie.lunar.lang.psi.types.link.LuaFileSummary
import net.internetisalie.lunar.lang.psi.types.link.LuaFileSummaryExternalizer
import net.internetisalie.lunar.lang.psi.types.link.LuaRawSummary
import net.internetisalie.lunar.lang.psi.types.link.LuaSummaryEntry
import net.internetisalie.lunar.lang.psi.types.link.LuaSymParam
import net.internetisalie.lunar.lang.psi.types.link.LuaSymType
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.DataInputStream
import java.io.DataOutputStream

/** TYPE-25-01 phase 1: the canonical form and the format, through hand-built raw summaries. */
class LuaFileSummaryExternalizerTest : TestCase() {
    private fun roundTrip(summary: LuaFileSummary): LuaFileSummary {
        val bytes = ByteArrayOutputStream()
        DataOutputStream(bytes).use { LuaFileSummaryExternalizer.save(it, LuaSummaryEntry.Summary(summary)) }
        val read = LuaFileSummaryExternalizer.read(DataInputStream(ByteArrayInputStream(bytes.toByteArray())))
        return (read as LuaSummaryEntry.Summary).summary
    }

    fun testRoundTripSharesTerms() {
        val raw = LuaRawSummary()
        val table = raw.newTable(0)
        val function = raw.newFunction(1)
        val variable = raw.newVar()
        val shared = LuaSymType.Field(LuaSymType.Require("u"), "g")
        raw.vars[variable].writes += shared
        raw.globals["G"] = variable
        raw.export +=
            LuaSymType.Union(
                listOf(
                    LuaSymType.TableRef(table),
                    LuaSymType.FunctionRef(function),
                    LuaSymType.VarRef(variable),
                    shared,
                ),
            )
        val summary = LuaCanonicalForm.of(raw)
        val read = roundTrip(summary)

        assertTrue(
            LuaFileSummaryExternalizer.digestOf(summary).contentEquals(LuaFileSummaryExternalizer.digestOf(read)),
        )
        val expected = "Union([TableRef(0), FunctionRef(0), VarRef(0), Field(Require(\"u\"), \"g\")])"
        assertEquals(expected, LuaSymRender.render(read.export))
        val global = read.globals.getValue("G") as LuaSymType.VarRef
        val members = (read.export as LuaSymType.Union).members
        assertSame(read.vars[global.local].single(), members.last())
    }

    fun testSharedTermsAreLinear() {
        val raw = LuaRawSummary()
        var level: LuaSymType = LuaSymType.Require("o")
        repeat(25) { level = LuaSymType.Call(LuaSymType.Global("f"), listOf(level, level), 0) }
        raw.export += level
        val summary = LuaCanonicalForm.of(raw)

        assertEquals(27, summary.terms.size)
        val size = LuaFileSummaryExternalizer.digestedBytes(summary).size
        assertTrue("digested part is $size bytes", size < 300)
    }

    fun testDigestIgnoresSourceOrder() {
        val a = rawWithTables(createInnerFirst = true)
        val b = rawWithTables(createInnerFirst = false)
        val first = LuaCanonicalForm.of(a)
        val second = LuaCanonicalForm.of(b)

        assertTrue(
            LuaFileSummaryExternalizer.digestOf(first).contentEquals(LuaFileSummaryExternalizer.digestOf(second)),
        )
        assertEquals(first.locations, second.locations)
        assertEquals(listOf(20, 10), first.locations.tables.toList())
    }

    /** Table `t1` (offset 10) and `t2` (offset 20); the export is `t2`, whose field `x` is `t1`. */
    private fun rawWithTables(createInnerFirst: Boolean): LuaRawSummary {
        val raw = LuaRawSummary()
        val inner: Int
        val outer: Int
        if (createInnerFirst) {
            inner = raw.newTable(10)
            outer = raw.newTable(20)
        } else {
            outer = raw.newTable(20)
            inner = raw.newTable(10)
        }
        raw.tables[outer].field("x") += LuaSymType.TableRef(inner)
        raw.export += LuaSymType.TableRef(outer)
        return raw
    }

    fun testFunctionFlagsRoundTrip() {
        val withFlag = functionSummary(implicitSelf = true)
        val withoutFlag = functionSummary(implicitSelf = false)

        val read = roundTrip(withFlag)
        val function = read.functions.single()
        assertTrue(function.implicitSelf)
        val param = requireNotNull(function.params.single().type) as LuaSymType.Capture
        assertEquals("Capture(\"T\")", LuaSymRender.render(param))
        assertEquals("f0", param.scope)
        assertTrue(
            LuaFileSummaryExternalizer.digestOf(withFlag).contentEquals(LuaFileSummaryExternalizer.digestOf(read)),
        )
        assertFalse(
            LuaFileSummaryExternalizer
                .digestOf(
                    withFlag,
                ).contentEquals(LuaFileSummaryExternalizer.digestOf(withoutFlag)),
        )
    }

    /** Function 0 declares `T` and takes one parameter typed `` `T` ``. */
    private fun functionSummary(implicitSelf: Boolean): LuaFileSummary {
        val raw = LuaRawSummary()
        val function = raw.newFunction(0)
        raw.functions[function].generics = listOf("T")
        raw.functions[function].params += LuaSymParam("name", LuaSymType.Capture("T", "f0"))
        raw.functions[function].implicitSelf = implicitSelf
        raw.export += LuaSymType.FunctionRef(function)
        return LuaCanonicalForm.of(raw)
    }

    /** TYPE-25-06 S-1 and S-3: `---@param t? table` over `function f(t) end`. */
    fun testOptionalParamAndParamTaggedRoundTrip() {
        val raw = LuaRawSummary()
        val function = raw.newFunction(0)
        raw.functions[function].params += LuaSymParam("t", LuaSymType.Prim("table"), optional = true)
        raw.functions[function].declaredSignature = true
        raw.functions[function].paramTagged = true
        raw.export += LuaSymType.FunctionRef(function)

        val read = roundTrip(LuaCanonicalForm.of(raw)).functions.single()

        assertTrue(read.params.single().optional)
        assertTrue(read.paramTagged)
    }

    /** TYPE-25-06 S-2: `---@class C` / `---@field n number` / `local C = {}` / `return C`. */
    fun testDeclaredFieldsRoundTrip() {
        val raw = LuaRawSummary()
        val table = raw.newTable(0)
        raw.tables[table].className = "C"
        raw.tables[table].field("n") += LuaSymType.Prim("number")
        raw.tables[table].declared += "n"
        raw.export += LuaSymType.TableRef(table)

        val read = roundTrip(LuaCanonicalForm.of(raw)).tables.single()

        assertEquals(setOf("n"), read.declaredFields)
    }
}
