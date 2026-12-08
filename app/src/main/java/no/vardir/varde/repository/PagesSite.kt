package no.vardir.varde.repository

import android.util.Base64
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.CancellationException
import org.json.JSONObject
import no.vardir.varde.github.GitHubApi
import no.vardir.varde.github.Repo
import no.vardir.varde.github.jsonText
import no.vardir.varde.github.pathPart
import no.vardir.varde.github.repoApi
import no.vardir.varde.ui.VardeCard

/**
 * A repository's GitHub Pages site. [workflow] names the workflow that deploys it, when one was found; [enabled] is
 * GitHub's own `has_pages`, false when only a workflow suggests a site.
 */
internal data class PagesSite(val url: String, val workflow: String?, val enabled: Boolean) {
    val label get() = url.substringAfter("://").trimEnd('/')
}

private val deploySteps = listOf("actions/deploy-pages", "peaceiris/actions-gh-pages", "jamesives/github-pages-deploy-action", "mkdocs gh-deploy")
private val pagesEnvironment = Regex("""^-?\s*(environment|name)\s*:\s*['"]?github-pages['"]?$""")

/** Whether a workflow file publishes to GitHub Pages: a known deploy step, or a job in the `github-pages` environment. */
internal fun deploysPages(workflow: String): Boolean = workflow.lineSequence()
    .map { it.trim() }.filterNot { it.startsWith("#") }.map { it.substringBefore(" #").trim().lowercase() }
    .any { line -> deploySteps.any { it in line } || pagesEnvironment.matches(line) }

/** Where GitHub serves a project site by default; a repository named `owner.github.io` is the owner's own site. */
internal fun defaultPagesUrl(owner: String, name: String): String {
    val host = owner.lowercase() + ".github.io"
    return if (name.equals(host, ignoreCase = true)) "https://$host/" else "https://$host/$name/"
}

/** The site address from GET /pages, which knows custom domains. Only web addresses are kept. */
internal fun parsePagesUrl(body: String): String? = runCatching { jsonText(JSONObject(body), "html_url") }.getOrNull()
    ?.takeIf { it.startsWith("https://") || it.startsWith("http://") }

/** Text of a file from the contents API, or null when it can't be read. */
internal fun contentText(body: String, decode: (String) -> ByteArray = { Base64.decode(it, Base64.DEFAULT) }): String? = runCatching {
    String(decode(jsonText(JSONObject(body), "content").replace("\n", "")), Charsets.UTF_8)
}.getOrNull()

private suspend fun <T> quietly(block: suspend () -> T): T? = try { block() } catch (e: CancellationException) { throw e } catch (_: Exception) { null }

private suspend fun workflowDeploysPages(github: GitHubApi, repo: Repo, path: String, ref: String? = null): Boolean = quietly {
    val file = repoApi(repo) + "/contents/" + path.split('/').joinToString("/") { pathPart(it) } + (ref?.let { "?ref=" + pathPart(it) } ?: "")
    contentText(github.load(file).body)?.let(::deploysPages)
} ?: false

private suspend fun siteUrl(github: GitHubApi, repo: Repo): String =
    quietly { parsePagesUrl(github.load(repoApi(repo) + "/pages").body) } ?: defaultPagesUrl(repo.owner, repo.name)

/**
 * Finds the repository's Pages site from its workflows and GitHub's Pages settings. Returns null when neither shows one.
 * [hasPages] is `has_pages` from the repository itself.
 */
internal suspend fun findPagesSite(github: GitHubApi, repo: Repo, hasPages: Boolean): PagesSite? {
    val workflows = quietly { parseWorkflows(github.load(repoApi(repo) + "/actions/workflows?per_page=100").body) }.orEmpty()
    val deployer = workflows.filter { it.path.endsWith(".yml") || it.path.endsWith(".yaml") }.take(15)
        .firstOrNull { workflowDeploysPages(github, repo, it.path) }
    if (!hasPages && deployer == null) return null
    return PagesSite(siteUrl(github, repo), deployer?.name, hasPages)
}

/** The site at the top of the repository overview, with a button that opens it in the browser. */
@Composable
internal fun PagesSiteCard(site: PagesSite, onOpen: (String) -> Unit) {
    VardeCard {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text("Website", style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.primary, fontWeight = FontWeight.SemiBold)
                Text(site.label, style = MaterialTheme.typography.bodyMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                val source = site.workflow?.let { "Published by “$it”" } ?: "GitHub Pages"
                Text(if (site.enabled) source else "$source · Pages may not be turned on yet", style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            Button(onClick = { onOpen(site.url) }) { Text("Open site") }
        }
    }
}

/** On a successful run of a workflow that deploys to Pages, a button to open the site it published. */
@Composable
internal fun RunPagesSite(github: GitHubApi, repo: Repo, runId: Long, onOpen: (String) -> Unit) {
    var url by remember(runId) { mutableStateOf<String?>(null) }
    LaunchedEffect(repo.id, runId) {
        val run = quietly { parseRunInfo(github.load(repoApi(repo) + "/actions/runs/$runId").body) } ?: return@LaunchedEffect
        if (run.conclusion != "success" || run.path.isBlank()) return@LaunchedEffect
        if (workflowDeploysPages(github, repo, run.path, run.headSha.ifBlank { null })) url = siteUrl(github, repo)
    }
    val site = url ?: return
    OutlinedButton(onClick = { onOpen(site) }, modifier = Modifier.fillMaxWidth()) {
        Text("Open the published site", maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}
