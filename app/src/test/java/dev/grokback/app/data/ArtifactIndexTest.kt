package dev.grokback.app.data

import org.junit.Assert.assertEquals
import org.junit.Test

class ArtifactIndexTest {
    @Test
    fun kindFromBridgeWins() {
        assertEquals("plots", ArtifactIndex.kindOf("/tmp/x.html", "plots"))
    }

    @Test
    fun kindFromLocalArtifactsPath() {
        val p = "/home/you/agent-artifacts/local/artifacts/kicad/usb/sch.html"
        assertEquals("kicad", ArtifactIndex.kindOf(p, null))
    }

    @Test
    fun groupsByKindOrder() {
        val items = listOf(
            Artifact("1", "s", "/a/docs/n.md", "text/markdown", "n.md", kind = "docs"),
            Artifact("2", "s", "/a/kicad/s.html", "text/html", "s.html", kind = "kicad"),
            Artifact("3", "s", "/a/plots/p.png", "image/png", "p.png", kind = "plots"),
        )
        val keys = ArtifactIndex.group(items).map { it.first }
        assertEquals(listOf("kicad", "plots", "docs"), keys)
    }
}
