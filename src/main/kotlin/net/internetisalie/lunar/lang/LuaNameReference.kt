package net.internetisalie.lunar.lang

import com.intellij.openapi.util.TextRange
import com.intellij.psi.*
import com.intellij.psi.impl.source.resolve.ResolveCache
import com.intellij.psi.search.GlobalSearchScope
import com.intellij.psi.search.ProjectScope
import com.intellij.psi.stubs.StubIndex
import com.intellij.psi.util.elementType
import net.internetisalie.lunar.lang.indexing.*
import net.internetisalie.lunar.lang.navigation.LuaGlobalAssignmentNavigation
import net.internetisalie.lunar.lang.navigation.LuaMemberFieldNavigation
import net.internetisalie.lunar.lang.path.PathConfiguration
import net.internetisalie.lunar.lang.psi.LuaColonCallResolution
import net.internetisalie.lunar.lang.psi.LuaDeclarationSite
import net.internetisalie.lunar.lang.psi.LuaElementTypes
import net.internetisalie.lunar.lang.psi.LuaFile
import net.internetisalie.lunar.lang.psi.LuaFuncDecl
import net.internetisalie.lunar.lang.psi.LuaFuncNameMethod
import net.internetisalie.lunar.lang.psi.LuaFuncNameProperty
import net.internetisalie.lunar.lang.psi.LuaIndexExpr
import net.internetisalie.lunar.lang.psi.LuaLocalVarDecl
import net.internetisalie.lunar.lang.psi.LuaMemberResolution
import net.internetisalie.lunar.lang.psi.LuaNameRef
import net.internetisalie.lunar.lang.psi.LuaResolveUtil
import net.internetisalie.lunar.lang.psi.LuaVar
import net.internetisalie.lunar.lang.psi.LuaVarList
import net.internetisalie.lunar.lang.psi.LuaVarSuffix
import net.internetisalie.lunar.lang.psi.types.LuaLookupIndex
import net.internetisalie.lunar.lang.psi.types.LuaLookupKey
import net.internetisalie.lunar.lang.psi.types.LuaLookupScope
import net.internetisalie.lunar.lang.psi.types.LuaTypesVisitor
import net.internetisalie.lunar.project.PlatformLibraryIndex
import org.jetbrains.annotations.VisibleForTesting
import java.util.concurrent.atomic.AtomicInteger

