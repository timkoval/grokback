package dev.grokback.app.data

object ArtifactIndex {
    val KindOrder = listOf("kicad", "plots", "docs", "builds")

    fun kindOf(path: String, kindFromBridge: String? = null): String {
        if (!kindFromBridge.isNullOrBlank()) return kindFromBridge
        val n = path.replace('\\', '/')
        val markers = listOf("/local/artifacts/", "/agent-artifacts/")
        for (m in markers) {
            val i = n.indexOf(m)
            if (i >= 0) {
                val rest = n.substring(i + m.length).trimStart('/')
                val seg = rest.substringBefore('/', rest)
                if (seg.isNotBlank()) return seg
            }
        }
        return "other"
    }

    fun downloadName(path: String, title: String = ""): String {
        val fromPath = path
            .substringBefore('?')
            .replace('\\', '/')
            .substringAfterLast('/')
        val raw = fromPath.ifBlank { title.substringAfterLast('/') }.ifBlank { "artifact" }
        val cleaned = buildString(raw.length) {
            for (c in raw) {
                when {
                    c.isLetterOrDigit() || c in "._-+" -> append(c)
                    else -> append('_')
                }
            }
        }.trim('_', '.')
        return cleaned.ifBlank { "artifact" }.take(120)
    }

    fun group(artifacts: List<Artifact>): List<Pair<String, List<Artifact>>> {
        val groups = artifacts.groupBy { it.kind.ifBlank { kindOf(it.path) } }
        return groups.entries
            .sortedWith(
                compareBy(
                    { KindOrder.indexOf(it.key).let { i -> if (i < 0) Int.MAX_VALUE else i } },
                    { it.key },
                ),
            )
            .map { it.key to it.value.sortedBy { a -> a.title.lowercase() } }
    }
}
