package net.internetisalie.lunar.lang.psi.types.link

import com.intellij.util.io.DataInputOutputUtil
import com.intellij.util.io.IOUtil
import java.io.DataInput
import java.io.DataOutput

/** Writes and reads one term-table entry: a tag byte, then the fields, with each child as its entry number. */
internal object LuaSymTermCodec {
    const val TAG_PRIM = 0
    const val TAG_STR = 1
    const val TAG_UNKNOWN = 2
    const val TAG_TABLE_REF = 3
    const val TAG_FUNCTION_REF = 4
    const val TAG_VAR_REF = 5
    const val TAG_CLASS_REF = 6
    const val TAG_GENERIC = 7
    const val TAG_UNION = 8
    const val TAG_REQUIRE = 9
    const val TAG_GLOBAL = 10
    const val TAG_FIELD = 11
    const val TAG_INDEX = 12
    const val TAG_CALL = 13
    const val TAG_METHOD_CALL = 14
    const val TAG_CAPTURE = 15

    fun write(
        out: DataOutput,
        term: LuaSymType,
        indexOf: (LuaSymType) -> Int,
    ) {
        if (!writeLeaf(out, term)) writeComposite(out, term, indexOf)
    }

    private fun writeLeaf(
        out: DataOutput,
        term: LuaSymType,
    ): Boolean {
        when (term) {
            is LuaSymType.Prim -> tagged(out, TAG_PRIM).also { IOUtil.writeUTF(out, term.kind) }
            is LuaSymType.Str -> tagged(out, TAG_STR).also { IOUtil.writeUTF(out, term.value) }
            is LuaSymType.Unknown -> tagged(out, TAG_UNKNOWN).also { IOUtil.writeUTF(out, term.reason) }
            is LuaSymType.TableRef -> tagged(out, TAG_TABLE_REF).also { DataInputOutputUtil.writeINT(out, term.local) }
            is LuaSymType.FunctionRef ->
                tagged(
                    out,
                    TAG_FUNCTION_REF,
                ).also { DataInputOutputUtil.writeINT(out, term.local) }
            is LuaSymType.VarRef -> tagged(out, TAG_VAR_REF).also { DataInputOutputUtil.writeINT(out, term.local) }
            is LuaSymType.Generic -> tagged(out, TAG_GENERIC).also { writeScoped(out, term.name, term.scope) }
            is LuaSymType.Capture -> tagged(out, TAG_CAPTURE).also { writeScoped(out, term.name, term.scope) }
            is LuaSymType.Require -> tagged(out, TAG_REQUIRE).also { IOUtil.writeUTF(out, term.module) }
            is LuaSymType.Global -> tagged(out, TAG_GLOBAL).also { IOUtil.writeUTF(out, term.name) }
            else -> return false
        }
        return true
    }

    private fun writeComposite(
        out: DataOutput,
        term: LuaSymType,
        indexOf: (LuaSymType) -> Int,
    ) {
        when (term) {
            is LuaSymType.ClassRef -> {
                tagged(out, TAG_CLASS_REF)
                IOUtil.writeUTF(out, term.name)
                writeChildren(out, term.args, indexOf)
            }
            is LuaSymType.Union -> tagged(out, TAG_UNION).also { writeChildren(out, term.members, indexOf) }
            is LuaSymType.Field -> {
                tagged(out, TAG_FIELD)
                DataInputOutputUtil.writeINT(out, indexOf(term.base))
                IOUtil.writeUTF(out, term.name)
            }
            is LuaSymType.Index -> tagged(out, TAG_INDEX).also { DataInputOutputUtil.writeINT(out, indexOf(term.base)) }
            else -> writeCall(out, term, indexOf)
        }
    }

