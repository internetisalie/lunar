package net.internetisalie.lunar.type

import com.intellij.openapi.application.runReadAction
import com.intellij.openapi.command.WriteCommandAction
import com.intellij.openapi.util.SimpleModificationTracker
import com.intellij.psi.PsiDocumentManager
import com.intellij.psi.PsiFile
import com.intellij.psi.PsiManager
import com.intellij.psi.util.PsiModificationTracker
import com.intellij.psi.util.PsiTreeUtil
import com.intellij.testFramework.fixtures.BasePlatformTestCase
import net.internetisalie.lunar.lang.psi.LuaBlock
import net.internetisalie.lunar.lang.psi.LuaFuncDecl
import net.internetisalie.lunar.lang.psi.LuaFuncDef
import net.internetisalie.lunar.lang.psi.LuaLocalFuncDecl
import net.internetisalie.lunar.lang.psi.LuaNameRef
import net.internetisalie.lunar.lang.psi.types.LuaDoorRead
import net.internetisalie.lunar.lang.psi.types.LuaIndexLookup
import net.internetisalie.lunar.lang.psi.types.LuaLookupIndex
import net.internetisalie.lunar.lang.psi.types.LuaLookupKey
import net.internetisalie.lunar.lang.psi.types.LuaLookupScope
import net.internetisalie.lunar.lang.psi.types.LuaSourceChangeTracker
import net.internetisalie.lunar.lang.psi.types.LuaTypeDigest
import net.internetisalie.lunar.lang.psi.types.LuaTypeSourceRecorder
import net.internetisalie.lunar.lang.psi.types.LuaTypes
import net.internetisalie.lunar.lang.psi.types.LuaTypesSnapshot
import net.internetisalie.lunar.settings.LuaProjectSettings

class LuaTypeDoorReadTest : BasePlatformTestCase() {
    private val classText =
        "---@class D67\n---@field n number\nlocal D67 = {}\n" +
            "---@return number\nfunction D67:get()\n  return 1\nend\nreturn D67\n"

    fun testABodyEditToTheClassFileKeepsTheReader_TC1() {
        val cls = myFixture.addFileToProject("cls.lua", classText)
        val use = myFixture.addFileToProject("use.lua", "---@type D67\nlocal o\nlocal y = o.n\nprint(y)\n")
        assertEquals("number", typeOf(use, "y"))
        val before = snapshotOf(use)
        val frame = frameOf(use)
        assertTrue("premise: cls.lua is covered ${frame.coveredUrls}", cls.virtualFile.url in frame.coveredUrls)
        assertFalse("premise: cls.lua is not raw ${frame.urls}", cls.virtualFile.url in frame.urls)
        assertTrue(
            "premise: a door read of D67 ${frame.doorReads.map { it.name }}",
            frame.doorReads.any {
                it.name ==
                    "D67"
            },
        )

        insertInFunctionBody(cls, "local _ = 0; ")

        assertSame("a body edit leaves D67's answer as it was", before, snapshotOf(use))
    }

    fun testADeclaredFieldTypeChangeRetypesTheReader_TC2() {
        val cls = myFixture.addFileToProject("cls.lua", classText)
        val use = myFixture.addFileToProject("use.lua", "---@type D67\nlocal o\nlocal y = o.n\nprint(y)\n")
        assertEquals("number", typeOf(use, "y"))

        replaceText(cls, "---@field n number", "---@field n string")

        assertEquals("string", assertSettledEqualsRebuilt(use, "y"))
    }

    fun testANewMethodRetypesTheReader_TC3() {
        val cls = myFixture.addFileToProject("cls.lua", classText)
        val use = myFixture.addFileToProject("use.lua", "---@type D67\nlocal o\nlocal z = o:extra()\nprint(z)\n")
        assertEquals("undefined", typeOf(use, "z"))

        append(cls, "---@return string\nfunction D67:extra() return '' end\n")

        assertEquals("string", assertSettledEqualsRebuilt(use, "z"))
    }

