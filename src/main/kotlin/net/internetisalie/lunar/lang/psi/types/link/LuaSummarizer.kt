package net.internetisalie.lunar.lang.psi.types.link

import com.intellij.psi.PsiComment
import com.intellij.psi.PsiElement
import net.internetisalie.lunar.lang.psi.LuaBlock
import net.internetisalie.lunar.lang.psi.LuaFile
import net.internetisalie.lunar.luacats.lang.psi.LuaCatsComment

/**
 * Reads one file's PSI into a summary (design §3.2): one walk in source order, then the deferred I5 writes and
 * the bare tags, then the canonical form. It never calls the type manager, resolves a reference or reads an
 * index; the platform forbids index access inside an indexer, and resolution would make a summary depend on
 * other files. One instance per file.
 */
internal class LuaSummarizer {
    private val state = LuaWalkState()

    fun summarize(file: LuaFile): LuaFileSummary {
        walk(file)
        applyBareTags()
        applyPendingParts()
        return LuaCanonicalForm.of(state.raw)
    }

    /** The declarations of [file] with their paths, from the same walk that numbers them in a summary. */
    fun declarationsOf(file: LuaFile): List<Pair<String, PsiElement>> {
        walk(file)
        return state.declared
    }

    private fun walk(file: LuaFile) {
        val top = LuaWalkScope(null, null, emptyMap())
        var child = file.firstChild
        while (child != null) {
            when {
                child is LuaBlock -> state.statements.block(child, top)
                child is PsiComment || child is LuaCatsComment -> state.collect(child)
                LuaSummaryPsi.isSkipped(child) -> state.collectInError(child)
            }
            child = child.nextSibling
        }
    }

    /** A collected comment no site hosted: its `@class` names a table nobody holds, its `@alias` is recorded. */
    private fun applyBareTags() {
        state.collected.forEach { cats ->
            if (cats !in state.hosted &&
                cats.classTagList.isNotEmpty()
            ) {
                state.annotations.classTable(cats, null, emptyMap())
            }
            cats.aliasTagList.forEach { tag ->
                val name = tag.argName?.text ?: return@forEach
                state.raw.aliases[name] =
                    state.annotations.readArg(tag.argType, state.annotations.scopeOf(emptyMap(), null))
            }
        }
    }

    /** I5: a direct write rooted at `C` is a class part when the file has a `@class` head for `C`, else its patch. */
    private fun applyPendingParts() {
        state.pending.forEach { part ->
            if (part.name in state.classHeads) {
                state.writes.memberPart(part.name, part.key, part.function)
            } else {
                state.raw.patches += part.patch
            }
        }
    }
}
