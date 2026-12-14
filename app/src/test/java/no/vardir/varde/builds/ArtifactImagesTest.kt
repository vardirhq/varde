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
}
