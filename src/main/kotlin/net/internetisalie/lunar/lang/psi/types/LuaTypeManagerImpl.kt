package net.internetisalie.lunar.lang.psi.types

import com.intellij.openapi.progress.ProcessCanceledException
import com.intellij.openapi.progress.ProgressManager
import com.intellij.openapi.project.DumbService
import com.intellij.openapi.project.IndexNotReadyException
import com.intellij.openapi.project.Project
import com.intellij.psi.PsiElement
import com.intellij.psi.PsiFile
import com.intellij.psi.PsiManager
import com.intellij.psi.search.GlobalSearchScope
import com.intellij.psi.stubs.StubIndex
import com.intellij.psi.util.CachedValue
import com.intellij.psi.util.CachedValueProvider
import com.intellij.psi.util.CachedValuesManager
import com.intellij.psi.util.PsiModificationTracker
import com.intellij.psi.util.PsiTreeUtil
import com.intellij.util.indexing.FileBasedIndex
import net.internetisalie.lunar.lang.indexing.LuaAliasIndex
import net.internetisalie.lunar.lang.indexing.LuaCatsTypeNameIndex
import net.internetisalie.lunar.lang.indexing.LuaClassNameIndex
import net.internetisalie.lunar.lang.indexing.LuaGlobalAssignmentIndex
import net.internetisalie.lunar.lang.indexing.LuaGlobalDeclarationIndex
import net.internetisalie.lunar.lang.indexing.LuaReceiverMember
import net.internetisalie.lunar.lang.indexing.LuaReceiverMemberIndex
import net.internetisalie.lunar.lang.path.resolveModuleCandidates
import net.internetisalie.lunar.lang.psi.LuaFile
import net.internetisalie.lunar.lang.psi.LuaFuncDecl
import net.internetisalie.lunar.lang.psi.LuaLocalVarDecl
import net.internetisalie.lunar.lang.psi.LuaPsiImplUtil
import net.internetisalie.lunar.luacats.lang.psi.LuaCatsClassTag
import net.internetisalie.lunar.luacats.lang.psi.LuaCatsComment
import net.internetisalie.lunar.luacats.lang.psi.LuaCatsDeclarations
import org.jetbrains.annotations.VisibleForTesting

