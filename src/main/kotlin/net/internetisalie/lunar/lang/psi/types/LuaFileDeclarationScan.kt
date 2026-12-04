package net.internetisalie.lunar.lang.psi.types

import com.intellij.openapi.util.Key
import com.intellij.psi.PsiFile
import com.intellij.psi.util.CachedValue
import com.intellij.psi.util.CachedValueProvider
import com.intellij.psi.util.CachedValuesManager
import com.intellij.psi.util.PsiTreeUtil
import net.internetisalie.lunar.lang.psi.LuaAssignmentStatement
import net.internetisalie.lunar.lang.psi.LuaExpr
import net.internetisalie.lunar.lang.psi.LuaVar
import net.internetisalie.lunar.luacats.lang.psi.LuaCatsClassTag
import net.internetisalie.lunar.luacats.lang.psi.LuaCatsDeclarations
import org.jetbrains.annotations.VisibleForTesting
import java.util.concurrent.atomic.AtomicInteger

/**
 * MAINT-68: one walk per file version for `---@class` tags and for `base.field = …` writes.
 *
 * Every edit empties the type manager's cache, and each re-materialization used to walk the whole PSI
 * of every declaring file, once per class name. Both memos depend on their own file alone, so an edit
 * elsewhere leaves them valid and an edit to the file drops them.
 */
internal object LuaFileDeclarationScan {
    /** One `base.field = rhs` target; [order] is its position in the file, across all assignments. */
    class FieldWrite(
        val order: Int,
        val base: String,
        val field: String,
        val luaVar: LuaVar,
        val rhs: LuaExpr?,
    )

    private val CLASS_TAGS: Key<CachedValue<Map<String, List<LuaCatsClassTag>>>> = Key.create("lunar.fileClassTags")
    private val FIELD_WRITES: Key<CachedValue<Map<String, List<FieldWrite>>>> = Key.create("lunar.fileFieldWrites")

    @VisibleForTesting
    internal val classTagComputes = AtomicInteger()

    @VisibleForTesting
    internal val fieldWriteComputes = AtomicInteger()

    /** The file's `---@class` tags keyed by head name, each group in document order. */
    fun classTags(file: PsiFile): Map<String, List<LuaCatsClassTag>> =
        CachedValuesManager.getCachedValue(file, CLASS_TAGS) {
            classTagComputes.incrementAndGet()
            val tags =
                PsiTreeUtil
                    .findChildrenOfType(file, LuaCatsClassTag::class.java)
                    .groupBy { LuaCatsDeclarations.classHeadName(it) }
            CachedValueProvider.Result.create(tags, file)
        }

    /** The file's `base.field = …` writes keyed by base name, each group in document order. */
    fun fieldWrites(file: PsiFile): Map<String, List<FieldWrite>> =
        CachedValuesManager.getCachedValue(file, FIELD_WRITES) {
            fieldWriteComputes.incrementAndGet()
            CachedValueProvider.Result.create(scanWrites(file), file)
        }

    private fun scanWrites(file: PsiFile): Map<String, List<FieldWrite>> {
        var order = 0
        val writes = mutableListOf<FieldWrite>()
        for (assignment in PsiTreeUtil.findChildrenOfType(file, LuaAssignmentStatement::class.java)) {
            val exprs = assignment.exprList.exprList
            assignment.varList.varList.forEachIndexed { index, luaVar ->
                val field = singleFieldSuffixName(luaVar) ?: return@forEachIndexed
                val base = luaVar.nameRef?.text ?: return@forEachIndexed
                writes += FieldWrite(order++, base, field, luaVar, exprs.getOrNull(index))
            }
        }
        return writes.groupBy { it.base }
    }

    /** The field name for `base.field`, or null for `base[i]`, `base.x.y`, or a bare name. */
    private fun singleFieldSuffixName(luaVar: LuaVar): String? {
        val suffix = luaVar.varSuffixList.singleOrNull() ?: return null
        if (suffix.nameAndArgsList.isNotEmpty()) return null
        return suffix.indexExpr.nameRef?.text
    }
}
