package no.vardir.varde.repository

import android.util.Base64
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.text.font.FontWeight
import kotlinx.coroutines.CancellationException
import org.json.JSONArray
import org.json.JSONObject
import no.vardir.varde.github.GitHub
import no.vardir.varde.github.GitHubApi
import no.vardir.varde.github.Repo
import no.vardir.varde.ui.MarkdownImageRef
import no.vardir.varde.ui.MarkdownImages
import no.vardir.varde.ui.NavRow
import no.vardir.varde.ui.Notice
import no.vardir.varde.ui.NoticeKind
import no.vardir.varde.ui.VardeCard
import no.vardir.varde.ui.WorkspaceCode
import no.vardir.varde.ui.WorkspaceMarkdown
import no.vardir.varde.ui.isRasterImage
import no.vardir.varde.github.jsonText

/** A file shows as text, markdown, code or an image; a folder as a list. Files over 1 MB are fetched raw. */
internal fun LazyListScope.fileItems(github: GitHubApi, repo: Repo, page: WorkspacePage.Files, body: String, onNavigate: (String) -> Unit) {
    val parsed = runCatching { org.json.JSONTokener(body).nextValue() }.getOrNull()
    if (parsed is JSONArray) {
        val entries = (0 until parsed.length()).mapNotNull { parsed.optJSONObject(it) }
            // Folders first, like GitHub.
            .sortedWith(compareBy<JSONObject> { jsonText(it, "type") != "dir" }.thenBy { jsonText(it, "name").lowercase() })
        if (entries.isEmpty()) item { Notice("Empty folder") }
        items(entries, key = { jsonText(it, "path") }) { o ->
            NavRow((if (jsonText(o, "type") == "dir") "📁 " else "") + jsonText(o, "name"), jsonText(o, "type").takeIf { it != "file" &&
                    it != "dir" }.orEmpty()) {
                onNavigate(WorkspacePage.Files(jsonText(o, "path")).route)
            }
        }
        return
    }
    val file = parsed as? JSONObject ?: run { item { Notice("Couldn't read this file", "The GitHub response could not be displayed.",
            NoticeKind.Error) }; return }
    val name = jsonText(file, "name", page.path.substringAfterLast('/'))
    val htmlUrl = jsonText(file, "html_url").takeIf { it.startsWith("https://github.com/") }
    item(key = "file") {
        val uri = LocalUriHandler.current
        val content = jsonText(file, "content").replace("\n", "")
        VardeCard {
            Text(name, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold, color = MaterialTheme.colorScheme.primary)
            when {
                isRasterImage(name) && htmlUrl != null -> MarkdownImages(listOf(MarkdownImageRef(htmlUrl, name)), null)
                content.isNotBlank() -> FileText(name, decodeFileContent(content), htmlUrl)
                jsonText(file, "type") == "file" -> LargeFile(github, repo, page.path, name, htmlUrl)
                else -> Text("This item can't be displayed here.", style = MaterialTheme.typography.bodySmall)
            }
            if (htmlUrl != null) TextButton(onClick = { runCatching { uri.openUri(htmlUrl) } }) { Text("Open on GitHub") }
        }
    }
}

/** Text of a base64 file from the contents API, or a note when it's binary or can't be decoded. */
internal fun decodeFileContent(content: String, maxChars: Int = 100_000): String {
    val decoded = try { String(Base64.decode(content, Base64.DEFAULT), Charsets.UTF_8) } catch (_: Exception) { return "Unable to decode file." }
    return displayableText(decoded, maxChars)
}

internal fun displayableText(text: String, maxChars: Int = 100_000): String =
    if (text.contains('\u0000')) "Binary file; open it on GitHub." else text.take(maxChars) + if (text.length > maxChars) "\n\n[File truncated]" else ""

@Composable
private fun FileText(name: String, text: String, htmlUrl: String?) {
    when {
        name.substringAfterLast('.', "").lowercase() in setOf("md", "markdown", "mdx") -> WorkspaceMarkdown(text, htmlUrl)
        else -> WorkspaceCode(text, name)
    }
}

/** The contents API leaves out files over 1 MB; those are fetched raw, up to a size a phone can show. */
@Composable
private fun LargeFile(github: GitHubApi, repo: Repo, path: String, name: String, htmlUrl: String?) {
    var text by remember(path) { mutableStateOf<String?>(null) }
    var failed by remember(path) { mutableStateOf<String?>(null) }
    LaunchedEffect(repo.id, path) {
        try { text = displayableText(String(github.rawFile(repo, path, maxBytes = 3_000_000), Charsets.UTF_8)) }
        catch (e: CancellationException) { throw e }
        catch (e: Exception) { failed = e.message ?: "Couldn't load this file." }
    }
    when {
        failed != null -> Text(failed.orEmpty() + " Open it on GitHub instead.", style = MaterialTheme.typography.bodySmall)
        text == null -> LinearProgressIndicator(Modifier.fillMaxWidth())
        else -> FileText(name, text.orEmpty(), htmlUrl)
    }
}
