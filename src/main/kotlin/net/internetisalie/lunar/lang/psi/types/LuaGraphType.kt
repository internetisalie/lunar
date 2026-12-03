package net.internetisalie.lunar.lang.psi.types

import com.intellij.psi.PsiElement

/**
 * Graph-internal type representation. Not exposed outside the inference engine.
 * IDE consumers always receive [LuaType] via [LuaTypes.getValueType].
 *
 * Phase 1 includes only primitive heads and the lattice sentinels (ANY, UNDEFINED).
 * FunctionType, TableType, DisjunctionType etc. are stubs for later phases.
 *
 * See: docs/requirements/spec/type/design/phase-1-api-contracts.md §2
 */
sealed class LuaGraphType {
    /** ⊤ (top type). Every value is assignable to ANY. */
    data object Any : LuaGraphType()

    /**
     * ⊥ (bottom type). UNDEFINED is assignable to every type. No information: nothing has been
     * inferred. Beside other union members it means the engine cannot tell, and becomes `Any`
     * ([LuaTypeAlgebra.canonicalize]).
     */
    data object Undefined : LuaGraphType()

    data object Nil : LuaGraphType()

    data object Boolean : LuaGraphType()

    data object Number : LuaGraphType()

    data object String : LuaGraphType()

    data class Function(
        val params: List<Parameter>,
        val returns: List<VariableNode>,
        /**
         * True when [params] describes a signature a user *declared* — `---@param` tags, a `fun(...)`
         * annotation, a stub — rather than one the engine read off a bare parameter list.
         *
         * Lua adjusts arguments to parameters: missing ones become `nil`, extra ones are discarded
         * (Reference Manual §3.4.10). So `function f(a, b)` does **not** say that `b` is required —
         * only `---@param b T` (without `?`) does. Treating the bare list as a requirement made the
         * engine claim what it cannot know, which is BUG-419's thesis; measured, it was **629 of the
         * 714** emissions the assignability inspection still produced across the four corpus members.
         * `cfg/tomorrow.lua` alone accounted for 157, every one against a `local function H(c, bg)`
         * whose own first body line is `local bg = bg and H(bg) or {255, 255, 255}`.
         *
         * Consulted by arity checking only. Assignability of the *parameter types* is unaffected —
         * that already routes through `reportIncompatible`'s `declaredDemand` gate.
         */
        val declaredSignature: kotlin.Boolean = false,
        /**
         * True when [params] leaves out a receiver that Lua passes first, because the function was
         * declared with `:` (a value) or the call was written with `:` (a demand). [LuaTypeGraph]
         * aligns a value with a demand by this flag (BUG-8).
         */
        val implicitSelf: kotlin.Boolean = false,
        /**
         * True for the bare `function` type, which names any function and says nothing about its
         * parameters (BUG-15). An empty [params] cannot say that: `fun()`, a call with no arguments
         * and `function() end` all have one too, and each of those does mean zero.
         */
        val anySignature: kotlin.Boolean = false,
        /** See [LuaFunctionType.countsArguments]; carried across files, read by no type check (BUG-38). */
        val countsArguments: kotlin.Boolean = false,
        /**
         * True for a call demand whose last argument is `...` or a call, which supplies any number of
         * values: [params] then holds a lower bound, so the call is never *Too few arguments* (BUG-81).
         */
        val openEnded: kotlin.Boolean = false,
    ) : LuaGraphType() {
        data class Parameter(
            val node: VariableNode,
            val name: kotlin.String? = null,
            val isOptional: kotlin.Boolean = false,
            val isVararg: kotlin.Boolean = false,
        )

        companion object {
            /** The bare `function` type: see [anySignature]. */
            fun bare(): Function = Function(emptyList(), emptyList(), anySignature = true)
        }
    }

