package net.internetisalie.lunar.lang.psi.types.link

import com.intellij.openapi.progress.ProgressManager
import com.intellij.openapi.roots.ProjectFileIndex
import com.intellij.openapi.vfs.VirtualFileManager
import com.intellij.psi.PsiElement
import com.intellij.psi.PsiManager
import com.intellij.psi.util.PsiTreeUtil
import net.internetisalie.lunar.lang.psi.LuaFuncDecl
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
import net.internetisalie.lunar.lang.psi.types.LuaTypeMember
import net.internetisalie.lunar.lang.psi.types.LuaTypeReference
import net.internetisalie.lunar.lang.psi.types.LuaUnionType
import net.internetisalie.lunar.luacats.lang.psi.LuaCatsFieldTag
import org.jetbrains.annotations.TestOnly

/**
 * Design §3.7, Conversion: a linked answer as a [LuaType], one converter per door call. It reads only through
 * [reader], so a watch's reads cover its conversion, and calls no door and no [LuaLinkService] query: a class is a
 * lazy [LuaTypeReference]. Each atom's type is kept by [LuaLinkAtom.key], registered before a node's parts are
 * converted, so a cyclic value converts to a cyclic object graph in one pass.
 */
internal class LuaLinkedTypeConverter(
    private val reader: LuaLinkReader,
    private val context: PsiElement,
) {
    private val converted = HashMap<String, LuaType>()

    /** The value's atoms' distinct types: none is `UNKNOWN`, one is that type, several are a union in atom order. */
    fun toLuaType(value: LuaLinkValue): LuaType {
        val types = LinkedHashSet<LuaType>()
        value.atoms.forEach { types += atomType(it) }
        return when (types.size) {
            0 -> LuaPrimitiveType.UNKNOWN
            1 -> types.single()
            else -> LuaUnionType(types)
        }
    }

    /** A class answer: its alias target when it is an alias, else a class over its shape and members. */
    fun toClassType(linked: LuaLinkedClass): LuaType {
        val shape = linked.shape
        shape.alias?.let { return LuaAliasType(linked.name, toLuaType(it)) }
        val parts = reader.classParts(linked.name)
        val superTypes = superTypesOf(shape, parts)
        val members = classMembers(linked, parts, superTypes.any { it is LuaParameterizedType })
        val templates =
            members.entries
                .mapNotNull { (field, member) -> (member.type as? LuaFunctionType)?.let { field to it } }
                .filter { (_, function) -> function.declaredSignature && function.typeParameters.isNotEmpty() }
                .toMap()
        return LuaClassType(
            linked.name,
            superTypes = superTypes,
            localMembers = members,
            typeParameters = shape.generics.names.map { LuaGenericType(it) },
            methodTemplates = templates,
        )
    }

    /**
     * Each linked member, in name order. BUG-151: an inherited member that converts to `UNKNOWN` (an unbound generic of
     * a base) is left to the parameterized base, whose arguments the linker's flattened answer cannot carry.
     */
    private fun classMembers(
        linked: LuaLinkedClass,
        parts: List<Pair<LuaLinkFile, LuaSymTable>>,
        parameterizedBase: Boolean,
    ): Map<String, LuaTypeMember> {
        val members = LinkedHashMap<String, LuaTypeMember>()
        val generics = linked.shape.generics.fields
        linked.members.forEach { (field, value) ->
            ProgressManager.checkCanceled()
            val type = generics[field]?.let { LuaGenericType(it) } ?: toLuaType(value)
            val inherited = parts.none { (_, table) -> field in table.fields }
            if (parameterizedBase && inherited && type == LuaPrimitiveType.UNKNOWN) return@forEach
            val source = declarationOf(value) ?: declaredFieldSource(parts, field)
            members[field] = LuaTypeMember(field, type, sourceElement = source)
        }
        return members
    }

    /**
     * BUG-151: each base as a reference, or as its arguments over the reference when a part names it with arguments
     * (`---@class S : Base<string, T>`), converted in that part's file so a class generic stays generic.
     */
    private fun superTypesOf(
        shape: LuaLinkedClassShape,
        parts: List<Pair<LuaLinkFile, LuaSymTable>>,
    ): List<LuaType> {
        val arguments = HashMap<String, LuaType>()
        parts.forEach { (file, table) ->
            ProgressManager.checkCanceled()
            val site = LuaLinkSite(file, LuaGenericEnv.EMPTY)
            table.bases.filterIsInstance<LuaSymType.ClassRef>().filter { it.args.isNotEmpty() }.forEach { base ->
                arguments.computeIfAbsent(base.name) {
                    LuaParameterizedType(LuaTypeReference(base.name, context), base.args.map { termType(site, it) })
                }
            }
        }
        return shape.bases.map { arguments[it] ?: LuaTypeReference(it, context) }
    }

    private fun atomType(atom: LuaLinkAtom): LuaType {
        converted[atom.key]?.let { return it }
        val type =
            when (atom) {
                is LuaLinkAtom.Prim -> primType(atom.kind)
                is LuaLinkAtom.Unknown -> LuaPrimitiveType.UNKNOWN
                is LuaLinkAtom.Class -> classAtomType(atom)
                is LuaLinkAtom.Node -> if (atom.ref.kind == NodeKind.TABLE) tableType(atom) else functionType(atom)
            }
        converted[atom.key] = type
        return type
    }

    /** `thread` and `userdata` are classes the bundled `builtin.lua` declares, named by a lazy reference. */
    private fun primType(kind: String): LuaType =
        LuaPrimitiveType.PRIMITIVES[kind]
            ?: if (kind in BUILTIN_CLASSES) LuaTypeReference(kind, context) else LuaPrimitiveType.UNKNOWN

    private fun classAtomType(atom: LuaLinkAtom.Class): LuaType {
        val reference = LuaTypeReference(atom.name, context)
        if (atom.args.isEmpty()) return reference
        return LuaParameterizedType(reference, atom.args.map { toLuaType(it) })
    }

    /** A table node: a class per name, an array, or a table literal with its bases' members merged. */
    private fun tableType(node: LuaLinkAtom.Node): LuaType {
        val table =
            reader
                .fileOf(node.ref)
                ?.summary
                ?.tables
                ?.getOrNull(node.ref.local) ?: return LuaPrimitiveType.UNKNOWN
        val names = reader.names(node)
        val isArray = names.isEmpty() && table.fields.isEmpty() && table.bases.isEmpty()
        val index = table.indexValue
        if (isArray && index != null) return arrayType(node, index)
        val members = LinkedHashMap<String, LuaTypeMember>()
        val placeholder = tablePlaceholder(names, members)
        converted[node.key] = placeholder
        val site = siteOf(node) ?: return placeholder
        table.fields.keys.sorted().forEach { field ->
            ProgressManager.checkCanceled()
            members[field] = tableMember(site, table, field)
        }
        if (placeholder is LuaTableLiteralType) mergeBases(node, table, members)
        return placeholder
    }

    /**
     * A table's own field: a generic term stays generic (BUG-151); a method's source is its name inside its
     * `LuaFuncName`, else the `@field` tag declaring it (BUG-150).
     */
    private fun tableMember(
        site: LuaLinkSite,
        table: LuaSymTable,
        field: String,
    ): LuaTypeMember {
        val term = table.fields.getValue(field)
        val value = reader.evalIn(site, term)
        val type = slotType(site, term, value)
        val source = declarationOf(value)?.let(::nameOf) ?: fieldSource(site.file, table, field)
        return LuaTypeMember(field, type, sourceElement = source)
    }

    /** BUG-151: a generic term stays generic while unbound; any other converts by its [value]. */
    private fun slotType(
        site: LuaLinkSite,
        term: LuaSymType,
        value: LuaLinkValue,
    ): LuaType =
        if (term is LuaSymType.Generic || term is LuaSymType.Capture) termType(site, term) else toLuaType(value)

    private fun siteOf(node: LuaLinkAtom.Node): LuaLinkSite? =
        reader.fileOf(node.ref)?.let { LuaLinkSite(it, node.env) }

    /** A class per name sharing [members], in name order; a table literal over [members] when there is none. */
    private fun tablePlaceholder(
        names: List<String>,
        members: Map<String, LuaTypeMember>,
    ): LuaType {
        val classes =
            names.map {
                LuaClassType(
                    it,
                    superTypes = listOf(LuaTypeReference(it, context)),
                    localMembers = members,
                )
            }
        return when (classes.size) {
            0 -> LuaTableLiteralType(members)
            1 -> classes.single()
            else -> LuaUnionType(LinkedHashSet(classes))
        }
    }

    /** Each base's converted table literal or class members, where [members] has no such name. */
    private fun mergeBases(
        node: LuaLinkAtom.Node,
        table: LuaSymTable,
        members: MutableMap<String, LuaTypeMember>,
    ) {
        table.bases.forEach { base ->
            val baseMembers =
                when (val type = toLuaType(reader.evalAt(node, base))) {
                    is LuaTableLiteralType -> type.localMembers
                    is LuaClassType -> type.localMembers
                    else -> emptyMap()
                }
            baseMembers.forEach { (name, member) -> members.putIfAbsent(name, member) }
        }
    }

    /** BUG-151: `T[]`'s element stays `T` while unbound. */
    private fun arrayType(
        node: LuaLinkAtom.Node,
        index: LuaSymType,
    ): LuaType {
        converted[node.key] = LuaPrimitiveType.TABLE
        val site = siteOf(node) ?: return LuaPrimitiveType.TABLE
        return LuaArrayType(slotType(site, index, reader.evalIn(site, index)))
    }

    /** A function node; `FUNCTION` stands for it until it is built. */
    private fun functionType(node: LuaLinkAtom.Node): LuaType {
        val site = siteOf(node) ?: return LuaPrimitiveType.UNKNOWN
        val functions = site.file.summary.functions
        val function = functions.getOrNull(node.ref.local) ?: return LuaPrimitiveType.UNKNOWN
        converted[node.key] = LuaPrimitiveType.FUNCTION
        val params =
            function.params.map { param ->
                val type = param.type?.let { termType(site, it) } ?: LuaPrimitiveType.UNKNOWN
                LuaParameter(param.name, type, isOptional = param.optional, isVararg = param.name == "...")
            }
        return LuaFunctionType(
            params,
            returnType(site, function),
            typeParameters =
                function.generics.mapIndexed { index, name -> LuaGenericType(name, boundType(site, function, index)) },
            declaredSignature = function.declaredSignature,
            implicitSelf = function.implicitSelf,
            countsArguments = function.paramTagged && isProjectSource(node.ref.fileId),
        )
    }

    /**
     * The first declared return, else the first inferred one. A signature that declares none (`fun()`) returns
     * `VOID`, as `TypeParser` reads it; a function that declares and infers none returns `UNKNOWN`, as the
     * recursive engine reads a method with no `---@return` and an empty body's return slot (BUG-155).
     */
    private fun returnType(
        site: LuaLinkSite,
        function: LuaSymFunction,
    ): LuaType {
        val returned = (function.declaredReturns ?: function.inferredReturns).firstOrNull()
        if (returned != null) return termType(site, returned)
        return if (function.declaredReturns != null) LuaPrimitiveType.VOID else LuaPrimitiveType.UNKNOWN
    }

    /** BUG-38: the file is the project's own source, not a library root (`LuaTypesVisitor.isProjectSource`'s rule). */
    private fun isProjectSource(fileId: Int): Boolean {
        val file = VirtualFileManager.getInstance().findFileById(fileId) ?: return false
        val index = ProjectFileIndex.getInstance(context.project)
        return index.isInContent(file) && !index.isInLibrary(file)
    }

    /**
     * A term read at [site]: an unbound generic stays generic, with its bound (BUG-151), and a union or a class's
     * arguments convert term-wise. BUG-144: evaluated, `Result<T, E>` is the bare class plus `Result<unknown,
     * unknown>`, and each such pair in a generic class's signatures adds another instantiation family to the checked
     * graph.
     */
    private fun termType(
        site: LuaLinkSite,
        term: LuaSymType,
    ): LuaType {
        if (term is LuaSymType.Union) return LuaUnionType(term.members.mapTo(LinkedHashSet()) { termType(site, it) })
        if (term is LuaSymType.ClassRef && term.args.isNotEmpty()) {
            return LuaParameterizedType(LuaTypeReference(term.name, context), term.args.map { termType(site, it) })
        }
        val value = reader.evalIn(site, term)
        val unbound = value == UNBOUND
        return when {
            term is LuaSymType.Generic && unbound -> LuaGenericType(term.name, genericBound(site, term))
            term is LuaSymType.Capture && unbound -> LuaGenericType(term.name, capture = true)
            else -> toLuaType(value)
        }
    }

    /** The bound its declaring function gives [generic] in [site]'s file; null for a class's generic or none. */
    private fun genericBound(
        site: LuaLinkSite,
        generic: LuaSymType.Generic,
    ): LuaType? {
        val functions = site.file.summary.functions
        val function = functionOfScope(generic.scope)?.let { functions.getOrNull(it) } ?: return null
        return boundType(site, function, function.generics.indexOf(generic.name))
    }

    /** [function]'s [index]th generic's bound, evaluated, so a bound naming a generic cannot recurse. */
    private fun boundType(
        site: LuaLinkSite,
        function: LuaSymFunction,
        index: Int,
    ): LuaType? = function.bounds.getOrNull(index)?.let { toLuaType(reader.evalIn(site, it)) }

    /** Risks-and-gaps Gap 2.2: the `LuaFuncDecl` at the first function node's recorded offset, else null. */
    private fun declarationOf(value: LuaLinkValue): LuaFuncDecl? {
        if (!locateSources) return null
        val ref =
            value.atoms
                .filterIsInstance<LuaLinkAtom.Node>()
                .firstOrNull { it.ref.kind == NodeKind.FUNCTION }
                ?.ref ?: return null
        val offset =
            reader
                .fileOf(ref)
                ?.summary
                ?.locations
                ?.functions
                ?.getOrNull(ref.local) ?: return null
        return elementAt(ref.fileId, offset, LuaFuncDecl::class.java)
    }

    /** BUG-150: a method's name, where the recursive engine's value route anchors it (`LuaFuncNameMethod`). */
    private fun nameOf(decl: LuaFuncDecl): PsiElement =
        decl.funcName.funcNameMethod ?: decl.funcName.funcNamePropertyList.lastOrNull() ?: decl

    /** BUG-150: the `@field` tag of the first part that declares [field]. */
    private fun declaredFieldSource(
        parts: List<Pair<LuaLinkFile, LuaSymTable>>,
        field: String,
    ): PsiElement? {
        if (!locateSources) return null
        val (file, table) = parts.firstOrNull { (_, table) -> field in table.declaredFields } ?: return null
        return fieldSource(file, table, field)
    }

    /** BUG-150: the `@field` tag at the offset [table] recorded for [field], or null when none was recorded. */
    private fun fieldSource(
        file: LuaLinkFile,
        table: LuaSymTable,
        field: String,
    ): PsiElement? {
        if (!locateSources || field !in table.declaredFields) return null
        val offset = file.summary.locations.fieldOffset(table.local, table.declaredFields.indexOf(field)) ?: return null
        return elementAt(file.fileId, offset, LuaCatsFieldTag::class.java)
    }

    /** The [kind] element starting at [offset] in file [fileId], read through its PSI (Gap 2.2's cost, DR-19). */
    private fun <T : PsiElement> elementAt(
        fileId: Int,
        offset: Int,
        kind: Class<T>,
    ): T? {
        val file = VirtualFileManager.getInstance().findFileById(fileId) ?: return null
        val leaf = PsiManager.getInstance(context.project).findFile(file)?.findElementAt(offset) ?: return null
        return PsiTreeUtil.getParentOfType(leaf, kind, false)?.takeIf { it.textRange.startOffset == offset }
    }

    companion object {
        private val UNBOUND = LuaLinkValue.of(LuaLinkAtom.Unknown("generic"))

        /** The builtin type names that have a `---@class` in every bundled `builtin.lua`; `lightuserdata` has none. */
        private val BUILTIN_CLASSES = setOf("thread", "userdata")

        /** DR-19: false skips every source lookup, so a sweep can price it. */
        @TestOnly
        @Volatile
        internal var locateSources = true
    }
}