    fun testADeclaredReturnTypeChangeRetypesTheReader_TC4() {
        val cls = myFixture.addFileToProject("cls.lua", classText)
        val use = myFixture.addFileToProject("use.lua", "---@type D67\nlocal o\nlocal r = o:get()\nprint(r)\n")
        assertEquals("number", typeOf(use, "r"))

        replaceText(cls, "---@return number", "---@return string")

        assertEquals("string", assertSettledEqualsRebuilt(use, "r"))
    }

    fun testAnAliasTargetChangeRetypesTheReader_TC6() {
        val ali = myFixture.addFileToProject("ali.lua", "---@alias A67 number\nlocal A67\n")
        val use = myFixture.addFileToProject("use.lua", "---@type A67\nlocal v\nprint(v)\n")
        val before = typeOf(use, "v")

        replaceText(ali, "---@alias A67 number", "---@alias A67 string")

        val after = assertSettledEqualsRebuilt(use, "v")
        assertFalse("the alias target changed: $before -> $after", before == after)
    }

    fun testAReferencedClassFieldChangeRetypesTheReader_TC8() {
        myFixture.addFileToProject("cls.lua", "---@class D67\n---@field other O67\nlocal D67 = {}\nreturn D67\n")
        val other =
            myFixture.addFileToProject(
                "other.lua",
                "---@class O67\n---@field k number\nlocal O67 = {}\nreturn O67\n",
            )
        val use =
            myFixture.addFileToProject(
                "use.lua",
                "---@type D67\nlocal o\nlocal p = o.other\nlocal w = p.k\nprint(p)\nprint(w)\n",
            )
        assertEquals("O67", typeOf(use, "p"))
        assertEquals("number", typeOf(use, "w"))

        replaceText(other, "---@field k number", "---@field k string")

        assertEquals("string", assertSettledEqualsRebuilt(use, "w"))
    }

    fun testAnInheritedFieldChangeRetypesTheReader_TC9() {
        myFixture.addFileToProject("cls.lua", "---@class D67 : B67\nlocal D67 = {}\nreturn D67\n")
        val base =
            myFixture.addFileToProject(
                "base.lua",
                "---@class B67\n---@field b number\nlocal B67 = {}\nreturn B67\n",
            )
        val use = myFixture.addFileToProject("use.lua", "---@type D67\nlocal o\nlocal u = o.b\nprint(u)\n")
        assertEquals("number", typeOf(use, "u"))

        replaceText(base, "---@field b number", "---@field b string")

        assertEquals("string", assertSettledEqualsRebuilt(use, "u"))
    }

    fun testADoorReadReachesTheReaderThroughAWarmModule_TC10() {
        val cls = myFixture.addFileToProject("cls.lua", classText)
        val mod = myFixture.addFileToProject("mod67.lua", "---@type D67\nlocal o\nreturn { v = o.n }\n")
        val req = myFixture.addFileToProject("req67.lua", "local m = require(\"mod67\")\nlocal y = m.v\nprint(y)\n")
        snapshotOf(mod)
        assertEquals("number", typeOf(req, "y"))

        replaceText(cls, "---@field n number", "---@field n string")

        assertEquals("string", assertSettledEqualsRebuilt(req, "y"))
    }

    fun testAnUnidentifiedCoveredSourceKeepsTheModificationCount_TC11() {
        val f = myFixture.addFileToProject("f.lua", "local x = 1\n")
        val covered = LuaTypeSourceRecorder.SourceFrame().apply { coveredUrls += "unidentified:consumed-file" }

        val dependency = runReadAction { LuaTypesSnapshot.churnDependencyFor(f, covered) }

        assertSame(PsiModificationTracker.MODIFICATION_COUNT, dependency)
    }

