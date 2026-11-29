package net.internetisalie.lunar.lang.psi.types

import com.intellij.openapi.diagnostic.Logger
import java.nio.ByteBuffer
import java.security.MessageDigest
import java.util.Arrays
import java.util.IdentityHashMap
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicLong

/** MAINT-67 design §2.1 — the first 128 bits of the SHA-256 of a type-door answer's canonical encoding. */
data class LuaTypeDigest(
    val high: Long,
    val low: Long,
)

/**
 * MAINT-67 design §3.3 — a structural, PSI-free identity of a type-door answer. Every component is
 * written tagged and length-prefixed, maps in key order and union arms in digest order, so two
 * answers encode alike only when they are alike. No `hashCode()` is involved.
 */
object LuaTypeFingerprint {
    private val log = Logger.getInstance(LuaTypeFingerprint::class.java)
    private val opaqueSerial = AtomicLong()
    private val warnedOpaque: MutableSet<Class<*>> = ConcurrentHashMap.newKeySet()

    fun of(type: LuaType?): LuaTypeDigest {
        val bytes = ByteBuffer.wrap(Encoder(IdentityHashMap()).digestOf(type))
        return LuaTypeDigest(bytes.long, bytes.long)
    }

    private class Encoder(
        private val visiting: IdentityHashMap<LuaType, Int>,
    ) {
        private val digest = MessageDigest.getInstance("SHA-256")

        fun digestOf(type: LuaType?): ByteArray {
            optional(type)
            return digest.digest()
        }

        private fun optional(type: LuaType?) {
            if (type == null) tag(Tag.ABSENT) else encode(type)
        }

        private fun encode(type: LuaType) {
            val depth = visiting[type]
            if (depth != null) {
                tag(Tag.BACK_REFERENCE)
                count(depth)
                return
            }
            visiting[type] = visiting.size
            shape(type)
            visiting.remove(type)
        }

        private fun shape(type: LuaType) {
            when (type) {
                is LuaPrimitiveType -> named(Tag.PRIMITIVE, type.name)
                is LuaTypeReference -> named(Tag.REFERENCE, type.name)
                is LuaClassType -> classShape(type)
                is LuaFunctionType -> functionShape(type)
                is LuaAliasType -> aliasShape(type)
                is LuaUnionType -> unionShape(type)
                is LuaArrayType -> arrayShape(type)
                is LuaGenericType -> genericShape(type)
                is LuaParameterizedType -> parameterizedShape(type)
                is LuaTableLiteralType -> tableShape(type)
                else -> opaqueShape(type)
            }
        }

        private fun classShape(type: LuaClassType) {
            named(Tag.CLASS, type.name)
            types(type.superTypes)
            members(type.localMembers)
            types(type.typeParameters)
            types(type.typeArguments)
            count(type.methodTemplates.size)
            type.methodTemplates.entries.sortedBy { it.key }.forEach {
                text(it.key)
                encode(it.value)
            }
        }

        private fun functionShape(type: LuaFunctionType) {
            tag(Tag.FUNCTION)
            count(type.params.size)
            type.params.forEach { parameter(it) }
            encode(type.returnType)
            types(type.typeParameters)
            flag(type.declaredSignature)
            flag(type.implicitSelf)
            flag(type.countsArguments)
        }

        private fun parameter(parameter: LuaParameter) {
            text(parameter.name)
            encode(parameter.type)
            flag(parameter.isOptional)
            flag(parameter.isVararg)
        }

        private fun aliasShape(type: LuaAliasType) {
            named(Tag.ALIAS, type.name)
            encode(type.targetType)
        }

        private fun unionShape(type: LuaUnionType) {
            tag(Tag.UNION)
            val arms =
                type.types.map { Encoder(visiting).digestOf(it) }.sortedWith {
                    a,
                    b,
                    ->
                    Arrays.compareUnsigned(a, b)
                }
            count(arms.size)
            arms.forEach { digest.update(it) }
        }

        private fun arrayShape(type: LuaArrayType) {
            tag(Tag.ARRAY)
            encode(type.elementType)
        }

        private fun genericShape(type: LuaGenericType) {
            named(Tag.GENERIC, type.name)
            optional(type.bound)
            flag(type.capture)
        }

        private fun parameterizedShape(type: LuaParameterizedType) {
            tag(Tag.PARAMETERIZED)
            encode(type.baseType)
            types(type.arguments)
        }

        private fun tableShape(type: LuaTableLiteralType) {
            tag(Tag.TABLE)
            members(type.localMembers)
        }

        /** An implementation this encoding does not know never matches, so its reader always rebuilds. */
        private fun opaqueShape(type: LuaType) {
            if (warnedOpaque.add(type.javaClass)) log.warn("no encoding for ${type.javaClass.name}")
            tag(Tag.OPAQUE)
            digest.update(ByteBuffer.allocate(Long.SIZE_BYTES).putLong(opaqueSerial.incrementAndGet()).array())
        }

        private fun members(members: Map<String, LuaTypeMember>) {
            count(members.size)
            members.entries.sortedBy { it.key }.forEach { (key, member) ->
                text(key)
                encode(member.type)
                text(member.visibility.name)
                optionalText(member.description)
            }
        }

        private fun types(types: List<LuaType>) {
            count(types.size)
            types.forEach { encode(it) }
        }

        private fun named(
            kind: Tag,
            name: String,
        ) {
            tag(kind)
            text(name)
        }

        private fun optionalText(value: String?) {
            if (value == null) tag(Tag.ABSENT) else text(value)
        }

        private fun text(value: String) {
            tag(Tag.TEXT)
            val bytes = value.toByteArray(Charsets.UTF_8)
            count(bytes.size)
            digest.update(bytes)
        }

        private fun count(value: Int) {
            digest.update(ByteBuffer.allocate(Int.SIZE_BYTES).putInt(value).array())
        }

        private fun flag(value: Boolean) {
            digest.update((if (value) 1 else 0).toByte())
        }

        private fun tag(tag: Tag) {
            digest.update(tag.ordinal.toByte())
        }
    }

    private enum class Tag {
        ABSENT,
        BACK_REFERENCE,
        TEXT,
        PRIMITIVE,
        REFERENCE,
        CLASS,
        FUNCTION,
        ALIAS,
        UNION,
        ARRAY,
        GENERIC,
        PARAMETERIZED,
        TABLE,
        OPAQUE,
    }
}
