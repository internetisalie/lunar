package net.internetisalie.lunar.type

import com.intellij.psi.PsiElement
import com.intellij.testFramework.fixtures.BasePlatformTestCase
import net.internetisalie.lunar.lang.psi.types.LuaAliasType
import net.internetisalie.lunar.lang.psi.types.LuaArrayType
import net.internetisalie.lunar.lang.psi.types.LuaClassType
import net.internetisalie.lunar.lang.psi.types.LuaFunctionType
import net.internetisalie.lunar.lang.psi.types.LuaGenericType
import net.internetisalie.lunar.lang.psi.types.LuaParameter
import net.internetisalie.lunar.lang.psi.types.LuaParameterizedType
import net.internetisalie.lunar.lang.psi.types.LuaPrimitiveType
import net.internetisalie.lunar.lang.psi.types.LuaTableLiteralType
import net.internetisalie.lunar.lang.psi.types.LuaType
import net.internetisalie.lunar.lang.psi.types.LuaTypeFingerprint
import net.internetisalie.lunar.lang.psi.types.LuaTypeMember
import net.internetisalie.lunar.lang.psi.types.LuaTypeReference
import net.internetisalie.lunar.lang.psi.types.LuaUnionType
import net.internetisalie.lunar.lang.psi.types.LuaVisibility

/** MAINT-67 TC 15: every component of a door answer reaches its digest, and equal answers share one. */
class LuaTypeFingerprintTest : BasePlatformTestCase() {
    private val context: PsiElement by lazy { myFixture.configureByText("ctx.lua", "local x = 1\n") }

    fun testStructurallyEqualAnswersShareADigest_TC15() {
        assertEquals(LuaTypeFingerprint.of(sample()), LuaTypeFingerprint.of(sample()))
        assertEquals(LuaTypeFingerprint.of(null), LuaTypeFingerprint.of(null))
        val numberOrString = LuaUnionType(linkedSetOf(LuaPrimitiveType.NUMBER, LuaPrimitiveType.STRING))
        val stringOrNumber = LuaUnionType(linkedSetOf(LuaPrimitiveType.STRING, LuaPrimitiveType.NUMBER))
        assertEquals("a union is a set", LuaTypeFingerprint.of(numberOrString), LuaTypeFingerprint.of(stringOrNumber))
    }

    fun testIdentifiersWhoseJavaHashesCollideDigestApart_TC15() {
        assertDiffer(
            "member key",
            LuaClassType("C", localMembers = members("id" to ref("number"))),
            LuaClassType(
                "C",
                localMembers =
                    members(
                        "jE" to ref("number"),
                    ),
            ),
        )
        assertDiffer("reference name", ref("Aa"), ref("BB"))
        assertDiffer("class name", LuaClassType("Aa"), LuaClassType("BB"))
        assertDiffer("primitive name", LuaPrimitiveType("ab"), LuaPrimitiveType("bC"))
    }

    fun testEveryClassComponentReachesTheDigest_TC15() {
        assertDiffer(
            "superTypes",
            LuaClassType("C", superTypes = listOf(ref("P1"))),
            LuaClassType("C", superTypes = listOf(ref("P2"))),
        )
        assertDiffer(
            "member type",
            LuaClassType("C", localMembers = members("n" to ref("number"))),
            LuaClassType(
                "C",
                localMembers =
                    members(
                        "n" to ref("string"),
                    ),
            ),
        )
        assertDiffer(
            "visibility",
            LuaClassType("C", localMembers = mapOf("n" to member("n", LuaVisibility.PRIVATE))),
            LuaClassType(
                "C",
                localMembers =
                    mapOf(
                        "n" to member("n"),
                    ),
            ),
        )
        assertDiffer(
            "description",
            LuaClassType("C", localMembers = mapOf("n" to member("n", description = "a"))),
            LuaClassType(
                "C",
                localMembers =
                    mapOf(
                        "n" to member("n"),
                    ),
            ),
        )
        assertDiffer(
            "typeParameters",
            LuaClassType("C", typeParameters = listOf(generic("T"), generic("U"))),
            LuaClassType("C", typeParameters = listOf(generic("U"), generic("T"))),
        )
        assertDiffer(
            "typeArguments",
            LuaClassType("C", typeArguments = listOf(ref("number"))),
            LuaClassType("C", typeArguments = listOf(ref("string"))),
        )
        assertDiffer(
            "template key",
            LuaClassType("C", methodTemplates = mapOf("a" to fn())),
            LuaClassType(
                "C",
                methodTemplates =
                    mapOf(
                        "b" to fn(),
                    ),
            ),
        )
        assertDiffer(
            "template value",
            LuaClassType("C", methodTemplates = mapOf("a" to fn())),
            LuaClassType(
                "C",
                methodTemplates =
                    mapOf(
                        "a" to fn(returns = ref("string")),
                    ),
            ),
        )
    }

