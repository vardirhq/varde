package no.vardir.varde.builds

import no.vardir.varde.github.Repo
import org.junit.Assert.*
import org.junit.Test

class InstalledBuildsTest {
    private val repo = Repo(7, "varde", "vardir", "", false, false, "u", "main")
    private val at = "2026-12-04T10:00:00Z"

    @Test fun artifactBuildsNameTheirCommitAndRun() {
        val artifact = BuildArtifact(1, "varde-debug", 10, false, at, 555, "feature", "abcdef1234567")
        val build = installedBuild(BuildSource.Artifact(repo, artifact), ApkIdentity("no.vardir.varde", "0.2.0-dev.57", 57), at)
        assertEquals("Tested build: varde-debug (version 0.2.0-dev.57), branch feature at abcdef1, workflow run 555, installed 2026-12-04.",
            describeBuild(build))
        assertEquals(build, decodeInstalledBuild(encodeInstalledBuild(build)))
    }

    @Test fun releaseBuildsNameTheirTag() {
        val build = installedBuild(BuildSource.Asset(repo, ReleaseApk(3, "varde-v1.0.0.apk", 10, "v1.0.0", at)), null, at)
        assertEquals("Tested build: varde-v1.0.0.apk, release v1.0.0, installed 2026-12-04.", describeBuild(build))
    }

    @Test fun unreadableRecordsAreIgnored() {
        assertNull(decodeInstalledBuild("not json"))
    }
}
