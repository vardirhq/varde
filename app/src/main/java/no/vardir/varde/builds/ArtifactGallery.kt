package no.vardir.varde.builds

import android.graphics.BitmapFactory
import androidx.compose.foundation.Image
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.ui.text.style.TextOverflow
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import java.io.File
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.withContext
import no.vardir.varde.github.GitHubApi
import no.vardir.varde.github.Repo
import no.vardir.varde.github.repoApi
import no.vardir.varde.ui.Notice

internal data class ImageArchive(val file: File, val names: List<String>)

@Composable
private fun WithArchive(
    github: GitHubApi, repo: Repo, artifact: BuildArtifact, limit: Long = GalleryLimit, content: @Composable (ImageArchive) -> Unit,
) = key(repo.id, artifact.id) {
    val directory = LocalContext.current.cacheDir
    var archive by remember { mutableStateOf<ImageArchive?>(null) }
    var failed by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) {
        var temp: File? = null
        try {
            val file = File.createTempFile("preview-", ".zip", directory).also { temp = it }
            val source = BuildSource.Artifact(repo, artifact)
            github.download(source.downloadPath, source.accept, file, limit) { _, _ -> }
            archive = withContext(Dispatchers.IO) { ImageArchive(file, imageNames(file)) }
            awaitCancellation()
        } catch (e: CancellationException) { throw e }
        catch (_: Exception) { failed = true }
        finally { temp?.delete() }
    }
    val loaded = archive
    when {
        failed -> Notice("Couldn't open archive", "Check your connection and artifact access. Previews support ZIP files up to 60 MB.")
        loaded == null -> LinearProgressIndicator(Modifier.fillMaxWidth())
        loaded.names.isEmpty() -> Notice("No images found", "Choose a ZIP containing PNG, JPEG, or WebP files.")
        else -> content(loaded)
    }
}

private fun decode(file: File, name: String, maxEdge: Int = 2048): ImageBitmap {
    val bytes = imageBytes(file, name)
    val options = BitmapFactory.Options().apply { inJustDecodeBounds = true }
    BitmapFactory.decodeByteArray(bytes, 0, bytes.size, options)
    require(options.outWidth in 1..32000 && options.outHeight in 1..32000)
    require(options.outMimeType in setOf("image/png", "image/jpeg", "image/webp"))
    options.inJustDecodeBounds = false
    while (maxOf(options.outWidth, options.outHeight) / options.inSampleSize.coerceAtLeast(1) > maxEdge) {
        options.inSampleSize = options.inSampleSize.coerceAtLeast(1) * 2
    }
    return requireNotNull(BitmapFactory.decodeByteArray(bytes, 0, bytes.size, options)).asImageBitmap()
}

@Composable
private fun Frame(archive: ImageArchive, name: String, label: String, modifier: Modifier) = key(archive.file, name) {
    Column(modifier) {
        Text(label, style = MaterialTheme.typography.labelMedium)
        val bitmap by produceState<Result<ImageBitmap>?>(null) {
            value = withContext(Dispatchers.IO) {
                try { Result.success(decode(archive.file, name)) } catch (e: Exception) { Result.failure(e) }
            }
        }
        val image = bitmap?.getOrNull()
        when {
            bitmap == null -> LinearProgressIndicator()
            image == null -> Text("Image unavailable or over the preview limit (12 MB).")
            else -> Image(image, "$label · $name", Modifier.fillMaxWidth().heightIn(max = 560.dp)
                .aspectRatio(image.width.toFloat() / image.height))
        }
    }
}

@Composable
private fun CompareSelector(github: GitHubApi, repo: Repo, current: BuildArtifact, choose: (BuildArtifact) -> Unit) {
    var options by remember { mutableStateOf<List<BuildArtifact>?>(null) }
    var failed by remember { mutableStateOf(false) }
    LaunchedEffect(current.id) {
        try {
            val body = github.load(repoApi(repo) + "/actions/artifacts?per_page=100").body
            options = comparisonOptions(current, parseArtifacts(body), repo.defaultBranch)
        } catch (e: CancellationException) { throw e }
        catch (_: Exception) { failed = true }
    }
    when {
        failed -> Text("Couldn't load earlier runs.")
        options == null -> LinearProgressIndicator()
        options?.isEmpty() == true -> Text("No earlier matching archive among the latest 100 artifacts.")
        else -> options.orEmpty().forEach { a ->
            TextButton(onClick = { choose(a) }) { Text("${a.branch} · ${a.headSha.take(7)} · ${a.createdAt.take(10)} · run ${a.runId}") }
        }
    }
}

