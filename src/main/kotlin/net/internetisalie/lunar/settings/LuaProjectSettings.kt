package net.internetisalie.lunar.settings

import com.intellij.openapi.application.ApplicationManager
import com.intellij.openapi.components.*
import com.intellij.openapi.project.Project
import com.intellij.openapi.util.ModificationTracker
import com.intellij.openapi.util.SimpleModificationTracker
import com.intellij.psi.PsiManager
import com.intellij.util.xmlb.annotations.Property
import com.intellij.util.xmlb.annotations.Transient
import net.internetisalie.lunar.lang.LuaLanguageLevel
import net.internetisalie.lunar.lang.path.PathConfiguration
import net.internetisalie.lunar.platform.LuaPlatform
import net.internetisalie.lunar.platform.target.PlatformVersionRegistry
import net.internetisalie.lunar.platform.target.Target

@Service(Service.Level.PROJECT)
@State(
    name = "LuaProjectSettings",
    storages = [Storage("lunar.xml")],
    category = SettingsCategory.PLUGINS,
)
class LuaProjectSettings(
    private val project: Project? = null,
) : PersistentStateComponent<LuaProjectSettings.State> {
    /**
     * XML-serializable wrapper for Target.
     * Used to persist target as {platform, version label} for deserialization via registry lookup.
     */
    class TargetState {
        var platform: LuaPlatform = LuaPlatform.STANDARD
        var versionLabel: String = "5.4"

        companion object {
            fun from(target: Target): TargetState {
                val state = TargetState()
                state.platform = target.platform
                state.versionLabel = target.version.label
                return state
            }
        }

        fun toTarget(): Target? {
            val version =
                PlatformVersionRegistry.findVersion(platform, versionLabel)
                    ?: PlatformVersionRegistry.defaultVersion(platform)
            return version?.let { Target(platform, it) }
        }
    }

    class State {
        var languageLevel: LuaLanguageLevel = LuaLanguageLevel.LUA54

        @Property(surroundWithTag = false)
        var target: TargetState? = null

        /**
         * MAINT-30-02 (DR-01, design §3.4): bumped whenever the active target changes. A text-free
         * target switch does not move `PsiModificationTracker.MODIFICATION_COUNT`, so the type
         * snapshot cache ([LuaTypesSnapshot.forFile]) depends on this tracker to invalidate across a
         * REDIS↔Lua switch (TC-04). Transient — never serialized; a fresh `State` starts at count 0.
         */
        @get:Transient
        val targetModificationTracker: ModificationTracker = SimpleModificationTracker()

        /**
         * TOOLING-08-02: true when the user has explicitly pinned the platform target on the *Lua
         * Project* page. In Auto mode ([explicitTarget] == false) [LuaTargetSynchronizer] owns the
         * target and follows the resolved runtime. Defaults to false so an old `lunar.xml` with no
         * tag deserializes as Auto (clean-break policy, no migration).
         */
        var explicitTarget: Boolean = false
        var sourcePath: String = PathConfiguration.DEFAULT_SOURCE_PATH
        var suppressUnderscorePrefixedGlobals: Boolean = true
        var additionalGlobals: MutableList<String> = mutableListOf()

        /**
         * Per-project rockspec membership override globs (ROCKS-09-07). When both lists are empty,
         * discovery uses the default recursive-minus-built-in-excludes behaviour. When non-empty,
         * [rockspecIncludeGlobs] acts as an allow-list and [rockspecExcludeGlobs] removes matches;
         * both AND with the built-in exclusions. Persisted in the existing `lunar.xml` storage.
         */
        var rockspecIncludeGlobs: MutableList<String> = mutableListOf()
        var rockspecExcludeGlobs: MutableList<String> = mutableListOf()

        /**
         * TARGET-08-02: ids of the community definition libraries enabled for this project, keyed
         * to `lunar-definitions-catalog.json`. Stored in `.idea/lunar.xml` so a team shares the
         * choice via VCS. An id the current plugin build no longer carries is ignored rather than
         * rejected — the catalog ships with the plugin and can outlive or predate a project file.
         */
        var enabledDefinitionLibraries: MutableList<String> = mutableListOf()

        var showAutoImportHints: Boolean = true
        var autoImportStyle: AutoImportStyle = AutoImportStyle.AUTO_DETECT

        /**
         * Per-project LuaRocks registry server override (ROCKS-06-02). When non-blank, takes
         * precedence over the application-level TOOLING-02 `luarocks.serverUrl` kind option.
         * Stored in `.idea/lunar.xml` so teams share the registry target via VCS.
         * An empty string means "use the app default (or none)".
         */
        var rocksServerUrl: String = ""

        fun expandSourcePath(project: Project): String = expandLuaPath(sourcePath.trim(' '), project)

        /** Expands [PathConfiguration.LUA_VERSION_MACRO] to the target's version, then the IDE path macros. */
        fun expandLuaPath(
            luaPath: String,
            project: Project,
        ): String {
            val level = getTarget().getImplicitLanguageLevel()
            return luaPath
                .replace(
                    PathConfiguration.LUA_VERSION_MACRO,
                    "${level.major}.${level.minor}",
                ).expandMacros(project)
        }

        private fun buildDefaultTarget(): Target {
            val defaultPlatform = LuaPlatform.STANDARD
            val versionLabel =
                when (languageLevel) {
                    LuaLanguageLevel.LUA50 -> "5.0" // Lua 5.0 - not in standard registry, use default
                    LuaLanguageLevel.LUA51 -> "5.1"
                    LuaLanguageLevel.LUA52 -> "5.2"
                    LuaLanguageLevel.LUA53 -> "5.3"
                    LuaLanguageLevel.LUA54 -> "5.4"
                    LuaLanguageLevel.LUA55 -> "5.5"
                }
            val version =
                PlatformVersionRegistry.findVersion(defaultPlatform, versionLabel)
                    ?: PlatformVersionRegistry.defaultVersion(defaultPlatform)
                    ?: throw IllegalStateException("No version found for platform $defaultPlatform")
            return Target(defaultPlatform, version)
        }

        fun getTarget(): Target {
            if (target == null) {
                val t = buildDefaultTarget()
                setTarget(t)
            }
            return target!!.toTarget() ?: Target.default()
        }

        fun setTarget(newTarget: Target) {
            (targetModificationTracker as SimpleModificationTracker).incModificationCount()
            target = TargetState.from(newTarget)
            languageLevel = newTarget.getImplicitLanguageLevel()
        }

        /** The type engine switched (TYPE-25 design §4.1): every snapshot depending on the target rebuilds. */
        fun engineChanged() {
            (targetModificationTracker as SimpleModificationTracker).incModificationCount()
        }
    }

    private var myState = State()

    override fun getState(): State = myState

    override fun loadState(state: State) {
        // TOOLING-05 Phase 5: clean break — no legacy-field migration. Stale env/interpreter-mode
        // tags in an old `lunar.xml` are silently ignored by the XML serializer (design §3.7).
        myState = state
    }

    /**
     * Updates the target and fires a [LuaSettingsChangedEvent] to notify listeners.
     * This should be called instead of directly calling state.setTarget() to ensure
     * that all listeners are notified of the change.
     *
     * @param newTarget The new target to set
     */
    fun setTargetAndNotify(newTarget: Target) {
        state.setTarget(newTarget)
        project?.messageBus?.syncPublisher(LuaSettingsChangedListener.TOPIC)?.onSettingsChanged()
    }

    val enabledDefinitionLibraries: List<String>
        get() = state.enabledDefinitionLibraries

    /**
     * TARGET-08-02/-05. Replaces the enabled set and refreshes so newly-enabled definitions resolve
     * without an IDE restart.
     *
     * **Callable from any thread.** The refresh itself is marshalled to the EDT: it publishes
     * [LuaSettingsChangedListener.TOPIC], whose subscriber runs `PlatformLibraryIndex.reload()` —
     * a `WriteAction` documented EDT-only at `PlatformLibraryProvider.kt:133`. Publishing
     * synchronously would run it on the caller's thread, and TARGET-08-03 completes its fetch on a
     * pooled thread. The state write itself is synchronous, so a caller that reads back
     * [enabledDefinitionLibraries] immediately sees the new value.
     *
     * Routed through the topic rather than calling `reload()` directly, as the design sketched,
     * because `LuaSettingsChangeListener` already performs that reload *and* restarts the daemon —
     * duplicating half of it would drift from the other half. It does **not** drop resolve caches,
     * which TARGET-08-05 and design §3.3 require for newly-registered roots to become resolvable,
     * so that step is added here rather than assumed.
     *
     * The list is copied, not aliased — callers hand in UI-owned collections that keep mutating.
     */
    fun setEnabledDefinitionLibrariesAndNotify(ids: List<String>) {
        val normalized = ids.distinct()
        if (normalized == state.enabledDefinitionLibraries) return
        state.enabledDefinitionLibraries = normalized.toMutableList()
        notifyDefinitionRootsChanged()
    }

    /**
     * Refreshes roots and drops resolve caches without changing the enable list.
     *
     * Needed because the list is written *before* anything is on disk: TARGET-08-03 fetches
     * afterwards on a background task, and at that point the ids are unchanged, so
     * [setEnabledDefinitionLibrariesAndNotify] would correctly short-circuit and the newly cached
     * trees would never become roots. Callable from any thread; the refresh is marshalled.
     */
    fun notifyDefinitionRootsChanged() {
        val target = project ?: return
        ApplicationManager.getApplication().invokeLater({
            target.messageBus.syncPublisher(LuaSettingsChangedListener.TOPIC).onSettingsChanged()
            PsiManager.getInstance(target).dropResolveCaches()
        }, target.disposed)
    }

    val suppressUnderscorePrefixedGlobals: Boolean
        get() = state.suppressUnderscorePrefixedGlobals

    val additionalGlobals: List<String>
        get() = state.additionalGlobals

    val showAutoImportHints: Boolean
        get() = state.showAutoImportHints

    val autoImportStyle: AutoImportStyle
        get() = state.autoImportStyle

    companion object {
        fun getInstance(project: Project): LuaProjectSettings = project.getService(LuaProjectSettings::class.java)
    }
}

fun String.expandMacros(project: Project): String =
    project
        .service<PathMacroManager>()
        .expandPath(this) ?: this

/**
 * User-configurable override for the auto-import template style (COMP-03-03).
 *
 * - [AUTO_DETECT]: inspect the target module for a root `return` to choose the template.
 * - [FORCE_LOCAL_ASSIGN]: always emit `local name = require("path")`.
 * - [FORCE_GLOBAL]: always emit a bare `require("path")`.
 */
enum class AutoImportStyle {
    AUTO_DETECT,
    FORCE_LOCAL_ASSIGN,
    FORCE_GLOBAL,
}
