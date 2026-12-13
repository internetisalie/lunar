package net.internetisalie.lunar.corpus

import com.intellij.openapi.command.WriteCommandAction
import com.intellij.openapi.editor.Document
import com.intellij.openapi.project.Project
import com.intellij.psi.util.PsiTreeUtil
import net.internetisalie.lunar.lang.psi.LuaBlock
import net.internetisalie.lunar.lang.psi.LuaFile
import net.internetisalie.lunar.lang.psi.LuaFuncDecl
import net.internetisalie.lunar.lang.psi.LuaFuncDef
import net.internetisalie.lunar.lang.psi.LuaGlobalFuncDecl
import net.internetisalie.lunar.lang.psi.LuaLocalFuncDecl

/** One replacement: the range [start, end) of the text it applies to, and the text put there. */
internal data class SweepReplace(
    val start: Int,
    val end: Int,
    val text: String,
)

/** One edit of [file] in the relink sweep: its [shape] (`export`, `swap` or `sweep`) and its disjoint replacements. */
internal class RelinkSweepEdit(
    val shape: String,
    val file: CorpusMemberFile,
    val replaces: List<SweepReplace>,
) {
    val offset: Int get() = replaces.first().start

    /** The replacements that undo this edit, [before] being the text it was applied to. */
    fun inverse(before: String): List<SweepReplace> {
        var delta = 0
        return replaces.sortedBy { it.start }.map { replace ->
            val start = replace.start + delta
            delta += replace.text.length - (replace.end - replace.start)
            SweepReplace(start, start + replace.text.length, before.substring(replace.start, replace.end))
        }
    }
}

/**
 * TYPE-25-04 Phase 5's edits: DR-08's generator (the sweep and export edits) and DR-13's swap, one of each shape
 * at most per file, in the order every export edit, every swap edit, every sweep edit.
 */
internal object RelinkSweepEdits {
    const val EXPORT = "export"
    const val SWAP = "swap"
    const val SWEEP = "sweep"

    private val exportReturn = Regex("""(?m)^return[ \t]+([A-Za-z_][A-Za-z0-9_]*)[ \t]*;?[ \t]*$""")
    private val swapLine =
        Regex("""^[ \t]*(?!local\b)([A-Za-z_][A-Za-z0-9_.]*)[ \t]*=[ \t]*([A-Za-z0-9_."' ]+?)[ \t]*;?[ \t]*$""")

    /** Every edit of [files] (in their order), each shape after the one before; in the caller's read action. */
    fun of(files: List<CorpusMemberFile>): List<RelinkSweepEdit> {
        val texts = files.map { it to it.file.viewProvider.document.text }
        return texts.mapNotNull { (file, text) -> exportEdit(file, text) } +
            texts.mapNotNull { (file, text) -> swapEdit(file, text) } +
            files.mapNotNull { sweepEdit(it) }
    }

    /** `<name>.__t23 = 0;\n` before the last top-level `return <name>`, when only whitespace follows it. */
    private fun exportEdit(
        file: CorpusMemberFile,
        text: String,
    ): RelinkSweepEdit? {
        val match = exportReturn.findAll(text).lastOrNull() ?: return null
        if (text.substring(match.range.last + 1).isNotBlank()) return null
        val start = match.range.first
        return RelinkSweepEdit(EXPORT, file, listOf(SweepReplace(start, start, "${match.groupValues[1]}.__t23 = 0;\n")))
    }

    /** The last two adjacent assignment lines of the swap pattern, their right-hand sides exchanged. */
    private fun swapEdit(
        file: CorpusMemberFile,
        text: String,
    ): RelinkSweepEdit? {
        var offset = 0
        val lines = text.split("\n").map { line -> (offset to line).also { offset += line.length + 1 } }
        val pair =
            (lines.size - 2 downTo 0).firstNotNullOfOrNull { i ->
                val first = rightSide(lines[i]) ?: return@firstNotNullOfOrNull null
                rightSide(lines[i + 1])?.let { first to it }
            } ?: return null
        val (a, b) = pair
        val replaces = listOf(SweepReplace(a.first, a.last + 1, b.text), SweepReplace(b.first, b.last + 1, a.text))
        return RelinkSweepEdit(SWAP, file, replaces)
    }

    /** A swap line's right-hand side: its range in the file and its text. */
    private class RightSide(
        val first: Int,
        val last: Int,
        val text: String,
    )

    private fun rightSide(line: Pair<Int, String>): RightSide? {
        val group = swapLine.matchEntire(line.second)?.groups?.get(2) ?: return null
        return RightSide(line.first + group.range.first, line.first + group.range.last, group.value)
    }

    /** `local _ = 0; ` at the start of the last function body. */
    private fun sweepEdit(file: CorpusMemberFile): RelinkSweepEdit? {
        val start = lastFunctionBody(file.file) ?: return null
        return RelinkSweepEdit(SWEEP, file, listOf(SweepReplace(start, start, "local _ = 0; ")))
    }

    private fun lastFunctionBody(file: LuaFile): Int? =
        PsiTreeUtil
            .findChildrenOfType(file, LuaBlock::class.java)
            .filter {
                val parent = it.parent
                parent is LuaFuncDecl ||
                    parent is LuaLocalFuncDecl ||
                    parent is LuaGlobalFuncDecl ||
                    parent is LuaFuncDef
            }.maxOfOrNull { it.textRange.startOffset }

    /** [replaces] written to [document] in one write command, the last first so each range is still its own. */
    fun write(
        project: Project,
        document: Document,
        replaces: List<SweepReplace>,
    ) {
        WriteCommandAction.runWriteCommandAction(project) {
            replaces.sortedByDescending { it.start }.forEach { document.replaceString(it.start, it.end, it.text) }
        }
    }
}