@Composable
internal fun ArtifactGallery(github: GitHubApi, repo: Repo, current: BuildArtifact, archive: ImageArchive, initialIndex: Int = 0) {
    var index by remember { mutableIntStateOf(initialIndex) }
    var choosing by remember { mutableStateOf(false) }
    var previous by remember { mutableStateOf<BuildArtifact?>(null) }
    val name = archive.names[index]
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
        TextButton(onClick = { index-- }, enabled = index > 0) { Text("Previous") }
        Text("${index + 1} / ${archive.names.size}", Modifier.padding(top = 14.dp))
        TextButton(onClick = { index++ }, enabled = index < archive.names.lastIndex) { Text("Next") }
    }
    Text(name, style = MaterialTheme.typography.titleSmall)
    val before = previous
    if (before == null) {
        TextButton(onClick = { choosing = !choosing }) { Text(if (choosing) "Hide earlier runs" else "Compare with earlier run") }
        if (choosing) CompareSelector(github, repo, current) { previous = it; choosing = false }
        Frame(archive, name, "Current · ${current.headSha.take(7)}", Modifier.fillMaxWidth())
    } else {
        TextButton(onClick = { previous = null }) { Text("Stop comparing") }
        WithArchive(github, repo, before) { old ->
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                if (name in old.names) Frame(old, name, "${before.branch} · ${before.headSha.take(7)}", Modifier.weight(1f))
                else Text("No matching file in the earlier run.", Modifier.weight(1f))
                Frame(archive, name, "Current · ${current.headSha.take(7)}", Modifier.weight(1f))
            }
        }
    }
}

private val thumbnailSlots = Semaphore(2)

@Composable
private fun Thumbnails(archive: ImageArchive, open: (Int) -> Unit) {
    LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        itemsIndexed(archive.names, key = { _, path -> path }) { index, path ->
            val thumbnail by produceState<Result<ImageBitmap>?>(null, archive.file, path) {
                value = withContext(Dispatchers.IO) {
                    thumbnailSlots.withPermit {
                        try { Result.success(decode(archive.file, path, 384)) } catch (e: Exception) { Result.failure(e) }
                    }
                }
            }
            Surface(onClick = { open(index) }, modifier = Modifier.width(112.dp), shape = MaterialTheme.shapes.medium,
                color = MaterialTheme.colorScheme.surfaceContainerHigh) {
                Column {
                    Box(Modifier.fillMaxWidth().height(96.dp), contentAlignment = androidx.compose.ui.Alignment.Center) {
                        val image = thumbnail?.getOrNull()
                        when {
                            image != null -> Image(image, null, Modifier.fillMaxSize())
                            thumbnail == null -> CircularProgressIndicator(Modifier.size(20.dp))
                            else -> Text("No preview", style = MaterialTheme.typography.labelSmall)
                        }
                    }
                    Text(path.substringAfterLast('/'), Modifier.padding(6.dp), maxLines = 2,
                        overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.labelMedium)
                }
            }
        }
    }
}

@Composable
internal fun ImagePreviews(github: GitHubApi, repo: Repo, artifact: BuildArtifact, enabled: Boolean, automatic: Boolean) =
    key(repo.id, artifact.id) {
        var requested by remember { mutableStateOf(false) }
        var active by remember { mutableStateOf<Int?>(null) }
        val size = megabytes(artifact.sizeBytes)
        val title = "${artifact.name} · $size"
        when {
            artifact.sizeBytes > GalleryLimit -> Text("$title · over 60 MB", style = MaterialTheme.typography.bodySmall)
            !enabled -> Text("$title · offline", style = MaterialTheme.typography.bodySmall)
            !automatic && !requested -> OutlinedButton(onClick = { requested = true }) { Text("Preview $title") }
            else -> {
                Text(title, style = MaterialTheme.typography.labelLarge)
                WithArchive(github, repo, artifact, if (automatic) artifact.sizeBytes else GalleryLimit) { archive ->
                    Thumbnails(archive) { active = it }
                    active?.let { index ->
                        Dialog(onDismissRequest = { active = null }, properties = DialogProperties(usePlatformDefaultWidth = false)) {
                            Surface(Modifier.fillMaxSize()) {
                                Column(Modifier.safeDrawingPadding().padding(16.dp).verticalScroll(rememberScrollState())) {
                                    Row {
                                        Text(artifact.name, Modifier.weight(1f), style = MaterialTheme.typography.titleLarge)
                                        TextButton(onClick = { active = null }) { Text("Close") }
                                    }
                                    ArtifactGallery(github, repo, artifact, archive, index)
                                }
                            }
                        }
                    }
                }
            }
        }
    }
