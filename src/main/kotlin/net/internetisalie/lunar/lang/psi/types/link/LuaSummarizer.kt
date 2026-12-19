package net.internetisalie.lunar.lang.psi.types.link

import com.intellij.psi.PsiComment
import com.intellij.psi.PsiElement
import net.internetisalie.lunar.lang.psi.LuaBlock
import net.internetisalie.lunar.lang.psi.LuaFile
import net.internetisalie.lunar.luacats.lang.psi.LuaCatsComment
import net.internetisalie.lunar.luacats.lang.psi.LuaCatsDeclarations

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
        keepFirstClassWrites()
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
                adoptGlobalFields(cats, state.table(state.annotations.classTable(cats, null, emptyMap())))
            }
            cats.aliasTagList.forEach { tag ->
                val name = tag.argName?.text ?: return@forEach
                state.raw.aliases[name] =
                    state.annotations.readArg(tag.argType, state.annotations.scopeOf(emptyMap(), null))
            }
        }
    }

    /**
     * BUG-152: a bare `@class C` holds the fields the file writes into its global `C`'s tables, as a tag hosted on
     * `C = {}` does, and as the recursive engine's unhosted class reads `C.x = v` and `function C.f()` in its own
     * file; a `@field` still wins, and the global's own value is unchanged.
     */
    private fun adoptGlobalFields(
        cats: LuaCatsComment,
        table: LuaRawTable,
    ) {
        val variable = state.raw.globals[LuaCatsDeclarations.classHeadName(cats.classTagList.first())] ?: return
        state.writes.tablesOf(LuaSymType.VarRef(variable)).forEach { global ->
            global.fields.forEach { (key, writes) ->
                if (key !in table.declared) table.field(key) += writes
                if (key in global.declared) table.declared += key
            }
        }
    }

    /**
     * BUG-162: a class table's undeclared field is its first write in source order, a method's `self` writes
     * included, as the recursive engine's class door keeps the first (design §3.2 I5).
     */
    private fun keepFirstClassWrites() {
        state.raw.tables.filter { it.className != null }.forEach { table ->
            table.fields.values.forEach { writes -> if (writes.size > 1) writes.subList(1, writes.size).clear() }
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
