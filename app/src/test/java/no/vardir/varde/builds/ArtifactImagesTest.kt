package no.vardir.varde.builds

import java.io.File
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import org.junit.Assert.*
import org.junit.Test

class ArtifactImagesTest {
    @Test fun onlySupportedNamesAndBoundedBytes() {
        val file = File.createTempFile("gallery", ".zip")
        try {
            ZipOutputStream(file.outputStream()).use { out ->
                listOf("a/test.PNG", "c.JPG", "b.webp", "app.apk", "note.txt").forEach {
                    out.putNextEntry(ZipEntry(it))
                    out.write(byteArrayOf(1, 2, 3))
                    out.closeEntry()
                }
            }
            assertEquals(listOf("a/test.PNG", "b.webp", "c.JPG"), imageNames(file))
            assertArrayEquals(byteArrayOf(1, 2, 3), imageBytes(file, "b.webp"))
            assertTrue(runCatching { imageBytes(file, "b.webp", 2) }.isFailure)
            assertTrue(runCatching { imageBytes(file, "missing.png") }.isFailure)
        } finally { file.delete() }
    }

    @Test fun preferDefaultBranchAndSkipUnrelatedOrExpiredArtifacts() {
        val current = BuildArtifact(5, "shots", 100, false, "2026-05", 5, "topic", "abc")
        val older = current.copy(id = 4, runId = 4, createdAt = "2026-04")
        val main = older.copy(id = 3, runId = 3, branch = "main", createdAt = "2026-03")
        val all = listOf(current, older, main, older.copy(expired = true), older.copy(name = "other"), older.copy(createdAt = "2026-06"))
        assertEquals(listOf(main, older), comparisonOptions(current, all, "main"))
    }

    private val apk = BuildArtifact(1, "app-debug", 9000000, false, "2026-12-14", 121, "main", "abc")
    private val shots = apk.copy(id = 2, name = "app-screenshots", sizeBytes = 2000000)

    @Test fun variantsShareOnlyImagesFromTheirOwnRun() {
        val second = apk.copy(id = 3, name = "release")
        val earlier = shots.copy(id = 4, runId = 120)
        val groups = groupArtifacts(listOf(apk, second, shots, earlier), emptySet(), "main", null)
        assertEquals(listOf(apk, second), groups.first().apps)
        assertEquals(listOf(shots), groups.first().images)
        assertEquals(listOf(earlier), groups.last().images)
        assertTrue(groups.last().apps.isEmpty())
    }

    @Test fun unknownRunsNeverPairAndFiltersApplyBeforeGrouping() {
        val inputs = listOf(apk.copy(runId = 0), shots.copy(runId = 0), shots.copy(id = 4, expired = true),
            shots.copy(id = 5, headSha = "def"), shots.copy(id = 6, sizeBytes = 0))
        val groups = groupArtifacts(inputs, emptySet(), "main", "abc")
        assertEquals(2, groups.size)
        assertTrue(groups.all { it.apps.isEmpty() || it.images.isEmpty() })
    }

    @Test fun automaticLoadsAreBoundedAndExcludeUnrelatedArtifacts() {
        val inputs = listOf(apk, shots.copy(id = 8, sizeBytes = 7000000), shots.copy(id = 9, name = "logs")) +
            (10L..14L).map { shots.copy(id = it) }
        val groups = groupArtifacts(inputs, emptySet(), "main", null)
        assertEquals(setOf(10L, 11L, 12L), automaticPreviews(groups))
        assertEquals(2, automaticPreviews(groupArtifacts(inputs.map { it.copy(sizeBytes = 2500000) }, emptySet(), "main", null)).size)
    }
}
