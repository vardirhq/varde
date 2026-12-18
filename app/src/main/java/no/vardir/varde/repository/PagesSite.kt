package no.vardir.varde.repository

import android.util.Base64
import androidx.compose.foundation.layout.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Info
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.CancellationException
import java.time.Instant
import org.json.JSONArray
import org.json.JSONObject
import no.vardir.varde.github.GitHubApi
import no.vardir.varde.github.Repo
import no.vardir.varde.github.jsonText
import no.vardir.varde.github.pathPart
import no.vardir.varde.github.repoApi
import no.vardir.varde.inbox.relativeAge
import no.vardir.varde.ui.VardeTheme

/**
 * A repository's GitHub Pages site. [workflow] names the workflow that deploys it, when one was found; [enabled] is
 * GitHub's own `has_pages`, false when only a workflow suggests a site. [deploy] is what is live, once looked up.
 */
internal data class PagesSite(val url: String, val workflow: String?, val enabled: Boolean, val deploy: PagesDeploy? = null) {
    val label get() = url.substringAfter("://").trimEnd('/')
}

/**
 * The deploy that is live: the commit it was built from, when it went live, the commit's title, and how many commits the
 * default branch has that the site doesn't ([behind], null when unknown).
 */
internal data class PagesDeploy(val sha: String, val at: String, val title: String, val behind: Int?)

/** Deployment ids and commits from GET /deployments?environment=github-pages, newest first. */
internal fun parsePagesDeployments(body: String): List<Pair<Long, String>> = runCatching {
    val array = JSONArray(body)
    (0 until array.length()).mapNotNull { array.optJSONObject(it) }.map { it.optLong("id") to jsonText(it, "sha") }
        .filter { it.first > 0 && it.second.isNotBlank() }
}.getOrDefault(emptyList())

/** When a deployment went live, from its newest status; null unless that status is success (superseded ones are inactive). */
internal fun liveSince(statusesBody: String): String? = runCatching {
    JSONArray(statusesBody).optJSONObject(0)?.takeIf { jsonText(it, "state") == "success" }?.let { jsonText(it, "created_at") }
}.getOrNull()?.takeIf { it.isNotBlank() }

/** The first line of a commit's message, from GET /commits/{sha}. */
internal fun commitTitle(body: String): String = runCatching {
    JSONObject(body).optJSONObject("commit")?.optString("message").orEmpty().lineSequence().first().trim()
}.getOrDefault("")

