package no.vardir.varde.builds

import android.graphics.BitmapFactory
import androidx.compose.foundation.Image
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
private fun WithArchive(github: GitHubApi, repo: Repo, artifact: BuildArtifact, content: @Composable (ImageArchive) -> Unit) = key(repo.id, artifact.id) {
    val directory = LocalContext.current.cacheDir
    var archive by remember { mutableStateOf<ImageArchive?>(null) }
    var failed by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) {
        var temp: File? = null
        try {
            val file = File.createTempFile("preview-", ".zip", directory).also { temp = it }
            val source = BuildSource.Artifact(repo, artifact)
            github.download(source.downloadPath, source.accept, file, GalleryLimit) { _, _ -> }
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

private fun decode(file: File, name: String): ImageBitmap {
    val bytes = imageBytes(file, name)
    val options = BitmapFactory.Options().apply { inJustDecodeBounds = true }
    BitmapFactory.decodeByteArray(bytes, 0, bytes.size, options)
    require(options.outWidth in 1..32000 && options.outHeight in 1..32000)
    require(options.outMimeType in setOf("image/png", "image/jpeg", "image/webp"))
    options.inJustDecodeBounds = false
    while (maxOf(options.outWidth, options.outHeight) / options.inSampleSize.coerceAtLeast(1) > 2048) {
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
internal fun ArtifactGallery(github: GitHubApi, repo: Repo, current: BuildArtifact, archive: ImageArchive) {
    var index by remember { mutableIntStateOf(0) }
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

@Composable
internal fun ImagePreviews(github: GitHubApi, repo: Repo, artifacts: List<BuildArtifact>, enabled: Boolean) {
    var active by remember { mutableStateOf<BuildArtifact?>(null) }
    var expanded by remember { mutableStateOf(false) }
    val available = artifacts.filter { !it.expired && it.sizeBytes > 0 }
    if (available.isEmpty()) return
    val likely = available.filter { Regex("screen|image|visual|snapshot|picture|render", RegexOption.IGNORE_CASE).containsMatchIn(it.name) }
    val shown = if (expanded) available else likely.take(3)
    Text("Image previews", style = MaterialTheme.typography.titleMedium)
    shown.forEach { a ->
        OutlinedButton(onClick = { active = a }, enabled = enabled && a.sizeBytes <= GalleryLimit, modifier = Modifier.fillMaxWidth()) {
            val info = listOf(a.name, a.branch, a.headSha.take(7), megabytes(a.sizeBytes)).filter { it.isNotBlank() }
            Text(info.joinToString(" · ") + if (a.sizeBytes > GalleryLimit) " (over 60 MB)" else "")
        }
    }
    if (available.size > likely.take(3).size) TextButton(onClick = { expanded = !expanded }) {
        Text(if (expanded) "Show fewer" else "Browse all ${available.size} archives")
    }
    active?.let { artifact ->
        Dialog(onDismissRequest = { active = null }, properties = DialogProperties(usePlatformDefaultWidth = false)) {
            Surface(Modifier.fillMaxSize()) {
                Column(Modifier.safeDrawingPadding().padding(16.dp).verticalScroll(rememberScrollState())) {
                    Row {
                        Text(artifact.name, Modifier.weight(1f), style = MaterialTheme.typography.titleLarge)
                        TextButton(onClick = { active = null }) { Text("Close") }
                    }
                    WithArchive(github, repo, artifact) { ArtifactGallery(github, repo, artifact, it) }
                }
            }
        }
    }
}
