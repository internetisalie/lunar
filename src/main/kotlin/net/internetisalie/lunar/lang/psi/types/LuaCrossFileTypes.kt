package net.internetisalie.lunar.lang.psi.types

import com.intellij.psi.PsiElement
import com.intellij.psi.PsiFile
import net.internetisalie.lunar.lang.psi.LuaFile

/** TYPE-25 design §3.7: a declaration's value type read from another file, linked under the switch. */
object LuaCrossFileTypes {
    /**
     * [decl]'s value type as read from [from]: under the switch, a declaration in another file is the linked
     * door's answer; otherwise its file's snapshot answers, as before the switch.
     */
    fun valueTypeOf(
        decl: PsiElement,
        from: PsiFile,
    ): LuaType? {
        val declFile = decl.containingFile as? LuaFile ?: return null
        if (LuaTypeEngineSwitch.isLinked() && declFile != from) return LuaLinkedTypes.declarationType(decl)
        val declTypes = LuaTypesSnapshot.forFile(declFile)
        return declTypes.graphTypeToLuaType(declTypes.getValueType(decl))
    }
}