    fun testEveryFunctionComponentReachesTheDigest_TC15() {
        assertDiffer(
            "parameter name",
            fn(parameter = LuaParameter("x", ref("number"))),
            fn(parameter = LuaParameter("y", ref("number"))),
        )
        assertDiffer(
            "parameter type",
            fn(parameter = LuaParameter("x", ref("number"))),
            fn(parameter = LuaParameter("x", ref("string"))),
        )
        assertDiffer(
            "optional",
            fn(parameter = LuaParameter("x", ref("number"), isOptional = true)),
            fn(parameter = LuaParameter("x", ref("number"))),
        )
        assertDiffer(
            "vararg",
            fn(parameter = LuaParameter("x", ref("number"), isVararg = true)),
            fn(parameter = LuaParameter("x", ref("number"))),
        )
        assertDiffer("returnType", fn(returns = ref("string")), fn())
        assertDiffer(
            "typeParameters",
            LuaFunctionType(xParam(), ref("number"), listOf(generic("T"))),
            LuaFunctionType(xParam(), ref("number")),
        )
        assertDiffer(
            "declaredSignature",
            LuaFunctionType(xParam(), ref("number"), declaredSignature = true),
            LuaFunctionType(xParam(), ref("number")),
        )
        assertDiffer(
            "implicitSelf",
            LuaFunctionType(xParam(), ref("number"), implicitSelf = true),
            LuaFunctionType(xParam(), ref("number")),
        )
        assertDiffer(
            "countsArguments",
            LuaFunctionType(xParam(), ref("number"), countsArguments = true),
            LuaFunctionType(xParam(), ref("number")),
        )
    }

    fun testEveryShapeComponentReachesTheDigest_TC15() {
        assertDiffer("alias name", LuaAliasType("A1", ref("number")), LuaAliasType("A2", ref("number")))
        assertDiffer("alias target", LuaAliasType("A1", ref("number")), LuaAliasType("A1", ref("string")))
        assertDiffer(
            "union arms",
            LuaUnionType(setOf(ref("number"), ref("nil"))),
            LuaUnionType(setOf(ref("string"), ref("nil"))),
        )
        assertDiffer("array element", LuaArrayType(ref("number")), LuaArrayType(ref("string")))
        assertDiffer("generic name", generic("T"), generic("U"))
        assertDiffer("generic bound", LuaGenericType("T", ref("number")), LuaGenericType("T", ref("string")))
        assertDiffer("generic capture", LuaGenericType("T", capture = true), generic("T"))
        assertDiffer(
            "parameterized base",
            LuaParameterizedType(ref("Box"), listOf(ref("number"))),
            LuaParameterizedType(ref("Bag"), listOf(ref("number"))),
        )
        assertDiffer(
            "parameterized arguments",
            LuaParameterizedType(ref("Box"), listOf(ref("number"))),
            LuaParameterizedType(ref("Box"), listOf(ref("string"))),
        )
        assertDiffer(
            "table members",
            LuaTableLiteralType(members("k" to ref("number"))),
            LuaTableLiteralType(
                members(
                    "k" to ref("string"),
                ),
            ),
        )
        assertDiffer("shape kind", LuaArrayType(ref("number")), LuaAliasType("number", ref("number")))
    }

    fun testASelfReferencingClassDigestsAndMatchesItsTwin_TC15() {
        assertEquals(LuaTypeFingerprint.of(selfReferencing()), LuaTypeFingerprint.of(selfReferencing()))
    }

    private fun assertDiffer(
        component: String,
        first: LuaType,
        second: LuaType,
    ) {
        assertFalse("$component must reach the digest", LuaTypeFingerprint.of(first) == LuaTypeFingerprint.of(second))
    }

    private fun sample(): LuaType =
        LuaClassType(
            "C",
            superTypes = listOf(ref("P1")),
            localMembers = members("n" to LuaUnionType(setOf(ref("number"), LuaArrayType(generic("T"))))),
            typeParameters = listOf(generic("T")),
            methodTemplates = mapOf("get" to fn(parameter = LuaParameter("x", generic("T")))),
        )

    private fun selfReferencing(): LuaType {
        val members = mutableMapOf<String, LuaTypeMember>()
        val node = LuaClassType("Node", localMembers = members)
        members["next"] = LuaTypeMember("next", node)
        return node
    }

    private fun fn(
        parameter: LuaParameter? = null,
        returns: LuaType = ref("number"),
    ): LuaFunctionType = LuaFunctionType(listOfNotNull(parameter), returns)

    private fun members(vararg entries: Pair<String, LuaType>): Map<String, LuaTypeMember> =
        entries.associate { (key, type) -> key to LuaTypeMember(key, type) }

    private fun member(
        name: String,
        visibility: LuaVisibility = LuaVisibility.PUBLIC,
        description: String? = null,
    ): LuaTypeMember = LuaTypeMember(name, ref("number"), visibility, description)

    private fun xParam(): List<LuaParameter> = listOf(LuaParameter("x", ref("number")))

    private fun generic(name: String): LuaGenericType = LuaGenericType(name)

    private fun ref(name: String): LuaType = LuaTypeReference(name, context)
}