class LuaNameReference(
    element: PsiElement,
    textRange: TextRange,
) : PsiReferenceBase<PsiElement?>(element, textRange),
    PsiPolyVariantReference {
    private val name = element.text.substring(textRange.startOffset, textRange.endOffset)

    /**
     * NAV-13: a colon call's member name is a table key, not a variable, so it resolves through the
     * receiver's type and **never** falls through to the lexical path below — an answer from that
     * path is unsound for it (design §3.6 decision 1; the pre-feature code bound 441 of the corpus's
     * colon member names to a local, a local function or an unrelated global).
     *
     * The branch sits here rather than in [doMultiResolve] because
     * `LuaColonCallResolution`'s in-progress guard makes the answer depend on *when* it is asked:
     * `ResolveCache` would retain the mid-build refusal for the rest of the PSI generation, leaving
     * every colon call in that file resolving to nothing. Bypassing the cache costs 2 `WRITE` and 1
     * `READ` root resolutions over 160 consecutive resolutions — BUG-473's `RootMemo` absorbs the
     * repeats (design §3.6 decision 2).
     *
     * MAINT-53 holds a dot member to the same rule: while its file's snapshot is under construction it
     * resolves by text, uncached, so the typed lookup never nests inside the build (TC-18) and a
     * mid-build answer never outlives it. A suffixed colon call answers nothing in that state (TC-24).
     */
    override fun multiResolve(incompleteCode: Boolean): Array<ResolveResult> {
        val hostElement = myElement ?: return ResolveResult.EMPTY_ARRAY
        if (LuaColonCallResolution.isColonCallMemberName(hostElement)) return colonCallResults(hostElement)
        if (LuaMemberResolution.isMemberName(hostElement) &&
            LuaTypesVisitor.isSnapshotUnderConstruction(hostElement.containingFile)
        ) {
            return resolveByText(incompleteCode)
        }
        return ResolveCache
            .getInstance(hostElement.project)
            .resolveWithCaching(this, RESOLVER, /* needToPreventRecursion = */ false, incompleteCode)
    }

    private fun colonCallResults(hostElement: PsiElement): Array<ResolveResult> {
        val nameRef = hostElement as? LuaNameRef ?: return ResolveResult.EMPTY_ARRAY
        if (LuaMemberResolution.isSuffixedColonCall(nameRef)) {
            if (LuaTypesVisitor.isSnapshotUnderConstruction(nameRef.containingFile)) return ResolveResult.EMPTY_ARRAY
            return resolveResultsOf(LuaMemberResolution.typedTargets(nameRef))
        }
        val target = LuaColonCallResolution.declarationLeafOf(hostElement) ?: return ResolveResult.EMPTY_ARRAY
        return arrayOf(PsiElementResolveResult(target))
    }

    /**
     * The receiver's type answers first for a member name; the text path answers only where the type
     * declares nothing (MAINT-53-08). A member of a local initialised from a table constructor keeps
     * same-file text matches only: no other file's `M` is that table (MAINT-53-07).
     */
    private fun doMultiResolve(incompleteCode: Boolean): Array<ResolveResult> {
        val nameRef = myElement as? LuaNameRef
        if (nameRef == null || !LuaMemberResolution.isMemberName(nameRef)) return resolveByText(incompleteCode)
        val typed = LuaMemberResolution.typedTargets(nameRef)
        if (typed.isNotEmpty()) return resolveResultsOf(typed)
        val textResults = resolveByText(incompleteCode)
        if (!LuaMemberResolution.isConstructedLocalHead(nameRef)) return textResults
        val hostFile = nameRef.containingFile
        return textResults.filter { it.element?.containingFile == hostFile }.toTypedArray()
    }

    private fun resolveResultsOf(targets: List<PsiElement>): Array<ResolveResult> =
        targets.map { PsiElementResolveResult(it) as ResolveResult }.toTypedArray()

    private fun resolveByText(incompleteCode: Boolean): Array<ResolveResult> {
        RESOLVE_INVOCATIONS.incrementAndGet() // TC-03 observation seam: counts un-cached compute entries.
        val element = myElement ?: return emptyArray()
        val results = mutableListOf<ResolveResult>()

        // === PHASE 1: Local Resolution (LAZY) ===
        // Sole owner of the bottom-up scope walk is LuaResolveUtil.scopeCrawlUp (§2.1, §3.3). It
        // passes `prev` (the child ascended from) as `lastParent`, excluding the reference's own
        // declaring statement from scope — so the RHS of a self-referential `local x = x` resolves to
        // the outer/undeclared `x`, not the new local (Lua §3.3.3/§3.5). TC-02 locks this.
        val lexicalTarget = lexicalTargetOf(element)
        if (lexicalTarget != null) {
            results.add(PsiElementResolveResult(lexicalTarget))
            return results.toTypedArray()
        }

        // === PHASE 2: External Resolution ===
        // Only proceed if local resolution failed. A table key names no file-scope binding (MAINT-53).
        val referenceName = name
        if (!namesATableKey(element)) {
            val platformQuery =
                VirtualFilesQuery(
                    GlobalSearchScope.allScope(element.project),
                    PlatformLibraryIndex.getPackageFiles(element.project),
                )
            val requiresQuery =
                RequiredFilesQuery(
                    ProjectScope.getProjectScope(element.project),
                    PathConfiguration.getProjectSourcePathPatterns(element.project),
                    (element.containingFile as? LuaFile)?.let { fileRequires(it) } ?: emptyList(),
                )

            val importedResults = queryFiles(platformQuery, requiresQuery)

            importedResults.forEach { filesQueryResults ->
                filesQueryResults.results.forEach { filesQueryResult ->
                    collectFileResults(results, referenceName, filesQueryResult)
                }
            }
        }

        val project = element.project
        val scope = GlobalSearchScope.allScope(project)

        val qualifiedName = getQualifiedName(element)

        if (qualifiedName != null) {
            // A dotted member access `a.b`: resolve `b` only through the receiver-qualified name.
            // The bare-name lookups below treat the short name as a *receiver* (the declaration index
            // is keyed by receiver), so a bare "path" lookup for `package.path` would pull in every
            // `path.*` function of an unrelated module. Restrict member segments to the qualified name.
            StubIndex
                .getElements(
                    LuaGlobalDeclarationIndex.KEY,
                    qualifiedName,
                    project,
                    scope,
                    LuaFuncDecl::class.java,
                ).forEach { decl ->
                    results.add(PsiElementResolveResult(decl))
                }
            // NAV-12: a dotted field assignment `receiver.field = value` (not stubbed) is reachable by
            // its qualified name through the member-field index — keyed by the full name, so it never
            // collides with an unrelated `path.*` module.
            LuaMemberFieldNavigation.find(project, qualifiedName, scope).forEach { field ->
                if (field != element) results.add(PsiElementResolveResult(field))
            }
            return results.distinctBy { it.element }.toTypedArray()
        }

        if (namesATableKey(element)) return results.distinctBy { it.element }.toTypedArray()

        // BUG-510: LuaClassNameIndex and LuaAliasIndex are NOT consulted here. Every entry in them is
        // a `local` that hosts a `---@class`/`---@alias` tag, and a local is never a variable in
        // another file — the tag makes its name a project-wide TYPE, which the type engine resolves
        // through those indexes itself. Reading them here made `local K = {}` under `---@class K`
        // resolve as a global in every file, so a bare `K` elsewhere was never reported undeclared.
        StubIndex
            .getElements(
                LuaGlobalDeclarationIndex.KEY,
                referenceName,
                project,
                scope,
                LuaFuncDecl::class.java,
            ).forEach { decl ->
                results.add(PsiElementResolveResult(decl))
            }

        // BUG-391: a bare global assigned at file scope anywhere in the project. The queries above
        // reach only platform libraries and files this one `require`s, but a Lua global is visible
        // everywhere once assigned — sharing an application object through a global is idiomatic,
        // and without this every such use was reported undeclared.
        //
        // READ uses only. A write target (`x = 1`) must keep resolving to nothing: it is the site
        // that *creates* the global, so letting it resolve — to itself, or to a later assignment of
        // the same name — would make `x = 1` look already-declared. That silently suppressed the
        // "Create local variable" intention and stopped LuaGlobalCreationInspection seeing a
        // creation at all.
        if (!isBareWriteTarget(element)) {
            LuaGlobalAssignmentNavigation.find(project, referenceName, scope).forEach { target ->
                if (target != element && target.parent != element) {
                    results.add(PsiElementResolveResult(target))
                }
            }
        }

        return results.distinctBy { it.element }.toTypedArray()
    }

    /**
     * The lexical binding [element] reads, or null. A segment after the head of a function name —
     * `m` in `function t:m()` or `function t.m()` — is a table key, never a variable, so no local,
     * parameter or function name can be its target. Without this exclusion it captured any
     * same-named binding in scope: `local m = {}; function m:m() end` made the method name a usage
     * of the local, and renaming the local rewrote the method (BUG-476). A member of an index
     * expression, `config.timeout`, is a table key in the same way (BUG-512).
     */
    private fun lexicalTargetOf(element: PsiElement): PsiElement? {
        if (namesATableKey(element)) return null
        val processor = LuaScopeProcessor(name)
        LuaResolveUtil.scopeCrawlUp(processor, element)
        return processor.result
    }

    /**
     * True when [element] is a table key — a function-name segment after the head, or a member of an
     * index expression — and so never a variable: no lexical, bare-name or file-binding answer applies.
     */
    private fun namesATableKey(element: PsiElement): Boolean {
        val segment = element.parent
        return segment is LuaFuncNameProperty || segment is LuaFuncNameMethod || segment is LuaIndexExpr
    }

    /**
     * True when [host] is a FILE-LOCAL declaration site — a `local`, a parameter, a `for` variable
     * or a `local function`. Such a name introduces a NEW lexical binding; it is never a use of the
     * outer binding of the same name that it shadows.
     *
     * Without this, [resolve] makes it look like one. [LuaResolveUtil.scopeCrawlUp] excludes the
     * reference's own declaring statement from scope — deliberately, so the RHS of `local x = x`
     * reads the OUTER `x` — but that also means an inner `local x`'s own name resolves outward to
     * the outer `x`, and the identity test below then reports it as a usage.
     *
     * Measured on REFACT-01 Phase 2, not inferred. Renaming the outer `x` of
     * `local x = 1 / do local x = 2; print(x) end / print(x)` produced
     * `local y = 1 / do local y = 2; print(x) end / print(y)`: the inner DECLARATION rewritten and
     * its own usage left behind, which is BUG-457's silent-corruption shape reintroduced by the
     * rename that exists to remove it. Design §6 claimed this case was "handled by resolution, not
     * by rename"; it was not, and REFACT-01-03 is the requirement it fails.
     *
     * Restricted to file-local kinds because shadowing is lexical. A global declaration site is
     * left exactly as it was: multiple declarations of one global are an ambiguity for the rename
     * conflict detector to report (design §3.4 C4), not something to silently drop from a search.
     */
    private fun shadowsRatherThanUses(host: LuaNameRef): Boolean {
        val declaredLeaf = host.identifier ?: return false
        return LuaDeclarationSite.kindOf(declaredLeaf)?.isFileLocal == true
    }

    /** `x` in `x = 1` — the assignment target itself, as opposed to a read of `x`. */
    private fun isBareWriteTarget(element: PsiElement): Boolean {
        val luaVar = element.parent as? LuaVar ?: return false
        return luaVar.varSuffixList.isEmpty() && luaVar.parent is LuaVarList
    }

    private fun getQualifiedName(element: PsiElement): String? {
        if (element !is LuaNameRef) return null
        val parent = element.parent
        if (parent is LuaIndexExpr) {
            val isDot = parent.node.findChildByType(LuaElementTypes.DOT) != null
            if (!isDot) return null

            val varSuffix = parent.parent as? LuaVarSuffix ?: return null
            val luaVar = varSuffix.parent as? LuaVar ?: return null

            val sb = StringBuilder()
            val baseNameRef = luaVar.nameRef
            if (baseNameRef == null) {
                // System.out.println("  No base name ref in var")
                return null
            }
            sb.append(baseNameRef.text)

            for (suffix in luaVar.varSuffixList) {
                val indexExpr = suffix.indexExpr
                if (indexExpr.node.findChildByType(LuaElementTypes.DOT) != null) {
                    val mNameRef = indexExpr.nameRef
                    if (mNameRef != null) {
                        sb.append(".")
                        sb.append(mNameRef.text)
                        if (mNameRef == element) {
                            val result = sb.toString()
                            // System.out.println("  Reconstructed qualified name: $result")
                            return result
                        }
                    } else {
                        break
                    }
                } else {
                    break
                }
            }
        }
        return null
    }

    private fun collectFileResults(
        results: MutableList<ResolveResult>,
        referenceName: String,
        filesQueryResult: FilesQueryResult,
    ) {
        val psiFile =
            PsiManager.getInstance(element.project).findFile(filesQueryResult.packageFile.virtualFile) ?: return
        filesQueryResult.bindings.forEach { binding ->
            if (binding.name != referenceName) return@forEach
            val targetElement = psiFile.findElementAt(binding.textOffset) ?: return@forEach
            results.add(PsiElementResolveResult(targetElement))
        }
    }

    /**
     * MAINT-69 design §3.7 — the index keys [resolveByText] queries for this reference, in its phase
     * order, so a caller inside a snapshot build can record them even when `ResolveCache` serves the
     * answer. [resolveByText]'s file-bindings query is not keyed (MAINT-69 risks Risk 1.2).
     */
    internal fun lookupKeys(): List<LuaLookupKey> {
        val element = myElement ?: return emptyList()
        if (lexicalTargetOf(element) != null) return emptyList()
        val qualifiedName = getQualifiedName(element)
        if (qualifiedName != null) {
            return listOf(
                allScopeKey(LuaLookupIndex.GLOBAL_DECLARATION, qualifiedName),
                allScopeKey(LuaLookupIndex.MEMBER_FIELD, qualifiedName),
            )
        }
        if (namesATableKey(element)) return emptyList()
        val declarationKey = allScopeKey(LuaLookupIndex.GLOBAL_DECLARATION, name)
        if (isBareWriteTarget(element)) return listOf(declarationKey)
        return listOf(declarationKey, allScopeKey(LuaLookupIndex.GLOBAL_ASSIGNMENT, name))
    }

    private fun allScopeKey(
        index: LuaLookupIndex,
        key: String,
    ): LuaLookupKey = LuaLookupKey(index, LuaLookupScope.ALL, key)

    override fun resolve(): PsiElement? {
        val resolveResults = multiResolve(false)
        return if (resolveResults.size == 1) resolveResults[0].element else null
    }

    override fun isReferenceTo(element: PsiElement): Boolean {
        // A declaration's own name is not a usage of itself — exclude it from Find Usages
        // (otherwise the declaration site, which resolves to itself, is counted as a usage).
        val self = myElement
        if (self is LuaNameRef && self.identifier === element) return false
        if (self is LuaNameRef && shadowsRatherThanUses(self)) return false
        if (element.elementType != LuaElementTypes.IDENTIFIER || element.text != name) return false
        val resolved = resolve() ?: return false
        // Phase-1 (local) resolution returns the IDENTIFIER leaf; Phase-2 (stub-index, cross-file)
        // returns the declaration element — normalize the latter to its name identifier so a
        // cross-file usage still matches the declaration's leaf target.
        return resolved === element || declarationIdentifier(resolved) === element
    }

    /**
     * REFACT-01: the function branch goes through [LuaDeclarationSite.functionNameLeafOf], so a
     * dotted `function M.run()` normalises to `run` — the segment the declaration actually names.
     * It used to fall through to the bare `nameRef`, i.e. the RECEIVER `M`, which made
     * [isReferenceTo] false for every `M.run()` call site.
     *
     * `decl.funcName` is the one generated `@NotNull` getter still dereferenced on a node whose
     * child `funcDecl ::= FUNCTION funcName funcBody`'s `pin = 1` (`lua.bnf:189-190`) allows to be
     * absent — and it is unreachable, which is why it stays. A nameless `funcDecl` stubs under the
     * key `""` (`LuaFuncStubElementType.kt:24`, which reads the node precisely so it does not
     * raise), and every `decl` arriving here came from `StubIndex.getElements(…, referenceName, …)`
     * with `referenceName` taken from a `LuaNameRef`'s IDENTIFIER text, which is never empty. The
     * reasoning lived nowhere in the code before REFACT-01 Phase 2; a grammar change that lets an
     * empty name be indexed is what invalidates it.
     *
     * MAINT-53 adds a second source: `LuaMemberResolution.typedTargets` returns a [LuaFuncDecl] from
     * `LuaMemberDeclarations.declarationOf` for a member found by `resolveMember(nameRef.text)`, so its
     * name is the reference's non-empty text as well.
     */
    private fun declarationIdentifier(decl: PsiElement): PsiElement? =
        when (decl) {
            is LuaFuncDecl -> LuaDeclarationSite.functionNameLeafOf(decl.funcName)
            is LuaLocalVarDecl ->
                decl.attNameList
                    .firstOrNull()
                    ?.nameRef
                    ?.identifier
            else -> null
        }

    /**
     * REFACT-01 §2.5 — rewrite this usage's name in place. `RenameUtil.rename` reaches every
     * collected usage through here, so without it a rename rewrites the declaration and leaves
     * every usage bound to the old name (BUG-457).
     *
     * An override rather than a registered `elementManipulator`: `PsiReferenceBase.getRangeInElement`
     * returns the range given to the constructor, so a manipulator is reached only from this method
     * and `bindToElement`. The host is always a [LuaNameRef] — the sole construction site is
     * `LuaNameRefBaseImpl.getReference` (`LuaBaseElements.kt:117-124`), and its `setName` already
     * performs the correct AST swap (`:83-92`) — which is what makes the cast total and mirrors
     * [LuaLabelReference.handleElementRename], in production since REFACT-04.
     */
    override fun handleElementRename(newElementName: String): PsiElement {
        val host = myElement ?: error("LuaNameReference outlived its host element")
        return (host as? PsiNamedElement)?.setName(newElementName) ?: host
    }

    override fun getVariants(): Array<Any> {
        // Code completion: return empty for now
        // (Modern IntelliJ uses CompletionContributor instead of PsiReference.getVariants())
        return emptyArray()
    }

    companion object {
        // Static singleton so the ResolveCache key identity is stable across calls (a per-call
        // lambda would defeat the cache). needToPreventRecursion=false: Lua name resolution has no
        // reference->reference recursion (Phase-2 uses the stub index, not .resolve()).
        private val RESOLVER =
            ResolveCache.PolyVariantResolver<LuaNameReference> { ref, incomplete -> ref.doMultiResolve(incomplete) }

        /** TC-03 observation seam: counts entries into [resolveByText] (the un-cached text path). */
        @VisibleForTesting
        internal val RESOLVE_INVOCATIONS = AtomicInteger()
    }
}
