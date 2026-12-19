package net.internetisalie.lunar.run

import com.intellij.openapi.diagnostic.logger
import com.intellij.openapi.project.Project
import com.intellij.openapi.vfs.VirtualFile
import com.intellij.psi.PsiFile
import com.intellij.psi.util.PsiTreeUtil
import net.internetisalie.lunar.lang.psi.*

class LuaRemoteStack(
    stack: LuaTable?,
    resolver: LuaFrameResolver = LuaFrameResolver.identity(null),
) {
    val entries: List<LuaRemoteStackEntry> =
        stack?.indexed?.mapNotNull {
            it.checkTable()?.let { table -> LuaRemoteStackEntry(table, resolver) }
        } ?: emptyList()

    companion object {
        fun create(
            project: Project,
            text: String,
        ): LuaRemoteStack = LuaRemoteStack(LuaDebugValueParser.parseChunk(project, text))

        fun create(
            project: Project,
            text: String,
            resolver: LuaFrameResolver,
        ): LuaRemoteStack = LuaRemoteStack(LuaDebugValueParser.parseChunk(project, text), resolver)

        fun create(file: PsiFile): LuaRemoteStack = LuaRemoteStack(LuaDebugValueParser.parseFile(file))
    }
}

// { {frame}, {locals}, {upvalues} }
class LuaRemoteStackEntry(
    private val stackEntryTable: LuaTable,
    private val resolver: LuaFrameResolver,
) {
    // { "c", "stack.lua", 3, 5, "Lua", "local", "/home/mini/Documents/src/lua/test/stack.lua" }
    val frame: LuaRemoteStackFrame
        get() = LuaRemoteStackFrame(stackEntryTable.indexed.get(0).checkTable(), resolver)

    // { f = { 3, "3" } }
    val locals: LuaRemoteScope
        get() = LuaRemoteScope(stackEntryTable.indexed.get(1).checkTable())

    // { d = { 1, "1" }, e = { 2, "2" }, _ENV = { {...}, "table: 0x5e930bee3c50" } }
    val upvalues: LuaRemoteScope
        get() = LuaRemoteScope(stackEntryTable.indexed.get(2).checkTable())
}

// { "c", "stack.lua", 3, 5, "Lua", "local", "/home/mini/Documents/src/lua/test/stack.lua" }
// { "b", "stack.lua", 2, 6, "Lua", "local", "/home/mini/Documents/src/lua/test/stack.lua" }
// { "a", "stack.lua", 1, 8, "Lua", "local", "/home/mini/Documents/src/lua/test/stack.lua" }
// { nil, "stack.lua", 0, 10, "main", "", "/home/mini/Documents/src/lua/test/stack.lua" }
// { nil, "=[C]", -1, -1, "C", "", "[C]" }
class LuaRemoteStackFrame(
    private val stackFrameTable: LuaTable?,
    private val resolver: LuaFrameResolver,
) {
    val name: String
        get() = stackFrameTable?.getByIndex(0)?.stringValue ?: ""

    /** Field 2: the chunk name with `BASEDIR` stripped. Untruncated, so frames resolve from it. */
    val file: String
        get() = stackFrameTable?.getByIndex(1)?.stringValue ?: "unknown"

    val index: Int
        get() = stackFrameTable?.getByIndex(2)?.numberValue?.toInt() ?: 0

    val line: Int
        get() = stackFrameTable?.getByIndex(3)?.numberValue?.toInt() ?: 0

    /** Field 7: Lua's `short_src`, capped at `LUA_IDSIZE` and `...`-truncated; not used to resolve. */
    val path: String
        get() = stackFrameTable?.getByIndex(6)?.stringValue ?: ""

    val virtualFile: VirtualFile? by lazy { resolver.resolve(file) }
}

class LuaRemoteScope(
    private val scopeTable: LuaTable?,
) {
    val variables: List<LuaRemoteVariable>
        get() = scopeTable?.pairs()?.map { field -> LuaRemoteVariable(field) } ?: emptyList()

    fun getVariable(name: String): LuaRemoteVariable? {
        val field = scopeTable?.getByName(name) ?: return null
        return LuaRemoteVariable(field)
    }
}

class LuaRemoteVariable(
    private val variableField: Pair<LuaValue, LuaValue>,
) {
    val name: String
        get() = variableField.first.stringValue ?: "anonymous"
    val value: LuaValue
        get() = variableField.second.checkTable()?.getByIndex(0) ?: LuaValue.NONE

    val displayValue: String?
        get() =
            variableField.second
                .checkTable()
                ?.getByIndex(1)
                ?.stringValue
}

object LuaRemoteResultFactory {
    private val log = logger<LuaRemoteResultFactory>()

    fun create(file: PsiFile): LuaValue {
        if (file !is LuaFile) return LuaValue.NONE

        val variables = mutableMapOf<String, LuaValue>()
        val wrapper =
            PsiTreeUtil.findChildOfType(file, LuaDoStatement::class.java)
                ?: return LuaValue.NONE
        val wrapperBlock = wrapper.block ?: return LuaValue.NONE

        for (statement in wrapperBlock.statementList) {
            when (statement) {
                is LuaLocalVarDecl -> {
                    for ((index, attName) in statement.attNameList.withIndex()) {
                        val name = attName.nameRef.text
                        val psiValue = statement.exprList?.exprList?.getOrNull(index) ?: continue
                        variables[name] = LuaValue(psiValue)
                    }
                }

                is LuaAssignmentStatement -> {
                }

                is LuaFinalStatement -> {
                    val varName =
                        statement.exprList
                            ?.exprList
                            ?.getOrNull(0)
                            ?.text ?: continue
                    return variables[varName] ?: LuaValue.NONE
                }
            }
        }

        // missing return statement
        return LuaValue.NONE
    }
}