    private fun writeCall(
        out: DataOutput,
        term: LuaSymType,
        indexOf: (LuaSymType) -> Int,
    ) {
        when (term) {
            is LuaSymType.Call -> {
                tagged(out, TAG_CALL)
                DataInputOutputUtil.writeINT(out, indexOf(term.callee))
                writeChildren(out, term.args, indexOf)
                DataInputOutputUtil.writeINT(out, term.slot)
            }
            is LuaSymType.MethodCall -> {
                tagged(out, TAG_METHOD_CALL)
                DataInputOutputUtil.writeINT(out, indexOf(term.recv))
                IOUtil.writeUTF(out, term.name)
                writeChildren(out, term.args, indexOf)
                DataInputOutputUtil.writeINT(out, term.slot)
            }
            else -> error("leaf term written as composite: ${term::class.java.simpleName}")
        }
    }

    private fun tagged(
        out: DataOutput,
        tag: Int,
    ) = out.writeByte(tag)

    private fun writeChildren(
        out: DataOutput,
        children: List<LuaSymType>,
        indexOf: (LuaSymType) -> Int,
    ) {
        DataInputOutputUtil.writeINT(out, children.size)
        children.forEach { DataInputOutputUtil.writeINT(out, indexOf(it)) }
    }

    /** Reads one entry; each child number names an entry already in [decoded]. */
    fun read(
        input: DataInput,
        decoded: List<LuaSymType>,
    ): LuaSymType {
        val tag = input.readByte().toInt()
        return readLeaf(input, tag) ?: readComposite(input, tag, decoded)
    }

    private fun readLeaf(
        input: DataInput,
        tag: Int,
    ): LuaSymType? =
        when (tag) {
            TAG_PRIM -> LuaSymType.Prim(IOUtil.readUTF(input))
            TAG_STR -> LuaSymType.Str(IOUtil.readUTF(input))
            TAG_UNKNOWN -> LuaSymType.Unknown(IOUtil.readUTF(input))
            TAG_TABLE_REF -> LuaSymType.TableRef(DataInputOutputUtil.readINT(input))
            TAG_FUNCTION_REF -> LuaSymType.FunctionRef(DataInputOutputUtil.readINT(input))
            TAG_VAR_REF -> LuaSymType.VarRef(DataInputOutputUtil.readINT(input))
            TAG_GENERIC -> LuaSymType.Generic(IOUtil.readUTF(input), IOUtil.readUTF(input))
            TAG_CAPTURE -> LuaSymType.Capture(IOUtil.readUTF(input), IOUtil.readUTF(input))
            TAG_REQUIRE -> LuaSymType.Require(IOUtil.readUTF(input))
            TAG_GLOBAL -> LuaSymType.Global(IOUtil.readUTF(input))
            else -> null
        }

    private fun readComposite(
        input: DataInput,
        tag: Int,
        decoded: List<LuaSymType>,
    ): LuaSymType =
        when (tag) {
            TAG_CLASS_REF -> LuaSymType.ClassRef(IOUtil.readUTF(input), readChildren(input, decoded))
            TAG_UNION -> LuaSymType.Union(readChildren(input, decoded))
            TAG_FIELD -> LuaSymType.Field(child(input, decoded), IOUtil.readUTF(input))
            TAG_INDEX -> LuaSymType.Index(child(input, decoded))
            TAG_CALL ->
                LuaSymType.Call(
                    child(input, decoded),
                    readChildren(input, decoded),
                    DataInputOutputUtil.readINT(input),
                )
            TAG_METHOD_CALL -> {
                val recv = child(input, decoded)
                val name = IOUtil.readUTF(input)
                LuaSymType.MethodCall(recv, name, readChildren(input, decoded), DataInputOutputUtil.readINT(input))
            }
            else -> error("unknown term tag $tag")
        }

    private fun child(
        input: DataInput,
        decoded: List<LuaSymType>,
    ): LuaSymType = decoded[DataInputOutputUtil.readINT(input)]

    private fun readChildren(
        input: DataInput,
        decoded: List<LuaSymType>,
    ): List<LuaSymType> = List(DataInputOutputUtil.readINT(input)) { child(input, decoded) }

    private fun writeScoped(
        out: DataOutput,
        name: String,
        scope: String,
    ) {
        IOUtil.writeUTF(out, name)
        IOUtil.writeUTF(out, scope)
    }
}
