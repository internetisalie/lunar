package net.internetisalie.lunar.lang.psi.types.link

import com.intellij.openapi.progress.ProgressManager
import com.intellij.openapi.roots.ProjectFileIndex
import com.intellij.openapi.vfs.VirtualFile

/** A hole under a non-empty environment is evaluated again, at most this deep (Gap 2.6). */
internal const val HOLE_DEPTH = 48

/**
 * Design §3.3, Evaluation: maps a summary term to a linked value over the current cells, with rules R1,
 * R2, R6 and the hole table here, R3 in [members], R4 in [calls] and R7 in [patches]. A link evaluates
 * with [readOut] false and the reader with it true (design §3.3, Read-out absorption).
 */
internal class LuaLinkEval(
    val inputs: LuaLinkInputs,
    val readOut: Boolean,
) {
    val members = LuaLinkMembers(this)
    val calls = LuaLinkCalls(this)
    val patches = LuaLinkPatches(this)
    val binder = LuaGenericBinder(this)
    private val aliasStack = HashSet<String>()
    private var holeDepth = 0
    private val holeMemo = HashMap<LuaHoleKey, LuaHoleMemo>()
    private val unboundGeneric = if (readOut) UNKNOWN_GENERIC else LuaLinkValue.EMPTY

    val cells: LuaLinkCellStore get() = inputs.cells

    /** How often a combination count passed the cap, in `classRef` or R5's call evaluation (design §3.5 step 4). */
    var combinationCapHits: Int = 0

    /** Where this evaluation's reads are recorded (design §3.5 Recorded reads); none records nothing. */
    val recorder: LuaLinkReadRecorder? get() = inputs.files.recorder

    /** The value [cell]'s rule gives over the current cells. */
    fun compute(cell: LuaLinkCell): LuaLinkValue {
        holeMemo.clear()
        val file = cell.cells.file
        val summary = file.summary
        return when (cell.kind) {
            LuaLinkCellKind.VAR -> union(summary.vars[cell.index].map { eval(file, it, LuaGenericEnv.EMPTY) })
            LuaLinkCellKind.EXPORT -> eval(file, summary.export, LuaGenericEnv.EMPTY)
            LuaLinkCellKind.GLOBAL -> globalValue(cell)
            LuaLinkCellKind.HOLE -> hole(file, summary.terms[cell.index], LuaGenericEnv.EMPTY)
            LuaLinkCellKind.PATCH -> eval(file, summary.patches[cell.index].value, LuaGenericEnv.EMPTY)
        }
    }

    private fun globalValue(cell: LuaLinkCell): LuaLinkValue {
        val term =
            cell.cells.globalNames
                .getOrNull(cell.index)
                ?.let { cell.cells.file.summary.globals[it] }
        return term?.let { eval(cell.cells.file, it, LuaGenericEnv.EMPTY) } ?: LuaLinkValue.EMPTY
    }

    fun eval(
        file: LuaLinkFile,
        term: LuaSymType,
        env: LuaGenericEnv,
    ): LuaLinkValue =
        when (term) {
            is LuaSymType.Prim -> LuaLinkValue.of(LuaLinkAtom.Prim(term.kind))
            is LuaSymType.Str -> LuaLinkValue.of(LuaLinkAtom.Prim("string"))
            is LuaSymType.Unknown -> LuaLinkValue.of(LuaLinkAtom.Unknown(term.reason))
            is LuaSymType.TableRef -> node(LuaNodeRef(file.fileId, NodeKind.TABLE, term.local), env)
            is LuaSymType.FunctionRef -> node(LuaNodeRef(file.fileId, NodeKind.FUNCTION, term.local), env)
            is LuaSymType.VarRef -> variable(file, term, env)
            is LuaSymType.ClassRef -> classRef(file, term, env)
            is LuaSymType.Generic -> env[term.key] ?: unboundGeneric
            is LuaSymType.Capture -> env[term.key] ?: unboundGeneric
            is LuaSymType.Union -> union(term.members.map { eval(file, it, env) })
            else -> holeValue(file, term, env)
        }

    /** A variable reads its cell, unless its terms mention a name [env] binds: then they are evaluated under it. */
    private fun variable(
        file: LuaLinkFile,
        term: LuaSymType.VarRef,
        env: LuaGenericEnv,
    ): LuaLinkValue {
        val terms = file.summary.vars.getOrNull(term.local)
        recorder?.entry(LuaLinkEntryKind.STRUCT_VAR, file.fileId, term.local)
        if (env.isEmpty() || terms == null || binder.mentionedByValue(file, term).none { env[it] != null }) {
            return cells.variable(file, term.local)
        }
        return reEvaluated(LuaHoleKey(file.fileId, term, env.key)) { union(terms.map { eval(file, it, env) }) }
    }

    /** A hole under the empty env reads its cell; under any other it is evaluated again. */
    private fun holeValue(
        file: LuaLinkFile,
        term: LuaSymType,
        env: LuaGenericEnv,
    ): LuaLinkValue {
        val entry = if (env.isEmpty()) file.entryOf(term) else null
        if (entry != null) return cells.hole(file, entry)
        return reEvaluated(LuaHoleKey(file.fileId, term, env.key)) { hole(file, term, env) }
    }

    /**
     * A re-evaluation under a non-empty env (design §3.3 Cells): once per [key] within one cell's evaluation,
     * cancellable, and empty past [HOLE_DEPTH] nested re-evaluations; every result is recorded, a cut one included,
     * with the reads made computing it, which a hit replays (design §3.5 Recorded reads).
     */
    private fun reEvaluated(
        key: LuaHoleKey,
        evaluate: () -> LuaLinkValue,
    ): LuaLinkValue {
        holeMemo[key]?.let { memo ->
            recorder?.replay(memo.reads)
            return memo.value
        }
        if (holeDepth > HOLE_DEPTH) return LuaLinkValue.EMPTY
        ProgressManager.checkCanceled()
        holeMemo[key] = LuaHoleMemo.IN_PROGRESS
        val mark = recorder?.mark() ?: 0
        holeDepth++
        try {
            val value = evaluate()
            holeMemo[key] = LuaHoleMemo(value, recorder?.since(mark) ?: LuaLinkReadRecorder.EMPTY)
            return value
        } finally {
            holeDepth--
        }
    }

    /** A hole's rule; re-evaluation under a non-empty env is bounded by [reEvaluated] (Gap 2.6). */
    fun hole(
        file: LuaLinkFile,
        term: LuaSymType,
        env: LuaGenericEnv,
    ): LuaLinkValue =
        when (term) {
            is LuaSymType.Require -> require(term.module)
            is LuaSymType.Global -> global(term.name)
            is LuaSymType.Field -> field(file, term, env)
            is LuaSymType.Index -> union(eval(file, term.base, env).atoms.map { index(it) })
            is LuaSymType.Call -> calls.callHole(file, term, env)
            is LuaSymType.MethodCall -> calls.methodHole(file, term, env)
            else -> LuaLinkValue.EMPTY
        }

    /** R3 over each atom of the base, plus the patches whose chain matches (R7). */
    private fun field(
        file: LuaLinkFile,
        term: LuaSymType.Field,
        env: LuaGenericEnv,
    ): LuaLinkValue {
        val viaAtoms = union(eval(file, term.base, env).atoms.map { members.member(it, term.name) })
        return viaAtoms.union(patches.forField(file, term.base, term.name))
    }

    /** R1: the module's export cell, or `Unknown("require-external")` when no candidate has a summary. */
    fun require(module: String): LuaLinkValue {
        val target = inputs.files.module(module)?.let { inputs.files.summary(it) } ?: return REQUIRE_EXTERNAL
        return cells.export(target)
    }

    /** R2: the join of the owners' cells, content owners only when there is one, else library owners. */
    fun global(name: String): LuaLinkValue {
        val owners =
            inputs.files.owners("g:$name").mapNotNull { owner ->
                recordNamed(LuaLinkEntryKind.GLOBAL_DECL, owner, name)
                cells.summaryOf(owner)?.takeIf { name in it.summary.globals }?.let { owner to it }
            }
        if (owners.isEmpty()) return GLOBAL_EXTERNAL
        val fileIndex = ProjectFileIndex.getInstance(inputs.files.targetProject)
        val chosen = owners.filter { fileIndex.isInContent(it.first) }.ifEmpty { owners }
        return join(chosen.map { cells.global(it.second, name) })
    }

    /** Records [kind] of [owner] for [name] when a level is open and the owner has an index id. */
    internal fun recordNamed(
        kind: LuaLinkEntryKind,
        owner: VirtualFile,
        name: String,
    ) {
        val open = recorder?.takeIf { it.isOpen } ?: return
        linkFileId(owner)?.let { open.named(kind, it, name) }
    }

    /** The join of alternative contributions (design §3.3, Joining contributors). */
    fun join(contributions: List<LuaLinkValue>): LuaLinkValue = LuaLinkJoin.join(contributions)

    /** [value] as it leaves the linker: read out by the reader, else as it is. */
    fun readOutOf(value: LuaLinkValue): LuaLinkValue = if (readOut) LuaLinkReadOut.of(value) else value

    /** A table node's `indexValue`; `Unknown("dynamic-index")` for any other atom. */
    fun index(atom: LuaLinkAtom): LuaLinkValue {
        val node = atom as? LuaLinkAtom.Node
        if (node == null ||
            node.ref.kind != NodeKind.TABLE
        ) {
            return LuaLinkValue.of(LuaLinkAtom.Unknown("dynamic-index"))
        }
        val file = fileOf(node.ref) ?: return LuaLinkValue.EMPTY
        val indexValue =
            file.summary.tables
                .getOrNull(node.ref.local)
                ?.indexValue ?: return LuaLinkValue.EMPTY
        return eval(file, indexValue, node.env)
    }

    /** R6, then a `Class` atom: an alias reached again through its own target is `Unknown("alias-cycle")`. */
    private fun classRef(
        file: LuaLinkFile,
        term: LuaSymType.ClassRef,
        env: LuaGenericEnv,
    ): LuaLinkValue {
        val aliasOwners =
            inputs.files
                .owners("c:${term.name}")
                .onEach { recordNamed(LuaLinkEntryKind.ALIAS, it, term.name) }
                .mapNotNull { cells.summaryOf(it) }
                .filter {
                    term.name in
                        it.summary.aliases
                }
        if (aliasOwners.isEmpty()) return classValue(file, term, env)
        if (!aliasStack.add(term.name)) return LuaLinkValue.of(LuaLinkAtom.Unknown("alias-cycle"))
        try {
            return union(
                aliasOwners.mapNotNull { owner ->
                    owner.summary.aliases[term.name]?.let { eval(owner, it, LuaGenericEnv.EMPTY) }
                },
            )
        } finally {
            aliasStack -= term.name
        }
    }

    /** The bare class and one atom per combination of single argument atoms (R5, Monotone instantiation). */
    private fun classValue(
        file: LuaLinkFile,
        term: LuaSymType.ClassRef,
        env: LuaGenericEnv,
    ): LuaLinkValue {
        val args = term.args.map { eval(file, it, env) }
        if (LuaLinkInstantiation.classCapped(args)) combinationCapHits++
        return LuaLinkValue.of(LuaLinkInstantiation.classAtoms(term.name, args).map { bounded(it) })
    }

    private fun node(
        ref: LuaNodeRef,
        env: LuaGenericEnv,
    ): LuaLinkValue = LuaLinkValue.of(bounded(LuaLinkAtom.Node(ref, env)))

    /** The file of a node; every node comes from a summary this session read. Records the node's STRUCT entry. */
    fun fileOf(ref: LuaNodeRef): LuaLinkFile? {
        val kind =
            if (ref.kind ==
                NodeKind.FUNCTION
            ) {
                LuaLinkEntryKind.STRUCT_FUNCTION
            } else {
                LuaLinkEntryKind.STRUCT_TABLE
            }
        recorder?.entry(kind, ref.fileId, ref.local)
        return inputs.files.byId(ref.fileId)
    }

    companion object {
        private val REQUIRE_EXTERNAL = LuaLinkValue.of(LuaLinkAtom.Unknown("require-external"))
        private val GLOBAL_EXTERNAL = LuaLinkValue.of(LuaLinkAtom.Unknown("global-external"))
        private val UNKNOWN_GENERIC = LuaLinkValue.of(LuaLinkAtom.Unknown("generic"))

        fun union(values: List<LuaLinkValue>): LuaLinkValue =
            values.fold(LuaLinkValue.EMPTY) { joined, value -> joined.union(value) }
    }
}

/** A re-evaluation's recorded value and the reads made computing it (design §3.3 Cells, §3.5 Recorded reads). */
internal class LuaHoleMemo(
    val value: LuaLinkValue,
    val reads: LongArray,
) {
    companion object {
        /** Step 4's in-progress entry: the empty value, with no reads. */
        val IN_PROGRESS = LuaHoleMemo(LuaLinkValue.EMPTY, LuaLinkReadRecorder.EMPTY)
    }
}

/** A term of one file under one environment; terms compare by identity. */
internal data class LuaHoleKey(
    val fileId: Int,
    val term: LuaSymType,
    val envKey: String,
)