    data class Table(
        val className: kotlin.String? = null,
        val localMembers: Map<kotlin.String, VariableNode> = emptyMap(),
        val superTypes: List<LuaGraphType> = emptyList(),
        val isExact: kotlin.Boolean = false,
        /**
         * Metamethod names this table's metatable defines (`__add`, `__concat`, `__len`, …), which
         * is what lets it satisfy an operator position — see [Trait].
         *
         * Separate from [localMembers] because a metamethod is not a member *of this table*: it
         * lives on the metatable, which `setmetatable` is the only thing that establishes. Merging
         * them would make `t.__add` complete on the instance, which is not what Lua exposes.
         *
         * **That is the intent, and on the `@class` path it is not what the code does** (COMP-09-05).
         * A `---@class V` declaring `__add` has always completed it on the instance, because
         * [Companion.canonicalClass] copies every member into [localMembers] — measured, `v.` offers
         * `[__add, len, x]` and `v:` offers `[len]`. COMP-09-05 makes that member reach this set
         * *as well*, so the operator position sees it; it deliberately does **not** remove it from
         * [localMembers], because that would change what completion offers, which is a behaviour
         * change no phase of COMP-09 authorised. The gap between this paragraph and that path is
         * recorded rather than quietly inherited — design §4.7.
         */
        val metamethods: Set<kotlin.String> = emptySet(),
    ) : LuaGraphType() {
        /**
         * The positional entries of a table constructor (`{ "a", "b" }`), in order (BUG-481).
         *
         * Deliberately outside the primary constructor, so they take no part in equality: the many
         * sites that rebuild a table, and the union that dedupes `{}` against `{}`, must not start
         * telling constructors apart. The one consumer, [LuaTypeGraph]'s array arm, therefore must
         * not memoise on equality.
         */
        var positional: List<VariableNode> = emptyList()
            private set

        /**
         * True for a constructor literal with no `[expr] = v` key, whose slot this engine cannot
         * place. Only such a table can be judged against an [Array] demand; any other table keeps
         * being reported as it always was.
         */
        var arrayShaped: kotlin.Boolean = false
            private set

        /** Records a constructor literal's entries on this freshly built table. */
        fun asConstructor(
            positional: List<VariableNode>,
            arrayShaped: kotlin.Boolean,
        ): Table {
            this.positional = positional
            this.arrayShaped = arrayShaped
            return this
        }
    }

    data class Union(
        val types: Set<LuaGraphType>,
    ) : LuaGraphType() {
        companion object {
            /** Builds a canonical union (flattened, simplified, deduped, sorted, collapsed). */
            fun create(members: Collection<LuaGraphType>): LuaGraphType = LuaTypeAlgebra.canonicalize(members)
        }
    }

    data class Array(
        val elementType: LuaGraphType,
    ) : LuaGraphType()

    data class Generic(
        val name: kotlin.String,
        val bound: LuaGraphType? = null,
        val capture: kotlin.Boolean = false,
    ) : LuaGraphType()

    /**
     * A **demand-only** type: what an operator POSITION requires its operand to be able to *do*,
     * rather than what it must *be* (BUG-423).
     *
     * `visitBinOpExpr` used to demand exactly [Number] at arithmetic and exactly [String] at `..`.
     * Lua coerces between the two at both — `"10" + 5` is 15, `1 .. "x"` is `"1x"`, measured
     * identical on 5.0.3, 5.4.7 and 5.5.0 — so the engine rejected legal code, 661 times on one
     * corpus member alone.
     *
     * **A trait must never surface through inference.** Widening the demand type to a plain
     * `number | string` union was tried and reverted, because the demand does double duty: it
     * constrains the operand *and* it feeds [VariableElement.resolveRead], so every
     * `function double(n) return n * 2 end` started hinting `n : number | string`. [inferredAs] is
     * how that is avoided — the checker sees the trait, inference only ever sees the primitive.
     * The type-engine design called for exactly this and named it "as use-type heads".
     *
     * **The metamethod arm (BUG-424)** is [metamethods]: in Lua an operand also satisfies these
     * positions by carrying the matching metamethod, so a table with `__add` is arithmetic-capable
     * however un-numeric it looks. It could only be built once BUG-426 made `setmetatable` with a
     * named metatable produce a typed table — before that there was nothing for it to consult, and
     * no fixture that could tell a working arm from a broken one.
     *
     * It is deliberately per-TRAIT rather than per-operator: a table defining only `__add` also
     * satisfies `*` here. Modelling that precisely needs a demand per operator, and the imprecision
     * errs toward accepting — the posture BUG-419 chose.
     *
     * **Do not add bitwise operators to [Numberable].** They are the one position whose admitted set
     * changes across supported levels: string coercion works up to 5.3 and was removed from the core
     * in 5.4 (manual §8.1), so sharing this trait would silently accept `"10" | 1` where it errors.
     * Lunar constrains bitwise operands not at all today, so it cannot currently get this wrong.
     */
    sealed class Trait : LuaGraphType() {
        /** Operand types the position accepts outright, by Lua's own coercion rules. */
        abstract val admits: Set<LuaGraphType>