/** "Updated 3h ago from abc1234" and whether the default branch has moved on since, for the site card. */
internal fun deployLines(deploy: PagesDeploy, branch: String, now: Instant): List<String> {
    val age = relativeAge(deploy.at, now)?.let { if (it == "now") "just now" else "$it ago" }
    val updated = listOfNotNull(age?.let { "Updated $it" }, "from ${deploy.sha.take(7)}").joinToString(" ")
    val behind = when (deploy.behind) {
        null -> null
        0 -> "Up to date with $branch"
        1 -> "1 newer commit on $branch isn't live yet"
        else -> "${deploy.behind} newer commits on $branch aren't live yet"
    }
    return listOfNotNull(updated, deploy.title.ifBlank { null }?.let { "“$it”" }, behind)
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

/** The build `status` from GET /pages: "built", "building", "errored", or null when there is none (or no answer). */
internal fun parsePagesStatus(body: String): String? = runCatching { jsonText(JSONObject(body), "status") }.getOrNull()?.ifBlank { null }

/**
 * Whether a site turned on in the settings (`has_pages`) is really there: GitHub built it, or a deploy to `github-pages`
 * is live. Pages can be turned on without anything ever being published, and then the address is a 404.
 */
internal fun pagesPublished(status: String?, deploy: PagesDeploy?): Boolean = status == "built" || deploy != null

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

/** The site address and build status from GET /pages; the default address and no status when it can't be read. */
private suspend fun pagesSettings(github: GitHubApi, repo: Repo): Pair<String, String?> {
    val body = quietly { github.load(repoApi(repo) + "/pages").body }
    return (body?.let(::parsePagesUrl) ?: defaultPagesUrl(repo.owner, repo.name)) to body?.let(::parsePagesStatus)
}

/**
 * Finds the repository's Pages site from its workflows and GitHub's Pages settings. Returns null when neither shows one,
 * and when Pages is only turned on, with no deploying workflow and nothing ever published. [hasPages] is `has_pages`
 * from the repository itself. The live deploy is included when it had to be looked up to decide.
 */
internal suspend fun findPagesSite(github: GitHubApi, repo: Repo, hasPages: Boolean): PagesSite? {
    val workflows = quietly { parseWorkflows(github.load(repoApi(repo) + "/actions/workflows?per_page=100").body) }.orEmpty()
    val deployer = workflows.filter { it.path.endsWith(".yml") || it.path.endsWith(".yaml") }.take(15)
        .firstOrNull { workflowDeploysPages(github, repo, it.path) }
    if (!hasPages && deployer == null) return null
    val (url, status) = pagesSettings(github, repo)
    if (deployer != null) return PagesSite(url, deployer.name, hasPages)
    val deploy = if (status == "built") null else findPagesDeploy(github, repo)
    return if (pagesPublished(status, deploy)) PagesSite(url, null, true, deploy) else null
}

/** The live deploy of the site, or null when GitHub shows none (or the token can't read deployments). */
internal suspend fun findPagesDeploy(github: GitHubApi, repo: Repo): PagesDeploy? {
    val api = repoApi(repo)
    val deployments = quietly { parsePagesDeployments(github.load("$api/deployments?environment=github-pages&per_page=5").body) }.orEmpty()
    for ((id, sha) in deployments) {
        val at = quietly { liveSince(github.load("$api/deployments/$id/statuses?per_page=1").body) } ?: continue
        val title = quietly { commitTitle(github.load("$api/commits/$sha").body) }.orEmpty()
        val branch = repo.defaultBranch.ifBlank { "HEAD" }
        val behind = quietly { parseUnreleased(github.load("$api/compare/$sha...${pathPart(branch)}?per_page=1").body).ahead }
        return PagesDeploy(sha, at, title, behind)
    }
    return null
}

/** What the site's details menu says: where the site comes from, then how fresh it is. */
internal fun siteDetailLines(site: PagesSite, branch: String, now: Instant): List<String> {
    val source = site.workflow?.let { "Published by “$it”" } ?: "GitHub Pages"
    return listOf(if (site.enabled) source else "$source · Pages may not be turned on yet") +
        (site.deploy?.let { deployLines(it, branch, now) } ?: emptyList())
}

/** How fresh the live site is, at a glance: [Stale] when the default branch has commits that aren't live yet. */
internal enum class SiteFreshness { Fresh, Stale, Unknown }

internal fun siteFreshness(site: PagesSite): SiteFreshness = when (site.deploy?.behind) {
    null -> SiteFreshness.Unknown
    0 -> SiteFreshness.Fresh
    else -> SiteFreshness.Stale
}

/** The info button's label, which says what its color shows. */
internal fun siteInfoLabel(freshness: SiteFreshness): String = when (freshness) {
    SiteFreshness.Fresh -> "About the website: up to date"
    SiteFreshness.Stale -> "About the website: newer commits aren't live yet"
    SiteFreshness.Unknown -> "About the website"
}

/** Beside the repository's name: an info button that shows the site's details in a menu, and a button that visits it. */
@Composable
internal fun PagesSiteActions(site: PagesSite, branch: String, onOpen: (String) -> Unit) {
    var details by remember { mutableStateOf(false) }
    Box {
        // Colored by freshness, so an outdated site shows before the menu is opened.
        val freshness = siteFreshness(site)
        val tint = when (freshness) {
            SiteFreshness.Fresh -> VardeTheme.colors.success
            SiteFreshness.Stale -> VardeTheme.colors.pending
            SiteFreshness.Unknown -> MaterialTheme.colorScheme.onSurfaceVariant
        }
        IconButton(onClick = { details = true }) { Icon(Icons.Default.Info, contentDescription = siteInfoLabel(freshness), tint = tint) }
        DropdownMenu(expanded = details, onDismissRequest = { details = false }) {
            Column(Modifier.widthIn(max = 300.dp).padding(horizontal = 16.dp, vertical = 8.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text("Website", style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.primary, fontWeight = FontWeight.SemiBold)
                Text(site.label, style = MaterialTheme.typography.bodyMedium)
                siteDetailLines(site, branch, Instant.now()).forEach {
                    Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = if (it.startsWith("“")) 2 else Int.MAX_VALUE, overflow = TextOverflow.Ellipsis)
                }
            }
            DropdownMenuItem(text = { Text("Visit site") }, onClick = { details = false; onOpen(site.url) })
        }
    }
    FilledTonalButton(onClick = { onOpen(site.url) }, contentPadding = PaddingValues(horizontal = 14.dp)) { Text("Visit") }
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