    fun testACoveredLookupAnsweredByAFileNoDoorReadNamesMakesItASource_TC14() {
        val a = myFixture.addFileToProject("a67.lua", "---@class K67\nlocal K67 = {}\n")
        val b =
            myFixture.addFileToProject(
                "b67.lua",
                "---@class K67\nlocal K67b = {}\nlocal function g()\n  return 1\nend\n",
            )
        val f = myFixture.addFileToProject("f67.lua", "local x = 1\n")
        val owner = LuaSourceChangeTracker.getInstance(project)
        val classKey = LuaLookupKey(LuaLookupIndex.CLASS_NAME, LuaLookupScope.ALL, "K67")
        val recorded = runReadAction { owner.answerOf(classKey, checkNotNull(owner.currentEpoch())).fileIds }
        assertEquals("premise: the lookup records both answering files", 2, recorded.size)
        val frame =
            LuaTypeSourceRecorder.SourceFrame().apply {
                coveredLookups += LuaIndexLookup(classKey, recorded)
                coveredUrls += a.virtualFile.url
                doorReads +=
                    LuaDoorRead(
                        "K67",
                        LuaTypeDigest(0, 0),
                        mapOf(a.virtualFile.url to owner.countOf(a.virtualFile.url)),
                    )
            }
        val tracker = checkNotNull(runReadAction { owner.trackerFor(f, frame) })
        val before = runReadAction { tracker.modificationCount }

        insertInFunctionBody(b, "local _ = 0; ")

        assertFalse(
            "b67.lua answers K67 and no door read names it",
            before == runReadAction { tracker.modificationCount },
        )
    }

    fun testAFieldRenameWhoseNamesShareAJavaHashRetypesTheReader_TC16() {
        val cls =
            myFixture.addFileToProject(
                "cls.lua",
                "---@class D67\n---@field id number\nlocal D67 = {}\nreturn D67\n",
            )
        val use = myFixture.addFileToProject("use.lua", "---@type D67\nlocal o\nlocal y = o.id\nprint(y)\n")
        assertEquals("number", typeOf(use, "y"))

        replaceText(cls, "---@field id number", "---@field jE number")

        assertEquals("undefined", assertSettledEqualsRebuilt(use, "y"))
    }

    fun testAFieldTypeRenameWhoseNamesShareAJavaHashRetypesTheReader_TC16() {
        val cls = myFixture.addFileToProject("cls.lua", "---@class D67\n---@field n Aa\nlocal D67 = {}\nreturn D67\n")
        myFixture.addFileToProject("aa.lua", "---@class Aa\n---@field q number\nlocal Aa = {}\nreturn Aa\n")
        myFixture.addFileToProject("bb.lua", "---@class BB\n---@field q string\nlocal BB = {}\nreturn BB\n")
        val use =
            myFixture.addFileToProject(
                "use.lua",
                "---@type D67\nlocal o\nlocal p = o.n\nlocal w = p.q\nprint(p)\nprint(w)\n",
            )
        assertEquals("number", typeOf(use, "w"))

        replaceText(cls, "---@field n Aa", "---@field n BB")

        assertEquals("string", assertSettledEqualsRebuilt(use, "w"))
    }

    fun testAChangedParentOfTheDoorClassRetypesTheReader_TC17() {
        val cls = myFixture.addFileToProject("cls.lua", "---@class D67 : P1\nlocal D67 = {}\nreturn D67\n")
        myFixture.addFileToProject("p1.lua", "---@class P1\n---@field b number\nlocal P1 = {}\nreturn P1\n")
        myFixture.addFileToProject("p2.lua", "---@class P2\n---@field b string\nlocal P2 = {}\nreturn P2\n")
        val use = myFixture.addFileToProject("use.lua", "---@type D67\nlocal o\nlocal u = o.b\nprint(u)\n")
        assertEquals("number", typeOf(use, "u"))

        replaceText(cls, "---@class D67 : P1", "---@class D67 : P2")

        assertEquals("string", assertSettledEqualsRebuilt(use, "u"))
    }

