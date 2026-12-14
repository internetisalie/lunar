package net.internetisalie.lunar.lang.psi.types.link

import com.intellij.openapi.diagnostic.logger
import com.intellij.psi.PsiElement
import com.intellij.psi.util.CachedValueProvider
import com.intellij.psi.util.CachedValuesManager
import net.internetisalie.lunar.lang.psi.LuaFile
import net.internetisalie.lunar.lang.psi.LuaFuncName
import net.internetisalie.lunar.lang.psi.LuaNameRef
import java.util.IdentityHashMap

/**
 * Declaration paths (design §3.1, I13). A path is `<kind>:<text>#<n>` and depends on names and on the order
 * of same-named declarations, never on offsets. The summarizer registers a path as its walk enters each
 * declaration, and [declarationsOf] is that same walk, so a summary's `declarations` and this enumeration cannot
 * disagree about which declarations exist or how they are numbered. Every function here goes through
 * [declarationsOf], so `find(file, pathOf(d)) == d` for every enumerated `d`.
 */
internal object LuaDeclPaths {
    private val LOG = logger<LuaDeclPaths>()

    fun declarationsOf(file: LuaFile): List<Pair<String, PsiElement>> =
        try {
            LuaSummarizer().declarationsOf(file)
        } catch (overflow: StackOverflowError) {
            LOG.warn("No declaration paths for ${file.name}: the walk overflowed the stack", overflow)
            emptyList()
        }

    /** [file]'s enumeration, walked once per PSI modification of the file. */
    internal fun tableOf(file: LuaFile): LuaDeclTable =
        CachedValuesManager.getCachedValue(file) {
            CachedValueProvider.Result.create(LuaDeclTable(declarationsOf(file)), file)
        }

    /** The path of [decl] when it is an enumerated element or its name identifier; never an enclosing declaration's. */
    fun pathOf(decl: PsiElement): String? {
        val file = decl.containingFile as? LuaFile ?: return null
        return tableOf(file).pathOf(enumeratedForm(decl))
    }

    fun find(
        file: LuaFile,
        path: String,
    ): PsiElement? = tableOf(file).find(path)

    /**
     * Whether [summary] describes [file]'s current PSI. A summary carries no stamp; its declaration keys are the
     * check (DR-03), so this is false only while the index lags the PSI.
     */
    fun isCurrent(
        file: LuaFile,
        summary: LuaFileSummary?,
    ): Boolean = summary != null && summary.declarations.keys == tableOf(file).paths

    private fun enumeratedForm(decl: PsiElement): PsiElement {
        if (decl !is LuaNameRef) return decl
        val parent = decl.parent
        return if (parent is LuaFuncName) parent.parent else parent
    }
}

/** One walk's declaration paths, indexed both ways; the first entry wins, as a scan of the walk's list would. */
internal class LuaDeclTable(
    entries: List<Pair<String, PsiElement>>,
) {
    private val byElement = IdentityHashMap<PsiElement, String>()
    private val byPath = HashMap<String, PsiElement>()

    init {
        entries.forEach { (path, element) ->
            byElement.putIfAbsent(element, path)
            byPath.putIfAbsent(path, element)
        }
    }

    val paths: Set<String> = byPath.keys.toSet()

    fun pathOf(element: PsiElement): String? = byElement[element]

    fun find(path: String): PsiElement? = byPath[path]
}
