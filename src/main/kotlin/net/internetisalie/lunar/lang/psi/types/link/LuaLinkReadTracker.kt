package net.internetisalie.lunar.lang.psi.types.link

import com.intellij.openapi.util.ModificationTracker
import java.lang.ref.WeakReference

/**
 * A snapshot's dependency on the linked answers of [keys] (design §3.5, The read tracker never links): -1 once
 * any key has no watch or was bumped past [generation], or the service is gone; otherwise a count that moves
 * with the structure and dumb mode. It reads only the published state, so it never links and cannot throw.
 * It must be a dependency of its own, never summed into a composite tracker.
 */
internal class LuaLinkReadTracker(
    private val service: WeakReference<LuaLinkService>,
    private val keys: Set<LuaExportKey>,
    private val generation: Long,
) : ModificationTracker {
    override fun getModificationCount(): Long = service.get()?.trackedCount(keys, generation) ?: -1L
}
