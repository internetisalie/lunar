package net.internetisalie.lunar.lang.types

import com.intellij.openapi.application.runReadAction
import com.intellij.psi.PsiFile
import com.intellij.testFramework.runInEdtAndWait
import net.internetisalie.lunar.BaseDocumentTest
import net.internetisalie.lunar.lang.psi.types.LuaClassType
import net.internetisalie.lunar.lang.psi.types.LuaGraphType
import net.internetisalie.lunar.lang.psi.types.LuaTypeGraph
import net.internetisalie.lunar.lang.psi.types.LuaTypeManager
import net.internetisalie.lunar.lang.psi.types.ValueNode
import net.internetisalie.lunar.lang.psi.types.VariableNode
import org.junit.jupiter.api.Test
import java.util.Collections
import java.util.IdentityHashMap
import kotlin.test.assertEquals
import kotlin.test.assertNotSame
import kotlin.test.assertSame
import kotlin.test.assertTrue

/** BUG-96 Part 3: one class conversion per graph, read through per-annotation overlays. */
class LuaSharedClassConversionTest : BaseDocumentTest() {
    @Test
    fun aClassIsConvertedOncePerGraph() {
        withClasses { graph, box, _ ->
            LuaGraphType.fromLuaType(box, graph)
            val before = graph.nodes.size
            LuaGraphType.fromLuaType(box, graph)
            val added = graph.nodes.size - before
            assertTrue(added < INNER_FIELDS, "a further conversion of Box added $added nodes")
        }
    }

    @Test
    fun eachAnnotationOwnsItsMemberNodes() {
        withClasses { graph, box, _ ->
            val first = table(LuaGraphType.fromLuaType(box, graph))
            val second = table(LuaGraphType.fromLuaType(box, graph))
            assertNotSame(first, second)
            assertNotSame(member(first, "inner"), member(second, "inner"))
            assertSame(declaredWrite(member(first, "inner")), declaredWrite(member(second, "inner")))
        }
    }

    @Test
    fun anEdgeIntoTheSharedStructureMeetsAClone() {
        withClasses { graph, box, anchor ->
            val overlay = table(LuaGraphType.fromLuaType(box, graph))
            val inner = table(declaredWrite(member(overlay, "inner")))
            val shared = member(inner, "f1")
            val declared = shared.upSet.toList()
            graph.addEdge(graph.value(anchor, LuaGraphType.String), shared)
            assertEquals(declared, shared.upSet.toList())
        }
    }

    @Test
    fun eachOverlayOwnsItsDeclaredParameters() {
        withClass(OBJECT_METHODS, "ObjectMethods") { graph, methods, _ ->
            val parameters = (1..3).map { insertParameter(table(LuaGraphType.fromLuaType(methods, graph))) }
            val distinct =
                Collections
                    .newSetFromMap(
                        IdentityHashMap<VariableNode, Boolean>(),
                    ).apply { addAll(parameters) }
            assertEquals(3, distinct.size, "the overlays share a declared parameter node")
            parameters.forEach { assertEquals("Object", table(declaredWrite(it)).className) }
        }
    }

    @Test
    fun anOverlayParameterKeepsItsDeclaredTypeWhenTheCanonicalOneIsClustered() {
        withClass(OBJECT_METHODS, "Holder") { graph, holder, file ->
            val early = graph.variable(file)
            early.upSet.add(graph.value(file, LuaGraphType.String))
            val canonicalMethods =
                table(declaredWrite(member(table(LuaGraphType.fromLuaType(holder, graph)), "methods")))
            val canonicalParameter = insertParameter(canonicalMethods)
            graph.addEdge(early, canonicalParameter)
            graph.addEdge(canonicalParameter, early)
            assertEquals(
                LuaGraphType.String,
                declaredWrite(canonicalParameter),
                "the canonical parameter is not clustered under early",
            )
            val methods = LuaTypeManager.getInstance(project()).resolveType("ObjectMethods", file) as LuaClassType
            val overlayParameter = insertParameter(table(LuaGraphType.fromLuaType(methods, graph)))
            assertEquals("Object", (declaredWrite(overlayParameter) as? LuaGraphType.Table)?.className)
        }
    }

    private fun withClasses(body: (LuaTypeGraph, LuaClassType, PsiFile) -> Unit) = withClass(CLASSES, "Box", body)

    private fun withClass(
        text: String,
        className: String,
        body: (LuaTypeGraph, LuaClassType, PsiFile) -> Unit,
    ) {
        runInEdtAndWait {
            val file = myFixture.configureByText("classes.lua", text)
            runReadAction {
                val classType = LuaTypeManager.getInstance(project()).resolveType(className, file) as LuaClassType
                val graph = LuaTypeGraph()
                graph.variable(file)
                body(graph, classType, file)
            }
        }
    }

    private fun project() = myFixture.project

    private fun table(type: LuaGraphType): LuaGraphType.Table = type as LuaGraphType.Table

    private fun member(
        table: LuaGraphType.Table,
        name: String,
    ): VariableNode = checkNotNull(table.localMembers[name]) { "no member $name" }

    private fun declaredWrite(node: VariableNode): LuaGraphType = (node.upSet.first() as ValueNode).write

    private fun insertParameter(methods: LuaGraphType.Table): VariableNode {
        val insert = declaredWrite(member(methods, "_insert"))
        val function = checkNotNull(insert as? LuaGraphType.Function) { "_insert is ${insert.displayName()}" }
        return function.params[0].node
    }

    private companion object {
        const val INNER_FIELDS = 60

        val CLASSES =
            buildString {
                append("---@class Inner\n")
                (1..INNER_FIELDS).forEach { append("---@field f$it integer\n") }
                append("local Inner = {}\n\n---@class Box\n---@field inner Inner\nlocal Box = {}\n")
            }

        val OBJECT_METHODS =
            """
            ---@class Object
            ---@field id integer

            ---@class ObjectMethods
            local methods = {}

            ---@param new_object Object
            ---@param relative_object Object?
            function methods:_insert(new_object, relative_object)
            end

            ---@class Holder
            ---@field methods ObjectMethods
            local Holder = {}
            """.trimIndent() + "\n"
    }
}