class LuaTypeManagerImpl(
    private val project: Project,
) : LuaTypeManager {
    /**
     * TYPE-11 §2.4 / §3.6 — a memoized answer stored **together with** the provenance of the files
     * that produced it.
     *
     * Design §9 offered two shapes for this: a fourth `CachedValue<Map<String, SourceFrame>>`
     * alongside the three type caches, or co-location. Co-location is taken. The parallel map needed
     * a `"type:" / "module:" / "global:"` key prefix scheme to merge three namespaces into one new
     * map, and — because four `CachedValue`s are read at four different moments — a drift guard for
     * the state "type cached, frame gone", which §3.6 shows is reachable single-threaded: the door
     * reads `globalCache.value` into a local, a `PsiModificationTracker` tick lands, and the next
     * `sourceCache.value` read recomputes to a fresh empty map. That state replays as "no sources",
     * which is §3.6's own unsound case re-created through the cache. Here the frame travels *inside*
     * the entry, so the state does not exist to guard: whichever map instance the local points at,
     * an answer and its provenance were written and are read as one object.
     */
    private data class CachedAnswer(
        val resolvedType: LuaType?,
        val sourceFrame: LuaTypeSourceRecorder.SourceFrame,
    ) {
        val fingerprint: LuaTypeDigest by lazy { LuaTypeFingerprint.of(resolvedType) }
    }

    private val typeCache: CachedValue<MutableMap<String, CachedAnswer>> =
        CachedValuesManager.getManager(project).createCachedValue(
            {
                CachedValueProvider.Result.create(
                    java.util.Collections.synchronizedMap(mutableMapOf<String, CachedAnswer>()),
                    PsiModificationTracker.getInstance(project),
                )
            },
            // trackValue =
            false,
        )

    private val moduleCache: CachedValue<MutableMap<String, CachedAnswer>> =
        CachedValuesManager.getManager(project).createCachedValue(
            {
                CachedValueProvider.Result.create(
                    java.util.Collections.synchronizedMap(mutableMapOf<String, CachedAnswer>()),
                    PsiModificationTracker.getInstance(project),
                )
            },
            // trackValue =
            false,
        )

    private val globalCache: CachedValue<MutableMap<String, CachedAnswer>> =
        CachedValuesManager.getManager(project).createCachedValue(
            {
                CachedValueProvider.Result.create(
                    java.util.Collections.synchronizedMap(mutableMapOf<String, CachedAnswer>()),
                    PsiModificationTracker.getInstance(project),
                )
            },
            // trackValue =
            false,
        )

    /**
     * Runs [body] with a fresh recording frame open and stores its answer beside the frame that
     * produced it (design §3.6 step 3).
     *
     * No replay into the caller is needed here: [LuaTypeSourceRecorder.report] and its siblings
     * write to **every** open frame, so anything [body] consumed already reached the outer frames
     * on the way in (§3.1 step 3). The stored frame exists for the *next* caller, which will get
     * the answer from the cache and never run [body] at all.
     */
    private fun recordInto(
        answerCache: MutableMap<String, CachedAnswer>,
        cacheKey: String,
        body: () -> LuaType?,
    ): CachedAnswer {
        val (resolvedType, sourceFrame) = LuaTypeSourceRecorder.recording(body)
        val answer = CachedAnswer(resolvedType, sourceFrame)
        answerCache[cacheKey] = answer
        return answer
    }

    /**
     * MAINT-67 design §3.2 steps 3–5 — hands a `resolveType` answer to the open frames as a door
     * read: its sources reach them as covered, and the read records the answer's fingerprint with
     * the counter value of each source, so a tracker can re-verify it instead of rebuilding.
     */
    private fun reportTypeAnswer(
        name: String,
        answer: CachedAnswer,
    ) {
        if (LuaTypeSourceRecorder.depth() == 0) return
        LuaTypeSourceRecorder.recordingDoor { LuaTypeSourceRecorder.replay(answer.sourceFrame) }
        val tracker = LuaSourceChangeTracker.getInstance(project)
        val consumed = answer.sourceFrame.urls + answer.sourceFrame.coveredUrls
        val sources = consumed.associateWith { tracker.countOf(it) }
        LuaTypeSourceRecorder.reportDoorRead(LuaDoorRead(name, answer.fingerprint, sources))
    }

    /** MAINT-67 design §2.3 — the fingerprint of the current answer for [name], resolved from [context]. */
    internal fun typeFingerprint(
        name: String,
        context: PsiElement,
    ): LuaTypeDigest {
        val resolved = resolveType(name, context)
        return typeCache.value[name]?.fingerprint ?: LuaTypeFingerprint.of(resolved)
    }

    private val resolvingModules = ThreadLocal.withInitial { mutableSetOf<String>() }
    private val resolvingTypes = ThreadLocal.withInitial { mutableSetOf<String>() }
    private val resolvingGlobals = ThreadLocal.withInitial { mutableSetOf<String>() }

    override fun resolveType(
        name: String,
        context: PsiElement,
    ): LuaType? {
        LuaPrimitiveType.PRIMITIVES[name]?.let { return it }
        if (LuaTypeEngineSwitch.isLinked()) return linkedType(name, context)
        // BUG-432: the same guard resolveGlobal has carried since BUG-395. doResolveType queries the
        // stub and file-based indexes, which throw IndexNotReadyException while the IDE is indexing —
        // and the catch below turned that into a user-visible internal-error report. A primitive is
        // resolved above this line because it needs no index at all.
        if (DumbService.isDumb(project)) return null
        val cache = typeCache.value
        cache[name]?.let {
            reportTypeAnswer(name, it)
            return it.resolvedType
        }
        if (name in resolvingTypes.get()) return null // Break reentrant cycles

        return try {
            resolvingTypes.get().add(name)
            val answer =
                recordInto(cache, name) { LuaTypeSourceRecorder.recordingDoor { doResolveType(name, context) }.first }
            reportTypeAnswer(name, answer)
            answer.resolvedType
        } catch (e: ProcessCanceledException) {
            throw e
        } catch (e: IndexNotReadyException) {
            // BUG-432, and the half that matters more than the guard: this is control flow, exactly
            // like ProcessCanceledException — the indexes are not built yet, nothing has gone wrong.
            // Logger.error surfaces an "IDE internal error" to the user. The guard above cannot make
            // this branch unreachable: dumb mode can begin between the check and the query.
            throw e
        } catch (e: Exception) {
            logError("Error resolving type $name", e)
            throw e
        } finally {
            resolvingTypes.get().remove(name)
        }
    }

    /**
     * TYPE-25 design §3.7: a class or alias through its linked door, with no guard and no base forced, because
     * bases are cut to a DAG before conversion (Cycle cut); design §3.8 states why this cannot deadlock. A name
     * holding `<` keeps [resolveParameterized], whose head comes back through [resolveType].
     */
    private fun linkedType(
        name: String,
        context: PsiElement,
    ): LuaType? = if ('<' in name) resolveParameterized(name, context) else LuaLinkedTypes.classType(name, context)

    override fun resolveModule(
        moduleName: String,
        context: PsiElement,
    ): LuaType? {
        if (LuaTypeEngineSwitch.isLinked()) return LuaLinkedTypes.moduleType(moduleName, context)
        val cache = moduleCache.value
        cache[moduleName]?.let {
            LuaTypeSourceRecorder.replay(it.sourceFrame)
            return it.resolvedType
        }

        val active = resolvingModules.get()
        if (!active.add(moduleName)) {
            // §3.1 step 5d: ANY is non-null, so the caller embeds it and records nothing at all
            // unless the absence is stated. A file that reaches this guard depends on a module the
            // user can create later, and §3.3 has no second chance to revisit the pin (§1.12).
            LuaTypeSourceRecorder.reportAbsence("module:$moduleName")
            return LuaPrimitiveType.ANY // Cycle detected
        }
        try {
            return recordInto(cache, moduleName) { doResolveModule(moduleName, context) }.resolvedType
        } finally {
            active.remove(moduleName)
        }
    }

    /**
     * BUG-395. Keyed on the name alone (a Lua global is one namespace project-wide) and cached until
     * the next PSI modification, because this runs for *every* unbound name reference the type
     * visitor meets — `print`, `pairs`, `table` — and each miss would otherwise re-query the index.
     *
     * [GlobalSearchScope.allScope] rather than `projectScope` is the whole point: library files
     * (bundled stdlib, definition libraries, LuaRocks trees) live outside project scope, which is
     * exactly why their members never appeared.
     */
    override fun resolveGlobal(
        name: String,
        context: PsiElement,
    ): LuaType? {
        if (LuaTypeEngineSwitch.isLinked()) return LuaLinkedTypes.globalType(name, context)
        if (DumbService.isDumb(project)) return null
        val cache = globalCache.value
        // §3.6: the replay carries the absence, because the stored value is the whole frame. Design
        // §3.6 also had this branch re-report the absence directly; co-location makes that
        // redundant — an entry cannot exist without its frame — and two sufficient mechanisms are
        // exactly the shape review rejected in Phase 1, since neither can then be shown to carry
        // the behaviour (`LuaTypeManagerRecordingTest.testAMemoizedAbsenceReplaysAsAnAbsence`).
        cache[name]?.let {
            LuaTypeSourceRecorder.replay(it.sourceFrame)
            return it.resolvedType
        }
        if (!resolvingGlobals.get().add(name)) {
            LuaTypeSourceRecorder.reportAbsence("global:$name")
            return null // Break reentrant cycles
        }
        return try {
            recordInto(cache, name) {
                doResolveGlobal(name, context).also {
                    if (it == null) LuaTypeSourceRecorder.reportAbsence("global:$name")
                }
            }.resolvedType
        } finally {
            resolvingGlobals.get().remove(name)
        }
    }

    private fun doResolveGlobal(
        name: String,
        context: PsiElement,
    ): LuaType? {
        val here = context.containingFile?.originalFile
        // The project's own declaration wins over a bundled stub's (BUG-427). Lua lets a project
        // reassign a stdlib global — `assert = require("luassert")` is how busted does it — and
        // once bare `function assert(...)` declarations became indexable both files declare the
        // name, with nothing but index order deciding. Searching project scope first makes the
        // answer the one the user wrote; the fallback keeps stub-only globals resolvable.
        record(LuaLookupIndex.GLOBAL_ASSIGNMENT, LuaLookupScope.PROJECT, name)
        typeOfGlobalIn(GlobalSearchScope.projectScope(project), name, here)?.let { return it }
        // §3.1 step 5b / §1.10 V2: the whole call succeeds, so §3.1 step 5's absence never fires —
        // yet the answer is exactly the one a project declaration written later out-ranks, by the
        // ordering above. Marked only when the fallback answers; when neither does, step 5 covers it.
        record(LuaLookupIndex.GLOBAL_ASSIGNMENT, LuaLookupScope.ALL, name)
        return typeOfGlobalIn(GlobalSearchScope.allScope(project), name, here)
            ?.also { LuaTypeSourceRecorder.reportRescuedGlobal("global:$name") }
    }

    private fun typeOfGlobalIn(
        scope: GlobalSearchScope,
        name: String,
        exclude: PsiFile?,
    ): LuaType? =
        FileBasedIndex
            .getInstance()
            .getContainingFiles(LuaGlobalAssignmentIndex.KEY, name, scope)
            .asSequence()
            .mapNotNull { PsiManager.getInstance(project).findFile(it) as? LuaFile }
            .filter { it != exclude }
            // §3.5: every file *visited*, not only the one that yields a type. A project file that
            // declares the name without a useful type still decides the answer through the
            // project-scope-first ordering (BUG-427), so its future content is a dependency.
            .onEach { LuaTypeSourceRecorder.reportFile(it) }
            .firstNotNullOfOrNull { globalTypeIn(it, name) }

    /** The type [file] gives the global [name], or null if it declares it without a useful type. */
    private fun globalTypeIn(
        file: LuaFile,
        name: String,
    ): LuaType? {
        val snapshot = LuaTypesSnapshot.forFile(file)
        val graphType = snapshot.getGlobalType(name)
        if (graphType == LuaGraphType.Undefined || graphType == LuaGraphType.Any) return null
        return snapshot.graphTypeToLuaType(graphType)
    }

    /**
     * The type a module file exports, from its stub if that can answer and from live analysis if not.
     *
     * BUG-398: live analysis used to run *only* when the file had no stub at all, so a stub whose
     * `exportedTypeString` was empty — anything the stub builder's narrow `return <local>` / `@type`
     * extraction does not recognise — returned null and the module lost its type outright. Whether a
     * file is stubbed or AST-backed depends on nothing more than whether something happened to load
     * its AST first, so the same `require` resolved differently from one caret to the next.
     */
    private fun getModuleType(
        psiFile: LuaFile,
        context: PsiElement,
    ): LuaType? {
        // §3.5, before the stub fast path: the stub is this file's content just as much as its AST.
        LuaTypeSourceRecorder.reportFile(psiFile)
        psiFile.stub?.exportedTypeString?.let { return TypeParser.parse(it, context) }

        val snapshot = LuaTypesSnapshot.forFile(psiFile)
        val graphType = snapshot.getFileReturnType()
        if (graphType == LuaGraphType.Any || graphType == LuaGraphType.Undefined) return null
        return snapshot.graphTypeToLuaType(classExportOf(graphType))
    }

    /**
     * BUG-98: a `@class` local has two value sources, the class annotation and its constructor table,
     * which the file's return type holds as a union of two tables. They are one runtime table, so fold
     * the anonymous arms' members into the class arm (the class arm's own members win a name clash).
     * Any other union shape is left as it is.
     */
    private fun classExportOf(type: LuaGraphType): LuaGraphType {
        val union = type as? LuaGraphType.Union ?: return type
        val tables = union.types.filterIsInstance<LuaGraphType.Table>()
        val classArm = tables.singleOrNull { it.className != null } ?: return type
        val others = union.types - classArm
        if (others.any { it !is LuaGraphType.Table || it.className != null }) return type
        val constructorMembers = tables.filter { it !== classArm }.flatMap { it.localMembers.entries }
        return classArm.copy(localMembers = constructorMembers.associate { it.key to it.value } + classArm.localMembers)
    }

    /**
     * MAINT-30-03 (§2.5): resolution over the single canonical candidate sequence; the terminal keeps
     * the "skip a found-but-untyped file, try the next pattern" semantic via `firstNotNullOfOrNull`.
     *
     * TYPE-11: the `?:` arm is §3.1 step 5d / §1.12 — B1 in the module door. `ANY` is non-null, so a
     * library whose `require("mymod")` resolves to nothing would otherwise record an empty frame and
     * be pinned; creating `mymod.lua` afterwards never reaches it.
     */
    private fun doResolveModule(
        moduleName: String,
        context: PsiElement,
    ): LuaType =
        resolveModuleCandidates(project, moduleName)
            .firstNotNullOfOrNull { getModuleType(it, context) }
            ?: LuaPrimitiveType.ANY.also { LuaTypeSourceRecorder.reportAbsence("module:$moduleName") }

    /**
     * BUG-399: searched under [GlobalSearchScope.allScope], not `projectScope`.
     *
     * A `---@class` declared in a library file — a bundled stdlib stub, a definition library, a
     * LuaRocks tree — is invisible to project scope by construction, so the class simply did not
     * exist as far as the type manager was concerned and every member of it went missing. This is
     * only observable with a real registered library root: inside a light fixture's own project
     * everything is in project scope, which is why the unit tests for BUG-395 and BUG-398 passed
     * while the live IDE showed nothing.
     *
     * TYPE-11 §3.6: the four `typeCache.value[name] = …` writes this used to make are hoisted into
     * [resolveType]'s [recordInto], so the answer and the frame that produced it are written as one
     * entry. Each of the four stored the value it was about to return under the same key, so the
     * hoist is behaviour-preserving — and it aligns this door with [resolveModule] and
     * [resolveGlobal], which already wrote through the local map instead of re-reading `.value`.
     */
    private fun doResolveType(
        name: String,
        context: PsiElement,
    ): LuaType? {
        if ('<' in name) return resolveParameterized(name, context)
        val scope = GlobalSearchScope.allScope(project)
        record(LuaLookupIndex.CLASS_NAME, LuaLookupScope.ALL, name)
        val classDecls = StubIndex.getElements(LuaClassNameIndex.KEY, name, project, scope, LuaLocalVarDecl::class.java)
        if (classDecls.isNotEmpty()) {
            return materializeClass(name, classDecls)
        }
        // BUG-400: a `---@class` with no stubbed host. LuaCATS tags are not stubbed — they ride a host
        // declaration's stub — and the bundled stdlib stubs declare their classes above a bare global
        // assignment (`---@class package` over `package = {}`), which is not a stubbed PSI type. So
        // LuaClassNameIndex never sees them and `package`, `io`, `os`, `debug`, `coroutine` and `utf8`
        // all resolved to nothing. The file-based LuaCatsTypeNameIndex reads the tag directly and was
        // built for exactly this; it was already wired to Go-to-Class and quick-doc, but not here.
        materializeUnhostedClass(name, project)?.let { return it }

        record(LuaLookupIndex.ALIAS, LuaLookupScope.ALL, name)
        val aliasDecls = StubIndex.getElements(LuaAliasIndex.KEY, name, project, scope, LuaLocalVarDecl::class.java)
        if (aliasDecls.isNotEmpty()) {
            val aliasDecl = aliasDecls.first()
            LuaTypeSourceRecorder.reportFile(aliasDecl.containingFile) // §3.5
            return materializeAlias(name, aliasDecl)
        }
        return null
    }

    /**
     * `Box<string>`: the head resolved through the ordinary door, then instantiated with the parsed
     * arguments (TYPE-14 design §5.9). A non-generic class ignores stray arguments.
     */
    private fun resolveParameterized(
        name: String,
        context: PsiElement,
    ): LuaType? {
        val base = resolveType(name.substringBefore('<').trim(), context)
        // Not a class (`table<K, V>`): no answer, as before this branch, so a graph substitution keeps
        // its memberless `Table("table<number, number>")` rather than the bare `table` primitive.
        if (base !is LuaClassType) return null
        if (base.typeParameters.isEmpty()) return base
        val arguments = LuaGenericInstantiation.typeArgumentsOf(name).map { TypeParser.parse(it, context) }
        return LuaGenericSubstitution.instantiate(base, arguments)
    }

    /**
     * A tag's type string as a lazy reference, or parsed when it spells one of [typeParameters]
     * (design §4.8): `---@field value T` on `---@class Box<T>` is a [LuaGenericType], while the
     * common, non-generic string keeps the cheap reference.
     */
    private fun typeOrReference(
        text: String,
        context: PsiElement,
        typeParameters: Map<String, LuaType?>,
    ): LuaType =
        if (TypeParser.mentionsAny(text, typeParameters.keys)) {
            TypeParser.parse(text, context, typeParameters)
        } else {
            LuaTypeReference(text, context)
        }

    private fun materializeClass(
        name: String,
        decls: Collection<LuaLocalVarDecl>,
    ): LuaType {
        decls.forEach { LuaTypeSourceRecorder.reportFile(it.containingFile) } // §3.5
        val membersMap = mutableMapOf<String, LuaTypeMember>()
        val superTypes = mutableListOf<LuaType>()
        val declaredParts = decls.map { it to hostedParts(it) }
        val typeParameterNames = declaredParts.flatMap { it.second.typeParameterNames }.distinct()
        val classParameters = typeParameterNames.associateWith { null as LuaType? }
        for ((decl, parts) in declaredParts) {
            // Last write wins, as it always has here — deliberately unlike materializeUnhostedClass,
            // which merges several tags for one name and so keeps first-wins.
            parts.members.forEach { member ->
                membersMap[member.name] =
                    LuaTypeMember(
                        member.name,
                        typeOrReference(member.typeName, decl, classParameters),
                        // The tag on the AST path, the host declaration on the stub path (which has no
                        // PSI). Preserved exactly: LuaOverrideLineMarkerProvider uses sourceElement as
                        // gutter navigation targets, so collapsing this to `decl` would silently
                        // regress override navigation — and the parity harness compares names and types
                        // only, so it would not catch that.
                        sourceElement = member.tag ?: decl,
                    )
            }
            parts.superTypeNames.forEach { superTypes.add(typeOrReference(it, decl, classParameters)) }
        }
        LuaImplicitFields.collect(
            classReceiverNames(name, decls),
            decls
                .mapNotNull {
                    it.containingFile
                }.distinct(),
            membersMap,
        )
        // Method-aware members: `function Class:m` / `function Class.fn` declarations are not
        // captured as @field/implicit members, so resolveMember would miss them otherwise.
        val sink = MemberSink(membersMap)
        collectMethodMembers(MethodScan(name, name, null, typeParameterNames), decls, sink)
        return LuaClassType(
            name,
            superTypes,
            membersMap,
            typeParameterNames.map {
                LuaGenericType(it)
            },
            methodTemplates = sink.templates,
        )
    }

    /**
     * Builds the class for a `---@class` that has no host declaration to hang a stub on (BUG-400).
     *
     * The receiver is the class name itself — `package = {}` binds `package`, so there is no separate
     * local to also match, which is why this needs none of [classReceiverNames]' machinery. Members
     * come from the same three places a hosted class uses: `@field` tags on the tag's own comment,
     * implicit `Name.field = …` assignments in the declaring files, and `function Name.fn()` decls.
     */
    private fun materializeUnhostedClass(
        name: String,
        project: Project,
    ): LuaType? {
        val tags = catsClassTags(name, project)
        if (tags.isEmpty()) return null
        tags.forEach { LuaTypeSourceRecorder.reportFile(it.containingFile) } // §3.5

        val membersMap = mutableMapOf<String, LuaTypeMember>()
        val superTypes = mutableListOf<LuaType>()
        val typeParameterNames = tags.flatMap { LuaCatsDeclarations.classTypeParameterNames(it) }.distinct()
        val classParameters = typeParameterNames.associateWith { null as LuaType? }
        tags.forEach { tag ->
            val parts = unhostedParts(tag) ?: return@forEach
            // Two different merge rules, and both are pre-existing behaviour rather than a choice
            // made here. WITHIN one comment a repeated `@field` name is last-wins, because the old
            // code accumulated into a map before returning; ACROSS tags it is first-wins, via the
            // putIfAbsent below, because several `---@class Same` tags merge into one class.
            // Collapsing these into a single putIfAbsent per member reads more simply and silently
            // flips the within-comment case — exactly the drift this feature exists to remove.
            val perComment = LinkedHashMap<String, LuaTypeMember>()
            parts.members.forEach { member ->
                perComment[member.name] =
                    LuaTypeMember(
                        member.name,
                        typeOrReference(member.typeName, tag, classParameters),
                        sourceElement = member.tag ?: tag,
                    )
            }
            perComment.forEach { (memberName, member) -> membersMap.putIfAbsent(memberName, member) }
            // The dropped `if (it !in superTypes)` guard was dead code, so dropping it preserves
            // behaviour rather than changing it: LuaTypeReference has no equals override, so `!in`
            // compared identity, and a fresh reference was constructed per tag on every call — the
            // same object was never re-added. Two `---@class Same` tags that both declare `: P`
            // accumulate two `P` references today and must continue to (locked by TC-10).
            // Substituting a name comparison here would look like a tidy-up and be a silent
            // behaviour change, which is the exact class of drift this feature exists to remove.
            parts.superTypeNames.forEach { superTypes.add(typeOrReference(it, tag, classParameters)) }
        }
        LuaImplicitFields.collect(setOf(name), tags.mapNotNull { it.containingFile }.distinct(), membersMap)
        val sink = MemberSink(membersMap)
        addMethodsOf(MethodScan(name, name, null, typeParameterNames), sink)
        return LuaClassType(
            name,
            superTypes,
            membersMap,
            typeParameterNames.map {
                LuaGenericType(it)
            },
            methodTemplates = sink.templates,
        )
    }

    /** Every `---@class <name>` tag in the project, found through the file-based tag index. */
    private fun catsClassTags(
        name: String,
        project: Project,
    ): List<LuaCatsClassTag> {
        val psiManager = PsiManager.getInstance(project)
        val scope = GlobalSearchScope.allScope(project)
        record(LuaLookupIndex.CATS_TYPE_NAME, LuaLookupScope.ALL, name)
        return FileBasedIndex
            .getInstance()
            .getContainingFiles(LuaCatsTypeNameIndex.KEY, name, scope)
            .mapNotNull { psiManager.findFile(it) as? LuaFile }
            .flatMap { LuaFileDeclarationScan.classTags(it)[name].orEmpty() }
    }

    /**
     * Extraction output — names and type strings, not built engine types — so that the hosted and
     * un-hosted paths can share one shape and each apply its own merge rule to it.
     */
    private data class DeclaredParts(
        val members: List<LuaCatsDeclarations.FieldMember>,
        val superTypeNames: List<String>,
        /** The head's own type parameters, `[T]` for `---@class Box<T>` (TYPE-14-08). */
        val typeParameterNames: List<String> = emptyList(),
    )

    /**
     * What [decl] declares, from whichever source is available.
     *
     * This is the whole of the stub/AST fork now: a stub is a serialized snapshot with no PSI, so
     * the fork cannot be deleted — but with extraction living in [LuaCatsDeclarations] the two arms
     * can only differ in provenance, not in what a tag means.
     */
    private fun hostedParts(decl: LuaLocalVarDecl): DeclaredParts {
        val stub = decl.stub
        if (stub != null) {
            return DeclaredParts(
                members = stub.luacatsFields.map { (n, t) -> LuaCatsDeclarations.FieldMember(n, t, tag = null) },
                // BUG-402: the stub stores the list the extractor produced, so nothing is re-derived
                // here. The `split(',')` this replaces cut `Base<string, number>` into two fragments.
                superTypeNames = stub.luacatsParents,
                typeParameterNames = stub.luacatsTypeParameters,
            )
        }
        val cats =
            net.internetisalie.lunar.lang.psi.LuaPsiImplUtil
                .getCatsComment(decl)
                ?: return DeclaredParts(emptyList(), emptyList())
        val classTag = cats.getClassTagList().firstOrNull()
        return DeclaredParts(
            members = LuaCatsDeclarations.fieldMembers(cats),
            superTypeNames = classTag?.let { LuaCatsDeclarations.parentTypeNames(it) }.orEmpty(),
            typeParameterNames = classTag?.let { LuaCatsDeclarations.classTypeParameterNames(it) }.orEmpty(),
        )
    }

    /**
     * The `@field` members and `: Parent` supertypes declared alongside [tag].
     *
     * Named apart from [hostedParts] deliberately: Kotlin would accept `declaredParts(decl)` and
     * `declaredParts(tag)` as an overload pair, so a half-applied rename would compile.
     */
    private fun unhostedParts(tag: LuaCatsClassTag): DeclaredParts? {
        val cats = PsiTreeUtil.getParentOfType(tag, LuaCatsComment::class.java) ?: return null
        return DeclaredParts(
            LuaCatsDeclarations.fieldMembers(cats),
            LuaCatsDeclarations.parentTypeNames(tag),
        )
    }

    /**
     * Enumerate every `function <receiver>:method` / `function <receiver>.fn` declaration and add it
     * as a function-typed member, reading from stubs only. The result is memoized by the caller
     * (materializeClass is cached in [typeCache], invalidated on PSI modification).
     *
     * BUG-398: the receiver is not always the class name — see [classReceiverNames]. A match on the
     * class name is honoured project-wide, because a class name is a global namespace; a match on a
     * declaring local's name is confined to that local's own file, where the variable exists.
     */
    private fun collectMethodMembers(
        classScan: MethodScan,
        decls: Collection<LuaLocalVarDecl>,
        sink: MemberSink,
    ) {
        addMethodsOf(classScan, sink)
        decls.forEach { decl ->
            val localName = declaredName(decl)?.takeIf { it != classScan.className } ?: return@forEach
            addMethodsOf(classScan.copy(receiver = localName, onlyIn = decl.containingFile), sink)
        }
    }

    /** A class's members as they are collected, and the generic call templates of its methods (Gap 2.9). */
    private class MemberSink(
        val members: MutableMap<String, LuaTypeMember>,
        val templates: MutableMap<String, LuaFunctionType> = mutableMapOf(),
    )

    /**
     * One receiver name to scan for, and the file it is confined to (null = project-wide).
     * [classTypeParameters] are the class head's own, in scope in every method's signature.
     */
    private data class MethodScan(
        val className: String,
        val receiver: String,
        val onlyIn: PsiFile?,
        val classTypeParameters: List<String> = emptyList(),
    )

    /**
     * The candidate members of [MethodScan.receiver] come from [LuaReceiverMemberIndex.membersIn]
     * (design §4.6) — a receiver-keyed lookup — rather than from a scan of every
     * [LuaGlobalDeclarationIndex] key, which visited the whole key space to answer a
     * one-receiver question (COMP-09-01, COMP-09-09's work bound).
     *
     * `membersIn` is the **materialization** door and not `membersOfGlobal`: this consumer wants
     * every declaring file's members unioned, which is what BUG-399's `allScope` is about, where the
     * completion door deliberately takes one file. Collapsing the two is how defect D2 happened.
     *
     * The index is a candidate source, not the answer: the member is only admitted once
     * [declaredMethod] finds a real `LuaFuncDecl` stub behind it, so a member the index knows from
     * an `---@field` or an `R.f = function() end` assignment (both `Kind.FUNCTION`, design §4.3)
     * still contributes nothing here — exactly as the key scan's `LuaFuncDecl` filter did. For the
     * same reason the entry's `kind` is not read: a `FIELD` entry is simply a name with no stub.
     */
    private fun addMethodsOf(
        scan: MethodScan,
        sink: MemberSink,
    ) {
        // allScope, for the same reason doResolveType uses it: `function Class.method` declarations
        // in a library file are a class's members just as much as a project file's are (BUG-399).
        val scope = GlobalSearchScope.allScope(project)
        if (scan.onlyIn == null) record(LuaLookupIndex.RECEIVER_MEMBER, LuaLookupScope.ALL, scan.receiver)
        for (member in LuaReceiverMemberIndex.membersIn(scan.receiver, project, candidateScope(scan, scope))) {
            ProgressManager.checkCanceled()
            if (sink.members.containsKey(member.name)) continue
            val decl = declaredMethod(scan, member, scope) ?: continue
            LuaTypeSourceRecorder.reportFile(decl.containingFile) // §3.5
            val implicitSelf = member.separator == LuaReceiverMember.Separator.COLON
            sink.members[member.name] =
                LuaTypeMember(member.name, funcTypeFromStub(scan, decl, implicitSelf), sourceElement = decl)
            genericTemplateOf(scan, decl, implicitSelf)?.let { sink.templates[member.name] = it }
        }
    }

    /**
     * BUG-501: a scan confined to a declaring local's file takes its candidates from that file
     * alone. `membersIn` keeps one entry per name across files, and which file's entry survives
     * follows the index's per-JVM hash order, so in a union another module's `M.name` (or
     * `M.name = 1`) could stand in for this file's `M:name` and [declaredMethod] would look up the
     * wrong key. From one file, the surviving entry is that file's first declaration of the name,
     * which is COMP-09-07's declared dot/colon rule (first declaration in file order).
     */
    private fun candidateScope(
        scan: MethodScan,
        scope: GlobalSearchScope,
    ): GlobalSearchScope = scan.onlyIn?.let { GlobalSearchScope.fileScope(it) } ?: scope

    /**
     * The `LuaFuncDecl` stub behind one indexed member, or null when there is none in [scope].
     *
     * BUG-398's file confinement lives here: a scan bound to a declaring local's name only honours
     * declarations from that local's own file, where the variable exists.
     */
    private fun declaredMethod(
        scan: MethodScan,
        member: LuaReceiverMember,
        scope: GlobalSearchScope,
    ): LuaFuncDecl? {
        val separator = if (member.separator == LuaReceiverMember.Separator.COLON) ":" else "."
        val qualifiedName = "${scan.receiver}$separator${member.name}"
        if (scan.onlyIn == null) record(LuaLookupIndex.GLOBAL_DECLARATION, LuaLookupScope.ALL, qualifiedName)
        val decls =
            StubIndex.getElements(
                LuaGlobalDeclarationIndex.KEY,
                qualifiedName,
                project,
                scope,
                LuaFuncDecl::class.java,
            )
        return decls.firstOrNull { scan.onlyIn == null || it.containingFile == scan.onlyIn }
    }

    /** What a method's comment declares, read from its stub or, for an AST-backed decl, its comment. */
    private class DeclaredSignature(
        val params: List<LuaCatsDeclarations.ParamDecl>,
        val rawReturn: String?,
        val generics: List<LuaCatsDeclarations.GenericParameter>,
    ) {
        /**
         * `---@param self T` on a `:` method types the receiver the `:` already declares, so it is no
         * argument of its own (BUG-94): counted, it made the member one parameter longer than the
         * function it describes.
         */
        fun withoutImplicitSelf(implicitSelf: Boolean): DeclaredSignature =
            if (!implicitSelf) this else DeclaredSignature(params.filterNot { it.name == "self" }, rawReturn, generics)
    }

    /**
     * Prefer the stub (no AST load) but fall back to the cats comment for AST-backed decls — the stub
     * is null when the method is declared in the file currently being edited, where resolving its
     * `---@return` still matters (NAV-05/06, parameter hints). Mirrors how materializeClass reads
     * @field from either the stub or LuaPsiImplUtil.getCatsComment.
     */
    private fun declaredSignatureOf(decl: LuaFuncDecl): DeclaredSignature {
        decl.stub?.let { return DeclaredSignature(it.luacatsParams, it.luacatsReturnType, it.luacatsGenericParams) }
        val cats =
            net.internetisalie.lunar.lang.psi.LuaPsiImplUtil
                .getCatsComment(decl)
                ?: return DeclaredSignature(emptyList(), null, emptyList())
        return DeclaredSignature(
            LuaCatsDeclarations.params(cats, LuaPsiImplUtil.getParameters(decl.parList)),
            LuaCatsDeclarations.returnTypeName(cats),
            LuaCatsDeclarations.genericParameters(cats),
        )
    }

    /**
     * The names a method signature reads as generics: the class head's first, then the method's own
     * `@generic`s, which shadow a class parameter of the same name (design §5.1 step 3). A bound is
     * parsed with the names declared before it.
     */
    private fun methodTypeParameters(
        classTypeParameters: List<String>,
        generics: List<LuaCatsDeclarations.GenericParameter>,
        context: PsiElement,
    ): Map<String, LuaType?> {
        val typeParameters = LinkedHashMap<String, LuaType?>()
        classTypeParameters.forEach { typeParameters[it] = null }
        generics.forEach { generic ->
            typeParameters[generic.name] =
                generic.boundText?.let { TypeParser.parse(it, context, typeParameters.toMap()) }
        }
        return typeParameters
    }

    /**
     * A method's class member, exactly as before TYPE-14 Phase 5: every type a lazy
     * [LuaTypeReference]. Only the type-parameter **names** are added (TYPE-14-06). The member is
     * graph-inert for a generic signature because a reference to a type expression (`T[]`,
     * `fun(v: T)`) names no class and resolves to `undefined` whenever it is read; parsing it here
     * put a real signature in `@param` order against the in-file function (risks-and-gaps Gap 2.9).
     */
    private fun funcTypeFromStub(
        scan: MethodScan,
        decl: LuaFuncDecl,
        implicitSelf: Boolean,
    ): LuaFunctionType {
        val signature = declaredSignatureOf(decl).withoutImplicitSelf(implicitSelf)
        return methodType(MethodSite(scan, decl, implicitSelf), signature) { LuaTypeReference(it, decl) }
    }

    /**
     * The generic call template of a method (TYPE-14-04): its signature parsed with the class head's
     * parameters and its own `@generic`s, or null when it mentions neither. Read only by a call site
     * that instantiates it, never as the class's member (Gap 2.9).
     */
    private fun genericTemplateOf(
        scan: MethodScan,
        decl: LuaFuncDecl,
        implicitSelf: Boolean,
    ): LuaFunctionType? {
        val signature = declaredSignatureOf(decl)
        val typeParameters = methodTypeParameters(scan.classTypeParameters, signature.generics, decl)
        val texts = signature.params.map { it.typeName } + listOfNotNull(signature.rawReturn)
        if (texts.none { TypeParser.mentionsAny(it, typeParameters.keys) }) return null
        return methodType(MethodSite(scan, decl, implicitSelf, typeParameters), signature) {
            typeOrReference(it, decl, typeParameters)
        }
    }

    /** Where a method is declared, whether a `:` makes `self` implicit, and its parsed bounds (template only). */
    private class MethodSite(
        val scan: MethodScan,
        val decl: LuaFuncDecl,
        val implicitSelf: Boolean,
        val bounds: Map<String, LuaType?> = emptyMap(),
    )

    private fun methodType(
        site: MethodSite,
        signature: DeclaredSignature,
        typeOf: (String) -> LuaType,
    ): LuaFunctionType {
        val params = signature.params.map { LuaParameter(it.name, typeOf(it.typeName), isOptional = it.isOptional) }
        val rawReturn = signature.rawReturn
        // `---@return self` parses to a type literally named "self"; substitute the receiver class.
        val returnType: LuaType =
            when {
                rawReturn == null -> LuaPrimitiveType.UNKNOWN
                rawReturn == "self" -> LuaTypeReference(site.scan.className, site.decl)
                else -> typeOf(rawReturn)
            }
        // `params` is built from `---@param` tags only (stub or cats), so a non-empty list means the
        // user declared this signature and its arity is a contract (BUG-419).
        return LuaFunctionType(
            params,
            returnType,
            typeParameters = signature.generics.map { LuaGenericType(it.name, site.bounds[it.name]) },
            declaredSignature = params.isNotEmpty(),
            implicitSelf = site.implicitSelf,
        )
    }

    private fun materializeAlias(
        name: String,
        decl: LuaLocalVarDecl,
    ): LuaType {
        val stub = decl.stub
        val targetTypeStr =
            if (stub != null) {
                stub.luacatsAliasTarget
            } else {
                val cats =
                    net.internetisalie.lunar.lang.psi.LuaPsiImplUtil
                        .getCatsComment(decl)
                cats?.let { LuaCatsDeclarations.aliasTarget(it) }
            }
        return LuaAliasType(name, LuaTypeReference(targetTypeStr ?: "any", decl))
    }

    /** MAINT-69 design §2.4 — records the index lookup the caller is about to make. */
    private fun record(
        index: LuaLookupIndex,
        scope: LuaLookupScope,
        key: String,
    ) = LuaTypeSourceRecorder.reportLookup(project, LuaLookupKey(index, scope, key))

    override fun inferType(element: PsiElement): LuaType = LuaPrimitiveType.ANY

    override fun createTypeReference(
        name: String,
        context: PsiElement,
    ): LuaType = LuaTypeReference(name, context)

    @VisibleForTesting
    fun clearCache() {
        typeCache.value.clear()
    }

    private fun logError(
        message: String,
        e: Exception,
    ) {
        val log =
            com.intellij.openapi.diagnostic.Logger
                .getInstance(LuaTypeManagerImpl::class.java)
        log.error(message, e)
    }
}
