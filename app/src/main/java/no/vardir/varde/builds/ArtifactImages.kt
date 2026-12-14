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

private val imageArchiveName = Regex("screen|image|visual|snapshot|picture|render|preview|[._-]shots", RegexOption.IGNORE_CASE)

internal data class ArtifactGroup(val runId: Long, val apps: List<BuildArtifact>, val images: List<BuildArtifact>, val other: List<BuildArtifact>) {
    val first = (apps + images + other).first()
}

/** A run can publish several variants. A branch or SHA alone cannot identify which workflow produced an image. */
internal fun groupArtifacts(artifacts: List<BuildArtifact>, known: Set<String>, branch: String, sha: String?): List<ArtifactGroup> {
    val newest = buildCandidates(artifacts, branch, known, headSha = sha).map { it.id }.toSet()
    return artifacts.filter { !it.expired && it.sizeBytes > 0 && (sha == null || it.headSha == sha) }
        .sortedByDescending { it.createdAt }
        .groupBy { if (it.runId > 0) it.runId else -it.id }.values.map { run ->
            val (images, rest) = run.partition { it.name !in known && imageArchiveName.containsMatchIn(it.name) }
            val (apps, other) = rest.partition { looksLikeBuild(it, known) }
            ArtifactGroup(run.first().runId, apps, images, other)
        }.sortedWith(compareBy<ArtifactGroup> { it.apps.isEmpty() && it.images.isEmpty() }
            .thenBy { group -> group.apps.none { it.id in newest } }
            .thenBy { it.first.branch != branch })
}

/** Opening a screen must not silently download an entire history of ZIPs. */
internal fun automaticPreviews(groups: List<ArtifactGroup>): Set<Long> {
    var budget = 6_000_000L
    return buildSet {
        for (group in groups) for (image in group.images) {
            if (size == 3) return@buildSet
            if (image.sizeBytes in 1..budget) {
                add(image.id)
                budget -= image.sizeBytes
            }
        }
    }
}
