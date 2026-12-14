package no.vardir.varde.builds

import java.io.ByteArrayOutputStream
import java.io.File
import java.util.zip.ZipFile

internal const val GalleryLimit = 60_000_000L
private val imageSuffix = Regex("\\.(png|jpe?g|webp)$", RegexOption.IGNORE_CASE)

internal fun imageNames(zip: File): List<String> = ZipFile(zip).use { archive ->
    archive.entries().asSequence().filter { !it.isDirectory && it.name.contains(imageSuffix) }
        .map { it.name }.distinct().sorted().toList()
}

/** Never extract paths from a workflow archive. Bound the actual bytes as well as the advertised size. */
internal fun imageBytes(zip: File, name: String, limit: Int = 12_000_000): ByteArray = ZipFile(zip).use { archive ->
    val entry = requireNotNull(archive.getEntry(name))
    require(entry.size in 1..limit.toLong())
    archive.getInputStream(entry).use { input ->
        val bytes = ByteArrayOutputStream()
        val buffer = ByteArray(16384)
        while (true) {
            val count = input.read(buffer)
            if (count < 0) break
            require(bytes.size() + count <= limit)
            bytes.write(buffer, 0, count)
        }
        bytes.toByteArray()
    }
}

internal fun comparisonOptions(current: BuildArtifact, artifacts: List<BuildArtifact>, defaultBranch: String) =
    artifacts.filter { it.id != current.id && it.name == current.name && !it.expired && it.sizeBytes in 1..GalleryLimit &&
        it.runId != current.runId && it.createdAt < current.createdAt }
        .sortedWith(compareByDescending<BuildArtifact> { it.branch == defaultBranch }.thenByDescending { it.createdAt }).take(5)
