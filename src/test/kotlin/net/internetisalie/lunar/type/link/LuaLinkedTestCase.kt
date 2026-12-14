package net.internetisalie.lunar.type.link

import com.intellij.openapi.application.runReadAction
import com.intellij.openapi.util.registry.Registry
import com.intellij.openapi.vfs.VirtualFile
import com.intellij.psi.PsiElement
import com.intellij.psi.PsiFile
import com.intellij.psi.util.PsiTreeUtil
import net.internetisalie.lunar.lang.psi.LuaLocalVarDecl
import net.internetisalie.lunar.lang.psi.types.LuaType
import net.internetisalie.lunar.lang.psi.types.LuaTypeEngineSwitch
import net.internetisalie.lunar.lang.psi.types.LuaTypes
import net.internetisalie.lunar.lang.psi.types.LuaTypesSnapshot
import net.internetisalie.lunar.lang.psi.types.link.LuaLinkService

/**
 * TYPE-25-05's switch-on tests: the switch set on for the test, and [linked], the project's service, which the
 * doors and snapshots read, reset first ([service] is a separate instance).
 */
abstract class LuaLinkedTestCase : LuaRelinkTestCase() {
    protected lateinit var linked: LuaLinkService

    override fun setUp() {
        super.setUp()
        linked = LuaLinkService.getInstance(project)
        linked.resetForTest()
        Registry.get(LuaTypeEngineSwitch.KEY).setValue(true, testRootDisposable)
    }

    protected fun psiOf(file: VirtualFile): PsiFile = requireNotNull(runReadAction { psiManager.findFile(file) })

    /** [file]'s snapshot, read as a consumer reads it. */
    protected fun read(file: VirtualFile): LuaTypes = runReadAction { LuaTypesSnapshot.forFile(psiOf(file)) }

    /** The type of the local [variable] declared in [file], read from [snapshot]. */
    protected fun localType(
        snapshot: LuaTypes,
        file: VirtualFile,
        variable: String,
    ): LuaType =
        runReadAction {
            val name = nameOf(psiOf(file), variable)
            snapshot.graphTypeToLuaType(snapshot.getValueType(name))
        }

    private fun nameOf(
        file: PsiFile,
        variable: String,
    ): PsiElement =
        PsiTreeUtil
            .findChildrenOfType(file, LuaLocalVarDecl::class.java)
            .first { it.text.startsWith("local $variable ") || it.text == "local $variable" }
            .attNameList
            .first()
            .nameRef
}