    fun testAChangedShapeInsideAGenericClassRetypesTheReader_TC18() {
        val cls = myFixture.addFileToProject("g67.lua", genericClassText)
        val use =
            myFixture.addFileToProject(
                "use.lua",
                "---@type G67<boolean>\nlocal o\nlocal a = o.a\nlocal u = o.u\nlocal t = o.t\n" +
                    "local r = o.r\nlocal rk = r.k\n" +
                    "o.f(true, 1)\nlocal f = o.f\nprint(a, u, t, rk, f)\n",
            )
        listOf(
            Triple("a", "---@field a T[]", "---@field a T[][]"),
            Triple("u", "---@field u T|number", "---@field u T|string"),
            Triple("t", "---@field t table<string, T>", "---@field t table<number, T>"),
            Triple("rk", "---@field r { k: T }", "---@field r { j: T }"),
        ).forEach { (name, from, to) ->
            val before = typeOf(use, name)
            replaceText(cls, from, to)
            val after = assertSettledEqualsRebuilt(use, name)
            assertFalse("$from -> $to retypes $name: $before -> $after", before == after)
        }
        val before = errorsOf(use)
        replaceText(cls, "---@field f fun(x: T, y: number)", "---@field f fun(x: T, y: string)")
        val after = errorsOf(use)
        forceFullRebuild()
        assertEquals("the settled errors must equal a full rebuild's", errorsOf(use), after)
        assertFalse("a parameter type change rechecks the call: $before -> $after", before == after)
        val shapeBefore = typeOf(use, "f")
        replaceText(cls, "---@field f fun(x: T, y: string)", "---@field f fun(x: T, ...: string)")
        val shapeAfter = assertSettledEqualsRebuilt(use, "f")
        assertFalse("a vararg parameter retypes f: $shapeBefore -> $shapeAfter", shapeBefore == shapeAfter)
    }

    fun testACapturedGenericParameterChangeRetypesTheReader_TC21() {
        val cls =
            myFixture.addFileToProject(
                "cls.lua",
                "---@class D67\nlocal D67 = {}\n---@generic T\n---@param c `T`\n" +
                    "---@return T\nfunction D67:make(c) end\nreturn D67\n",
            )
        myFixture.addFileToProject("w67.lua", "---@class W67\n---@field w number\nlocal W67 = {}\nreturn W67\n")
        val use = myFixture.addFileToProject("use.lua", "---@type D67\nlocal o\nlocal m = o:make(\"W67\")\nprint(m)\n")
        val before = typeOf(use, "m")

        replaceText(cls, "---@param c `T`", "---@param c T")

        val after = assertSettledEqualsRebuilt(use, "m")
        assertFalse("the capture changed what make returns: $before -> $after", before == after)
    }

    fun testAChangedMethodSignatureRechecksTheReader_TC22() {
        val cls =
            myFixture.addFileToProject(
                "cls.lua",
                "---@class D67\nlocal D67 = {}\n---@param x number\nfunction D67:put(x) end\nreturn D67\n",
            )
        val use =
            myFixture.addFileToProject(
                "use.lua",
                "---@type D67\nlocal o\nlocal g = o.put\no:put()\no.put()\nprint(g)\n",
            )
        val named = typeOf(use, "g")
        replaceText(cls, "---@param x number\nfunction D67:put(x)", "---@param y number\nfunction D67:put(y)")
        val renamed = assertSettledEqualsRebuilt(use, "g")
        assertFalse("a parameter rename retypes g: $named -> $renamed", named == renamed)
        listOf(
            "function D67:put(y)" to "function D67.put(y)",
            "---@param y number" to "---@param y? number",
        ).forEach { (from, to) ->
            val before = errorsOf(use)
            replaceText(cls, from, to)
            val after = errorsOf(use)
            forceFullRebuild()
            assertEquals("the settled errors must equal a full rebuild's after $to", errorsOf(use), after)
            assertFalse("$from -> $to rechecks the calls: $before -> $after", before == after)
        }
    }

    fun testReorderedTypeParametersOfAParameterizedParentRetypeTheReader_TC19() {
        val box =
            myFixture.addFileToProject(
                "box.lua",
                "---@class Box67<T, U>\n---@field a T\nlocal Box67 = {}\nreturn Box67\n",
            )
        myFixture.addFileToProject("sub.lua", "---@class Sub67<X> : Box67<X, string>\nlocal Sub67 = {}\nreturn Sub67\n")
        val use = myFixture.addFileToProject("use.lua", "---@type Sub67<number>\nlocal o\nlocal a = o.a\nprint(a)\n")
        assertEquals("number", typeOf(use, "a"))

        replaceText(box, "---@class Box67<T, U>", "---@class Box67<U, T>")

        assertEquals("string", assertSettledEqualsRebuilt(use, "a"))
    }

