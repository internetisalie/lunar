package net.internetisalie.lunar.lang.psi.types.link

/** Type arguments and environments nest at most this deep (design §3.3 Atoms). */
internal const val GENERIC_DEPTH = 3

enum class NodeKind { TABLE, FUNCTION }

/** A table or function node of the summary of file [fileId]. */
data class LuaNodeRef(
    val fileId: Int,
    val kind: NodeKind,
    val local: Int,
)

/**
 * One linked atom (design §3.3). Atoms compare, equal and hash by [key], which encodes the variant, its
 * fields and its environment, so a sorted list of distinct atoms is the canonical form of a value.
 */
sealed class LuaLinkAtom(
    val key: String,
    val depth: Int,
) : Comparable<LuaLinkAtom> {
    override fun compareTo(other: LuaLinkAtom): Int = key.compareTo(other.key)

    override fun equals(other: Any?): Boolean = other is LuaLinkAtom && other.key == key

    override fun hashCode(): Int = key.hashCode()

    override fun toString(): String = key

    class Prim(
        val kind: String,
    ) : LuaLinkAtom("0:$kind", 0)

    class Node(
        val ref: LuaNodeRef,
        val env: LuaGenericEnv,
    ) : LuaLinkAtom(nodeKey(ref, env), if (env.isEmpty()) env.depth else env.depth + 1)

    class Class(
        val name: String,
        val args: List<LuaLinkValue>,
    ) : LuaLinkAtom(classKey(name, args), if (args.isEmpty()) 0 else 1 + args.maxOf { it.depth })

    class Unknown(
        val reason: String,
    ) : LuaLinkAtom("3:$reason", 0)

    private companion object {
        fun nodeKey(
            ref: LuaNodeRef,
            env: LuaGenericEnv,
        ): String {
            val kind = if (ref.kind == NodeKind.FUNCTION) "F" else "T"
            return "1:${"%010d".format(ref.fileId)}:$kind:${ref.local}${env.key}"
        }

        fun classKey(
            name: String,
            args: List<LuaLinkValue>,
        ): String = "2:$name" + if (args.isEmpty()) "" else args.joinToString(",", "<", ">") { it.key() }
    }
}

/** A set of atoms, held sorted and distinct, so list equality is value equality (design §3.3). */
@JvmInline
value class LuaLinkValue private constructor(
    val atoms: List<LuaLinkAtom>,
) {
    val depth: Int get() = atoms.maxOfOrNull { it.depth } ?: 0

    fun isEmpty(): Boolean = atoms.isEmpty()

    fun union(other: LuaLinkValue): LuaLinkValue =
        when {
            other.atoms.isEmpty() -> this
            atoms.isEmpty() -> other
            else -> of(atoms + other.atoms)
        }

    fun key(): String = atoms.joinToString("|", "{", "}") { it.key }

    override fun toString(): String = key()

    companion object {
        val EMPTY: LuaLinkValue = LuaLinkValue(emptyList())

        fun of(atom: LuaLinkAtom): LuaLinkValue = LuaLinkValue(listOf(atom))

        fun of(atoms: Collection<LuaLinkAtom>): LuaLinkValue =
            if (atoms.isEmpty()) EMPTY else LuaLinkValue(atoms.toSortedSet().toList())
    }
}

/** Generic bindings, sorted by name (design §3.3). */
class LuaGenericEnv private constructor(
    private val bindings: List<Pair<String, LuaLinkValue>>,
) {
    val key: String =
        if (bindings.isEmpty()) {
            ""
        } else {
            bindings.joinToString(",", "[", "]") {
                "${it.first}=${it.second.key()}"
            }
        }

    val depth: Int = bindings.maxOfOrNull { it.second.depth } ?: 0

    fun isEmpty(): Boolean = bindings.isEmpty()

    operator fun get(name: String): LuaLinkValue? = bindings.firstOrNull { it.first == name }?.second

    /** This environment with [more] joined in: a name bound in both binds to the union. */
    fun plus(more: Map<String, LuaLinkValue>): LuaGenericEnv {
        if (more.isEmpty()) return this
        val merged = sortedMapOf<String, LuaLinkValue>()
        bindings.forEach { merged[it.first] = it.second }
        more.forEach { (name, value) -> merged[name] = (merged[name] ?: LuaLinkValue.EMPTY).union(value) }
        return LuaGenericEnv(merged.entries.map { it.key to it.value })
    }

    /** This environment with [more]'s names bound as [more] binds them: an inner binding shadows an outer one. */
    fun shadowedBy(more: Map<String, LuaLinkValue>): LuaGenericEnv {
        if (more.isEmpty()) return this
        val merged = sortedMapOf<String, LuaLinkValue>()
        bindings.forEach { merged[it.first] = it.second }
        merged.putAll(more)
        return LuaGenericEnv(merged.entries.map { it.key to it.value })
    }

    override fun equals(other: Any?): Boolean = other is LuaGenericEnv && other.key == key

    override fun hashCode(): Int = key.hashCode()

    override fun toString(): String = key

    companion object {
        val EMPTY: LuaGenericEnv = LuaGenericEnv(emptyList())
    }
}

/** [atom], or `Unknown("generic-depth")` when it nests deeper than [GENERIC_DEPTH]. */
internal fun bounded(atom: LuaLinkAtom): LuaLinkAtom =
    if (atom.depth > GENERIC_DEPTH) LuaLinkAtom.Unknown("generic-depth") else atom
