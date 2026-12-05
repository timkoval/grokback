package dev.grokback.app.ui

import dev.grokback.app.data.WorkstreamRef

/** Catalog vs in-memory ACP binding for live workstream chips. */
internal object WorkstreamBind {
    const val HOME_ID = "home"

    /**
     * Resolve the ACP session to show for a chip.
     * Catalog first, then the in-memory map, then (home only) [lastSessionId]
     * if that id is not already owned by another live workstream.
     */
    fun acpForFocus(
        id: String,
        listed: List<WorkstreamRef>,
        inMemory: Map<String, String>,
        lastSessionId: String,
        homeId: String = HOME_ID,
    ): String? {
        listed.find { it.id == id }?.acpSessionId?.takeIf { it.isNotBlank() }?.let { return it }
        inMemory[id]?.takeIf { it.isNotBlank() }?.let { return it }
        if (id != homeId) return null
        val last = lastSessionId.trim()
        if (last.isEmpty()) return null
        val ownedByOther = listed.any { it.id != homeId && it.acpSessionId == last }
        return last.takeUnless { ownedByOther }
    }

    /** Parallel chips must not overwrite the home resume id. */
    fun lastSessionAfterEnter(
        wsId: String,
        acp: String,
        previousLast: String,
        homeId: String = HOME_ID,
    ): String = if (wsId == homeId) acp else previousLast
}
