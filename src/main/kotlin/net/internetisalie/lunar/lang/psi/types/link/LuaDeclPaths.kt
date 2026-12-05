package net.internetisalie.lunar.lang.psi.types.link

import com.intellij.psi.PsiElement
import net.internetisalie.lunar.lang.psi.LuaFile
import net.internetisalie.lunar.lang.psi.LuaFuncName
import net.internetisalie.lunar.lang.psi.LuaNameRef

/**
 * Declaration paths (design §3.1, I13). A path is `<kind>:<text>#<n>` and depends on names and on the order
 * of same-named declarations, never on offsets. The summarizer registers a path as its walk enters each
 * declaration, and [declarationsOf] is that same walk, so a summary's `declarations` and this enumeration cannot
 * disagree about which declarations exist or how they are numbered. Every function here goes through
 * [declarationsOf], so `find(file, pathOf(d)) == d` for every enumerated `d`.
 */
internal object LuaDeclPaths {
    fun declarationsOf(file: LuaFile): List<Pair<String, PsiElement>> = LuaSummarizer().declarationsOf(file)

    /** The path of [decl] when it is an enumerated element or its name identifier; never an enclosing declaration's. */
    fun pathOf(decl: PsiElement): String? {
        val file = decl.containingFile as? LuaFile ?: return null
        val target = enumeratedForm(decl)
        return declarationsOf(file).firstOrNull { it.second === target }?.first
    }

    fun find(
        file: LuaFile,
        path: String,
    ): PsiElement? = declarationsOf(file).firstOrNull { it.first == path }?.second

    private fun enumeratedForm(decl: PsiElement): PsiElement {
        if (decl !is LuaNameRef) return decl
        val parent = decl.parent
        return if (parent is LuaFuncName) parent.parent else parent
    }
}