    fun testAChangedMethodGenericBoundRechecksTheReader_TC20() {
        val cls =
            myFixture.addFileToProject(
                "cls.lua",
                "---@class D67\nlocal D67 = {}\n---@generic T : number\n---@param v T\n" +
                    "---@return T\nfunction D67:echo(v) return v end\nreturn D67\n",
            )
        val use = myFixture.addFileToProject("use.lua", "---@type D67\nlocal o\nlocal r = o:echo(\"x\")\nprint(r)\n")
        val before = errorsOf(use)

        replaceText(cls, "---@generic T : number", "---@generic T : string")

        val after = errorsOf(use)
        forceFullRebuild()
        assertEquals("the settled errors must equal a full rebuild's", errorsOf(use), after)
        assertFalse("the bound changed what the call reports: $before -> $after", before == after)
    }

    private val genericClassText =
        "---@class G67<T>\n---@field a T[]\n---@field u T|number\n" +
            "---@field t table<string, T>\n---@field r { k: T }\n" +
            "---@field f fun(x: T, y: number)\nlocal G67 = {}\nreturn G67\n"

    private fun errorsOf(file: PsiFile): List<String> =
        runReadAction { snapshotOf(file).getErrors().map { it.message } }

    private fun assertSettledEqualsRebuilt(
        reader: PsiFile,
        name: String,
    ): String {
        val settled = typeOf(reader, name)
        forceFullRebuild()
        assertEquals("the settled type must equal a full rebuild's", typeOf(reader, name), settled)
        return settled
    }

    private fun snapshotOf(file: PsiFile): LuaTypes = runReadAction { LuaTypesSnapshot.forFile(file) }

    private fun frameOf(file: PsiFile): LuaTypeSourceRecorder.SourceFrame =
        checkNotNull(LuaTypeSourceRecorder.snapshotFrames[snapshotOf(file)])

    private fun typeOf(
        file: PsiFile,
        name: String,
    ): String =
        runReadAction {
            val ref = PsiTreeUtil.findChildrenOfType(file, LuaNameRef::class.java).last { it.text == name }
            LuaTypesSnapshot.forFile(file).getValueType(ref).displayName()
        }

    private fun append(
        file: PsiFile,
        text: String,
    ) {
        val documentManager = PsiDocumentManager.getInstance(project)
        val document = checkNotNull(documentManager.getDocument(file))
        WriteCommandAction.runWriteCommandAction(project) { document.insertString(document.textLength, text) }
        documentManager.commitDocument(document)
    }

    private fun replaceText(
        file: PsiFile,
        from: String,
        to: String,
    ) {
        val documentManager = PsiDocumentManager.getInstance(project)
        val document = checkNotNull(documentManager.getDocument(file))
        val offset = document.text.indexOf(from)
        check(offset >= 0) { "fixture text lacks '$from'" }
        WriteCommandAction.runWriteCommandAction(project) { document.replaceString(offset, offset + from.length, to) }
        documentManager.commitDocument(document)
    }

    private fun insertInFunctionBody(
        file: PsiFile,
        text: String,
    ) {
        val documentManager = PsiDocumentManager.getInstance(project)
        val document = checkNotNull(documentManager.getDocument(file))
        val offset =
            runReadAction {
                PsiTreeUtil
                    .findChildrenOfAnyType(
                        file,
                        LuaFuncDecl::class.java,
                        LuaLocalFuncDecl::class.java,
                        LuaFuncDef::class.java,
                    ).last()
                    .let { checkNotNull(PsiTreeUtil.getChildOfType(it, LuaBlock::class.java)).textRange.startOffset }
            }
        WriteCommandAction.runWriteCommandAction(project) { document.insertString(offset, text) }
        documentManager.commitDocument(document)
    }

    private fun forceFullRebuild() {
        (LuaProjectSettings.getInstance(project).state.targetModificationTracker as SimpleModificationTracker)
            .incModificationCount()
        WriteCommandAction.runWriteCommandAction(project) { PsiManager.getInstance(project).dropPsiCaches() }
    }
}
