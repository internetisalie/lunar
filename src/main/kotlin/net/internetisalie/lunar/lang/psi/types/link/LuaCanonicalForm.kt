package net.internetisalie.lunar.lang.psi.types.link

import java.io.ByteArrayOutputStream
import java.io.DataOutputStream
import java.nio.ByteBuffer
import java.util.IdentityHashMap

/**
 * Design §3.1 Canonical form: keeps only what the roots reach, numbers tables, functions and variables by
 * first visit of a depth-first walk of the roots, and builds the hash-consed, post-order term table, so
 * the result depends on what the file says and not on where it says it.
 */
internal object LuaCanonicalForm {
    fun of(raw: LuaRawSummary): LuaFileSummary = Numbering(raw).build()

    private class Numbering(
        private val raw: LuaRawSummary,
    ) {
        private val terms = ArrayList<LuaSymType>()
        private val entryOf = IdentityHashMap<LuaSymType, Int>()
        private val rawMemo = IdentityHashMap<LuaSymType, Int>()
        private val consed = HashMap<ByteBuffer, Int>()
        private val tableIds = IntArray(raw.tables.size) { -1 }
        private val functionIds = IntArray(raw.functions.size) { -1 }
        private val varIds = IntArray(raw.vars.size) { -1 }
        private val tables = ArrayList<LuaSymTable?>()
        private val tableOffsets = ArrayList<Int>()
        private val fieldOffsets = ArrayList<IntArray>()
        private val functions = ArrayList<LuaSymFunction?>()
        private val functionOffsets = ArrayList<Int>()
        private val vars = ArrayList<List<LuaSymType>?>()

        fun build(): LuaFileSummary {
            val export = term(unionOf(raw.export))
            val globals = raw.globals.toSortedMap().mapValues { term(LuaSymType.VarRef(it.value)) }
            val classParts = raw.classParts.toSortedMap().mapValues { (_, parts) -> parts.map(::tableId) }
            val aliases = raw.aliases.toSortedMap().mapValues { term(it.value) }
            val patches = raw.patches.map { LuaSummaryPatch(patchRoot(it.root), it.path, term(it.value)) }
            val declarations = raw.declarations.toSortedMap().mapValues { term(it.value) }
            return LuaFileSummary(
                export,
                globals,
                classParts,
                raw.classGenerics.toSortedMap(),
                aliases,
                patches,
                declarations,
                vars.map { requireNotNull(it) },
                tables.map { requireNotNull(it) },
                functions.map { requireNotNull(it) },
                terms,
                LuaSummaryLocations(tableOffsets.toIntArray(), functionOffsets.toIntArray(), fieldOffsets),
            )
        }

        /** A patch root stays the `Global` hole it names, even where the file declares it later: the key `pg:` is built from it. */
        private fun patchRoot(root: LuaSymType): LuaSymType =
            if (root is LuaSymType.Global) terms[add(root)] else term(root)

        private fun unionOf(members: List<LuaSymType>): LuaSymType = members.singleOrNull() ?: LuaSymType.Union(members)

        private fun term(t: LuaSymType): LuaSymType = terms[intern(t)]

        private fun intern(t: LuaSymType): Int {
            rawMemo[t]?.let { return it }
            return build(t).also { rawMemo[t] = it }
        }

        private fun build(t: LuaSymType): Int =
            when (t) {
                is LuaSymType.Global -> raw.globals[t.name]?.let { intern(LuaSymType.VarRef(it)) } ?: add(t)
                is LuaSymType.TableRef -> add(LuaSymType.TableRef(tableId(t.local)))
                is LuaSymType.FunctionRef -> add(LuaSymType.FunctionRef(functionId(t.local)))
                is LuaSymType.VarRef -> add(LuaSymType.VarRef(varId(t.local)))
                is LuaSymType.Union -> internUnion(t)
                else -> buildComposite(t)
            }

        private fun buildComposite(t: LuaSymType): Int =
            when (t) {
                is LuaSymType.ClassRef -> add(LuaSymType.ClassRef(t.name, t.args.map(::term)))
                is LuaSymType.Field -> add(LuaSymType.Field(term(t.base), t.name))
                is LuaSymType.Index -> add(LuaSymType.Index(term(t.base)))
                is LuaSymType.Call -> add(LuaSymType.Call(term(t.callee), t.args.map(::term), t.slot))
                is LuaSymType.MethodCall -> {
                    val recv = term(t.recv)
                    add(LuaSymType.MethodCall(recv, t.name, t.args.map(::term), t.slot))
                }
                is LuaSymType.Generic -> add(LuaSymType.Generic(t.name, canonicalScope(t.scope)))
                is LuaSymType.Capture -> add(LuaSymType.Capture(t.name, canonicalScope(t.scope)))
                else -> add(t)
            }

        /** A function scope names the raw function; the summary's scope names its canonical id. */
        private fun canonicalScope(scope: String): String =
            functionOfScope(scope)?.let { functionScope(functionId(it)) } ?: scope

        /** Flattens nested unions, drops members whose entry repeats an earlier one, keeps first-occurrence order. */
        private fun internUnion(t: LuaSymType.Union): Int {
            val members = LinkedHashSet<Int>()
            t.members.forEach { member ->
                val entry = intern(member)
                val canonical = terms[entry]
                if (canonical is LuaSymType.Union) {
                    canonical.members.forEach { members += entryOf.getValue(it) }
                } else {
                    members +=
                        entry
                }
            }
            return when (members.size) {
                0 -> add(LuaSymType.Prim("nil"))
                1 -> members.first()
                else -> add(LuaSymType.Union(members.map { terms[it] }))
            }
        }

        private fun add(term: LuaSymType): Int {
            val bytes = ByteArrayOutputStream()
            val out = DataOutputStream(bytes)
            LuaSymTermCodec.write(out, term) { entryOf.getValue(it) }
            out.flush()
            return consed.getOrPut(ByteBuffer.wrap(bytes.toByteArray())) {
                terms += term
                entryOf[term] = terms.size - 1
                terms.size - 1
            }
        }

        /** Gives the node its id before visiting its contents, so a cycle through it ends. */
        private fun tableId(rawIndex: Int): Int {
            if (tableIds[rawIndex] >= 0) return tableIds[rawIndex]
            val id = tables.size
            tableIds[rawIndex] = id
            tables += null
            val source = raw.tables[rawIndex]
            tableOffsets += source.offset
            fieldOffsets += fieldOffsetsOf(source)
            tables[id] = tableOf(id, source)
            return id
        }

        /** Each declared field's tag offset plus one, in sorted name order; 0 where no tag declared it. */
        private fun fieldOffsetsOf(source: LuaRawTable): IntArray {
            val names = source.declared.sorted()
            return IntArray(names.size) { (source.declaredAt[names[it]] ?: -1) + 1 }
        }

        private fun tableOf(
            id: Int,
            source: LuaRawTable,
        ): LuaSymTable {
            val fields = LinkedHashMap<String, LuaSymType>()
            source.fields.toSortedMap().forEach { (name, writes) -> fields[name] = term(unionOf(writes)) }
            val bases = source.bases.map(::term)
            val indexValue = if (source.index.isEmpty()) null else term(unionOf(source.index))
            return LuaSymTable(
                id,
                source.className,
                fields,
                bases,
                indexValue,
                source.nameFromBase,
                source.methodPart,
                source.declared.toSortedSet(),
            )
        }

        private fun functionId(rawIndex: Int): Int {
            if (functionIds[rawIndex] >= 0) return functionIds[rawIndex]
            val id = functions.size
            functionIds[rawIndex] = id
            functions += null
            val source = raw.functions[rawIndex]
            functionOffsets += source.offset
            functions[id] = functionOf(id, source)
            return id
        }

        private fun functionOf(
            id: Int,
            source: LuaRawFunction,
        ): LuaSymFunction {
            val params = source.params.map { LuaSymParam(it.name, it.type?.let(::term), it.optional) }
            val declared = source.declaredReturns?.map(::term)
            val inferred = source.inferred.map { term(unionOf(it)) }
            return LuaSymFunction(
                id,
                source.generics,
                params,
                declared,
                inferred,
                source.declaredSignature,
                source.implicitSelf,
                source.paramTagged,
                source.bounds.map { it?.let(::term) },
            )
        }

        private fun varId(rawIndex: Int): Int {
            if (varIds[rawIndex] >= 0) return varIds[rawIndex]
            val id = vars.size
            varIds[rawIndex] = id
            vars += null
            vars[id] = raw.vars[rawIndex].writes.map(::term)
            return id
        }
    }
}