        /** Metamethods that let a table satisfy the position regardless of [admits]. */
        abstract val metamethods: Set<kotlin.String>

        /** What inference reports for a variable constrained here. Never the trait itself. */
        abstract val inferredAs: LuaGraphType

        /** `+ - * / // ^ %` and unary `-`. */
        data object Numberable : Trait() {
            override val admits get() = setOf<LuaGraphType>(Number, String)
            override val metamethods =
                setOf("__add", "__sub", "__mul", "__div", "__mod", "__pow", "__unm", "__idiv")
            override val inferredAs get() = Number
        }

        /** `..` */
        data object Stringable : Trait() {
            override val admits get() = setOf<LuaGraphType>(String, Number)
            override val metamethods = setOf("__concat")
            override val inferredAs get() = String
        }

        /**
         * `#`. Already an unnamed trait before this change — `visitUnOpExpr` demanded the
         * `String | Table | Array` union inline — so naming it replaced a one-off rather than
         * adding a concept. [inferredAs] keeps that exact union so hints are unchanged.
         */
        data object Lengthable : Trait() {
            override val admits get() = setOf(String, Table(), Array(Any))
            override val metamethods = setOf("__len")
            override val inferredAs get() = Union.create(admits)
        }
    }

    /**
     * This type as INFERENCE should report it: a [Trait] collapses to the primitive it stands for,
     * everything else is itself. See [Trait] for why the distinction exists.
     */
    fun asInferred(): LuaGraphType = if (this is Trait) inferredAs else this

    /** Human-readable name for error messages. */
    fun displayName(): kotlin.String =
        when (this) {
            Any -> "any"
            Undefined -> "undefined"
            Nil -> "nil"
            Boolean -> "boolean"
            Number -> "number"
            String -> "string"
            is Table -> className ?: "{ ... }"
            is Array -> "${elementType.displayName()}[]"
            is Union -> types.joinToString(" | ") { it.displayName() }
            is Generic -> name
            // Diagnostics name the primitive, not the trait: "boolean is not assignable to string"
            // is what users understand, and what DuplicateNilAssignabilityTest pins.
            is Trait -> inferredAs.displayName()
            is Function -> {
                if (anySignature) return "function"
                val paramsStr =
                    params.joinToString(", ") { param ->
                        val name = param.name ?: if (param.isVararg) "..." else "p"
                        val suffix = if (param.isOptional) "?" else ""
                        "$name$suffix"
                    }
                "fun($paramsStr)"
            }
        }

    fun getMembers(): Map<kotlin.String, VariableNode> =
        when (this) {
            // A table with no supertype has nothing to merge, so its own map is the answer (BUG-97).
            is Table -> if (superTypes.isEmpty()) localMembers else inheritedMembers()
            is Union -> {
                val allMembers = mutableMapOf<kotlin.String, VariableNode>()
                for (type in types) {
                    allMembers.putAll(type.getMembers())
                }
                allMembers
            }
            is Generic -> bound?.getMembers() ?: emptyMap()
            else -> emptyMap()
        }

    /** A table's members over its supertypes': its own win, then the first supertype's, and so on. */
    private fun Table.inheritedMembers(): Map<kotlin.String, VariableNode> {
        val result = mutableMapOf<kotlin.String, VariableNode>()
        for (superType in superTypes.reversed()) {
            result.putAll(superType.getMembers())
        }
        result.putAll(localMembers)
        return result
    }

    companion object {
        /**
         * Converts [type] into a graph type inside a throwaway graph anchored at [anchor].
         *
         * For consumers that need a graph type but own no graph of their own — a completion provider
         * reading a type resolved out of *another* file (BUG-395). The scratch graph is seeded with
         * one node because [fromLuaType] anchors the member nodes it creates on an existing one.
         */
        fun materialize(
            type: LuaType,
            anchor: PsiElement,
        ): LuaGraphType {
            val graph = LuaTypeGraph()
            graph.variable(anchor)
            return fromLuaType(type, graph)
        }

        /**
         * Convert a [LuaType] to its graph equivalent.
         * Creates internal variable nodes for structural types (functions, tables).
         */
        fun fromLuaType(
            type: LuaType,
            graph: LuaTypeGraph,
            visited: MutableMap<LuaType, LuaGraphType> = mutableMapOf(),
        ): LuaGraphType {
            if (type in visited) return visited[type]!!

            return when (type) {
                LuaPrimitiveType.ANY -> Any
                LuaPrimitiveType.NIL -> Nil
                LuaPrimitiveType.BOOLEAN -> Boolean
                LuaPrimitiveType.NUMBER -> Number
                LuaPrimitiveType.STRING -> String
                LuaPrimitiveType.VOID -> Nil
                LuaPrimitiveType.UNKNOWN -> Undefined
                LuaPrimitiveType.FUNCTION -> Function.bare()
                LuaPrimitiveType.TABLE -> Table()
                LuaPrimitiveType.INTEGER -> Number

                is LuaFunctionType -> {
                    val result = Function(emptyList(), emptyList(), type.declaredSignature, type.implicitSelf)
                    visited[type] = result

                    val params =
                        type.params.map { p ->
                            val node =
                                if (type.declaredSignature) {
                                    declaredParamNodeFor(p, graph, visited)
                                } else {
                                    slotNodeFor(p.type, graph, visited)
                                }
                            Function.Parameter(node, p.name, p.isOptional, p.isVararg)
                        }
                    val returnNode = slotNodeFor(type.returnType, graph, visited)

                    val finalFunc =
                        Function(
                            params,
                            listOf(returnNode),
                            type.declaredSignature,
                            type.implicitSelf,
                            countsArguments = type.countsArguments,
                        )
                    visited[type] = finalFunc
                    finalFunc
                }

                is LuaAliasType -> fromLuaType(type.targetType, graph, visited)
                is LuaTypeReference -> fromLuaType(type.resolveType(), graph, visited)

                is LuaArrayType -> {
                    Array(fromLuaType(type.elementType, graph, visited))
                }

                is LuaTableLiteralType -> {
                    val members = LinkedHashMap<kotlin.String, VariableNode>()
                    val result = Table(null, members, isExact = true)
                    visited[type] = result
                    type.getMembers().forEach { (name, member) ->
                        members[name] = memberNodeFor(member.type, graph, visited)
                    }
                    result
                }

                is LuaClassType -> classGraphType(type, graph, visited)

                is LuaUnionType -> {
                    val result = Union(emptySet())
                    visited[type] = result
                    val memberTypes = type.types.map { fromLuaType(it, graph, visited) }.toSet()
                    val created = Union.create(memberTypes)
                    // A declared union none of whose members resolves is still a declaration: `Any`, not
                    // the "no information" `Undefined` that `Union.create` keeps for it (BUG-16).
                    val finalUnion = if (created == Undefined) Any else created
                    visited[type] = finalUnion
                    finalUnion
                }

                is LuaGenericType -> {
                    Generic(type.name, type.bound?.let { fromLuaType(it, graph, visited) }, type.capture)
                }

                // A generic class's instantiation is a class table named `Box<string>`; any other
                // parameterized name (`table<K, V>`, a non-generic base) stays memberless (TYPE-14-09).
                // Through `fromLuaType`, so the guard on the instantiation closes `Node<T>`'s cycle.
                is LuaParameterizedType ->
                    (type.instantiated() as? LuaClassType)
                        ?.takeIf { it.typeArguments.isNotEmpty() }
                        ?.let { fromLuaType(it, graph, visited) }
                        ?: Table(type.name)

                else -> Any
            }
        }

        /**
         * Every metamethod name any [Trait] recognises. [Trait] is a sealed class whose subobjects
         * each hold their own set and there is no aggregate, so the union is formed here, once.
         *
         * **`by lazy` is load-bearing, not style.** Eagerly it is a class-initialization cycle:
         * reading `Trait.Numberable` triggers that object's init, which initializes its superclass
         * `LuaGraphType` first, whose `<clinit>` ran this very expression and read
         * `Trait.Numberable.INSTANCE` back while it was still null — an `ExceptionInInitializerError`
         * for any caller whose *first* touch of this hierarchy is a `Trait` subobject rather than
         * `LuaGraphType` itself. Latent rather than theoretical: production always reaches
         * `LuaGraphType` first, but COMP-09 Phase 4's remediation test reached `Trait.Numberable`
         * first and reproduced it. Deferring the union past `<clinit>` removes the cycle and changes
         * nothing about the set.
         */
        private val ALL_METAMETHODS: Set<kotlin.String> by lazy {
            setOf(Trait.Numberable, Trait.Stringable, Trait.Lengthable)
                .flatMapTo(mutableSetOf()) { it.metamethods }
        }

        /** Inside a canonical build a class is its shared table; anywhere else, an overlay of it. */
        private fun classGraphType(
            type: LuaClassType,
            graph: LuaTypeGraph,
            visited: MutableMap<LuaType, LuaGraphType>,
        ): Table {
            if (graph.sharedBuildDepth > 0) return canonicalClass(type, graph).table
            return overlayClass(type, graph, visited)
        }

        /**
         * A `@class` as a graph table (COMP-09-05), converted once per graph (BUG-96). Each declared
         * member is converted under [LuaTypeGraph.sharedBuildDepth], so everything beneath the table is
         * shared too, and every member node is marked shared: an edge into it meets a clone private to
         * that edge ([LuaTypeGraph.addEdge]). Readers see it through [overlayClass].
         *
         * A member whose name is a known metamethod contributes to [Table.metamethods] **as well
         * as** staying in [Table.localMembers] — see that property's KDoc for why "as well as" and
         * not "instead of". Three things constrain how:
         *
         * 1. [Table.metamethods] is a `val` and the table is constructed *before* [Table.localMembers]
         *    is populated — it goes into [visited] first to break reference cycles, and the map is
         *    mutated afterwards. So the set cannot be read back off the populated map.
         * 2. `LuaClassType.getMembers()` already merges supertypes, so `---@class D : Base` inherits
         *    `Base`'s `__add` through the same expression and no separate supertype walk is needed.
         * 3. Membership is tested against [ALL_METAMETHODS] rather than `startsWith("__")` — the
         *    looser test `LuaTypesVisitor.metamethodsOf` uses for a real `setmetatable` metatable —
         *    so that this set means what its name says, since it is also part of [Table]'s
         *    data-class equality and therefore a memoization key. **The filter is invisible through
         *    `LuaTypeGraph.implementsOperator`** — that reader re-tests the recorded name against the
         *    *trait's* own set, so a junk name here satisfies no operator either way, and mutation
         *    testing accordingly found both a looser filter and no filter at all surviving every
         *    operator-level test. It is nonetheless observable, and pinned: reading
         *    [Table.metamethods] straight off [materialize] is a second door, and
         *    `MemberEnumerationMetamethodTest.testOnlyKnownMetamethodNamesReachTheMetamethodSet`
         *    reddens under both of those mutations. Phase 4's first reading — "not independently
         *    observable, no test pins it" — was wrong, and self-contradicting: data-class equality
         *    over this set is itself an argument that it is observable state.
         */
        internal fun canonicalClass(
            type: LuaClassType,
            graph: LuaTypeGraph,
        ): LuaTypeGraph.SharedClass {
            graph.sharedClass(type)?.let { return it }
            val table =
                Table(
                    type.name,
                    LinkedHashMap(),
                    mutableListOf(),
                    isExact = true,
                    metamethods = type.getMembers().keys.filterTo(mutableSetOf()) { it in ALL_METAMETHODS },
                )
            val shared = LuaTypeGraph.SharedClass(table, LinkedHashMap())
            graph.putSharedClass(type, shared)
            convertCanonicalMembers(type, shared, graph)
            return shared
        }

        private fun convertCanonicalMembers(
            type: LuaClassType,
            shared: LuaTypeGraph.SharedClass,
            graph: LuaTypeGraph,
        ) {
            val memberNodes = shared.table.localMembers as MutableMap<kotlin.String, VariableNode>
            val superGraphTypes = shared.table.superTypes as MutableList<LuaGraphType>
            graph.sharedBuildDepth++
            try {
                val visited = mutableMapOf<LuaType, LuaGraphType>(type to shared.table)
                type.getMembers().forEach { (name, member) ->
                    val (memberNode, graphType) = convertedNodeFor(member.type, graph, visited)
                    memberNode.downSet.add(graph.convertedMemberUse(memberNode, graphType))
                    graph.markShared(memberNode) { clone ->
                        clone.downSet.add(graph.convertedMemberUse(clone, graphType))
                        graphType
                    }
                    memberNodes[name] = memberNode
                    shared.memberTypes[name] = graphType
                }
                type.superTypes.forEach { superGraphTypes.add(fromLuaType(it, graph, visited)) }
            } finally {
                graph.sharedBuildDepth--
            }
        }

        /**
         * One annotation's view of [type]'s canonical table (BUG-96): its own member nodes, so the sites
         * reaching one annotated variable meet at them, holding the canonical member types; a declared
         * member function gets its own declared parameter nodes ([overlayMemberType]).
         */
        internal fun overlayClass(
            type: LuaClassType,
            graph: LuaTypeGraph,
            visited: MutableMap<LuaType, LuaGraphType>,
        ): Table {
            val shared = canonicalClass(type, graph)
            val memberNodes = LinkedHashMap<kotlin.String, VariableNode>()
            val superGraphTypes = mutableListOf<LuaGraphType>()
            val table =
                Table(type.name, memberNodes, superGraphTypes, isExact = true, metamethods = shared.table.metamethods)
            visited[type] = table
            val anchor = graph.firstNodeElement() ?: error("Graph must have at least one node")
            shared.memberTypes.forEach { (name, canonicalType) ->
                val graphType = overlayMemberType(canonicalType, graph)
                val node = graph.variable(anchor)
                node.upSet.add(graph.value(node.element, graphType))
                node.downSet.add(graph.convertedMemberUse(node, graphType))
                memberNodes[name] = node
            }
            type.superTypes.forEach { superGraphTypes.add(fromLuaType(it, graph, visited)) }
            return table
        }

        private fun overlayMemberType(
            type: LuaGraphType,
            graph: LuaTypeGraph,
        ): LuaGraphType =
            when {
                type is Function && type.declaredSignature -> overlayFunction(type, graph)
                type is Union -> Union.create(type.types.map { overlayMemberType(it, graph) })
                else -> type
            }

        private fun overlayFunction(
            fn: Function,
            graph: LuaTypeGraph,
        ): Function = fn.copy(params = fn.params.map { overlayParameter(it, graph) })

        /**
         * A fresh declared parameter node for one overlay, holding the type recorded when the canonical
         * parameter was converted. The canonical node itself is wired like any other and may already
         * be clustered, so its up-set is not a reliable reading of the declared type.
         */
        private fun overlayParameter(
            param: Function.Parameter,
            graph: LuaTypeGraph,
        ): Function.Parameter {
            val declared = graph.declaredParamType(param.node) ?: return param
            val anchor = graph.firstNodeElement() ?: error("Graph must have at least one node")
            val node = graph.variable(anchor)
            node.upSet.add(graph.value(node.element, declared))
            val demand = LuaTypeAlgebra.parameterDemand(declared, param.isOptional)
            node.downSet.add(graph.convertedSlotUse(node, demand, declaredDemand = true))
            return param.copy(node = node)
        }

        /**
         * A declared signature's parameter node (BUG-566). Its demand is marked declared, so an
         * argument wired into it at a call reports at ERROR tier, at the argument. Its demand is
         * [LuaTypeAlgebra.parameterDemand], as at a call site ([LuaSignatureCopier.parameterUse]). Do not move this demand to the call site:
         * `addError` de-duplicates on element and message, so the existing HYPOTHESIS would shadow
         * it, and bypassing this node breaks generic binding, which flows through the same edge.
         */
        private fun declaredParamNodeFor(
            param: LuaParameter,
            graph: LuaTypeGraph,
            visited: MutableMap<LuaType, LuaGraphType>,
        ): VariableNode {
            val (paramNode, graphType) = convertedNodeFor(param.type, graph, visited)
            val demand = LuaTypeAlgebra.parameterDemand(graphType, param.isOptional)
            paramNode.downSet.add(graph.convertedSlotUse(paramNode, demand, declaredDemand = true))
            if (graph.sharedBuildDepth > 0) graph.recordDeclaredParam(paramNode, graphType)
            return paramNode
        }

        /** An undeclared signature's parameter node, or any signature's return node. */
        private fun slotNodeFor(
            slotType: LuaType,
            graph: LuaTypeGraph,
            visited: MutableMap<LuaType, LuaGraphType>,
        ): VariableNode {
            val (slotNode, graphType) = convertedNodeFor(slotType, graph, visited)
            slotNode.downSet.add(graph.convertedSlotUse(slotNode, graphType, declaredDemand = false))
            if (graph.sharedBuildDepth > 0) {
                graph.markShared(slotNode) { clone ->
                    clone.downSet.add(graph.convertedSlotUse(clone, graphType, declaredDemand = false))
                    graphType
                }
            }
            return slotNode
        }

        /** A table's or class's member node. */
        private fun memberNodeFor(
            memberType: LuaType,
            graph: LuaTypeGraph,
            visited: MutableMap<LuaType, LuaGraphType>,
        ): VariableNode {
            val (memberNode, graphType) = convertedNodeFor(memberType, graph, visited)
            memberNode.downSet.add(graph.convertedMemberUse(memberNode, graphType))
            if (graph.sharedBuildDepth > 0) {
                graph.markShared(memberNode) { clone ->
                    clone.downSet.add(graph.convertedMemberUse(clone, graphType))
                    graphType
                }
            }
            return memberNode
        }

        /** A node holding [type], converted, as its value; the caller adds the node's demand. */
        private fun convertedNodeFor(
            type: LuaType,
            graph: LuaTypeGraph,
            visited: MutableMap<LuaType, LuaGraphType>,
        ): Pair<VariableNode, LuaGraphType> {
            val anchor = graph.firstNodeElement() ?: error("Graph must have at least one node")
            val node = graph.variable(anchor)
            val graphType = fromLuaType(type, graph, visited)
            node.upSet.add(graph.value(node.element, graphType))
            return node to graphType
        }
    }
}
