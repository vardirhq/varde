package no.vardir.varde.repository

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import org.json.JSONArray
import org.json.JSONObject
import no.vardir.varde.delegation.actionJobRoute
import no.vardir.varde.delegation.hasFailedJobs
import no.vardir.varde.github.Repo
import no.vardir.varde.ui.NavRow
import no.vardir.varde.ui.Notice
import no.vardir.varde.ui.NoticeKind
import no.vardir.varde.ui.SectionHeader
import no.vardir.varde.ui.StatusLabel
import no.vardir.varde.ui.VardeCard
import no.vardir.varde.ui.WorkspaceMarkdown
import no.vardir.varde.ui.ciStatus
import no.vardir.varde.ui.commitStatus
import no.vardir.varde.ui.pullState
import no.vardir.varde.github.jsonText
import no.vardir.varde.github.CachedResponse

internal data class WorkspaceLink(val title: String, val subtitle: String, val route: String, val status: StatusLabel? = null)

/** Every list-shaped page, plus the overview, issue and run pages that are built from rows and buttons. */
internal fun LazyListScope.linkItems(
    page: WorkspacePage, response: CachedResponse, repo: Repo, readme: Readme?, pagesSite: PagesSite?, diffComments: Map<String, List<String>>,
    diffCommentWarning: String?, rerunning: Boolean, onNavigate: (String) -> Unit, onOpenUrl: (String) -> Unit,
    onHandover: () -> Unit, onComment: () -> Unit, onRerun: () -> Unit, onRunWorkflow: () -> Unit,
    onCommentLine: ((String, DiffLine) -> Unit)?, runBuilds: LazyListScope.(Long) -> Unit, runExtras: LazyListScope.(Long) -> Unit,
) {
    val result = runCatching { workspaceLinks(page, response.body) }
    val links = result.getOrDefault(emptyList())
    if (result.isFailure) item { Notice("Couldn't read this view", "The GitHub response could not be displayed.", NoticeKind.Error) }
    if (page == WorkspacePage.Overview && repo.description.isNotBlank()) item {
        Text(repo.description, color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.bodyMedium,
            modifier = Modifier.padding(bottom = 8.dp))
    }
    if (page == WorkspacePage.Runs && !response.cached) item {
        OutlinedButton(onClick = onRunWorkflow, modifier = Modifier.fillMaxWidth()) { Text("Run a workflow…") }
    }
    if (links.isEmpty() && result.isSuccess) item { Notice("Nothing here yet", "There is nothing to show in this view.") }
    // Overview: the starting point for handing a new task about this repository to an agent.
    if (page == WorkspacePage.Overview) item {
        OutlinedButton(onClick = onHandover, modifier = Modifier.fillMaxWidth()) { Text("Hand a task to an agent") }
    }
    if (page is WorkspacePage.Issue) {
        item { OutlinedButton(onClick = onHandover, modifier = Modifier.fillMaxWidth()) { Text("Hand this issue to an agent") } }
        if (response.cached) item { Notice("Actions unavailable offline", "Reconnect and refresh before submitting GitHub actions.") }
        else item { OutlinedButton(onClick = onComment, modifier = Modifier.fillMaxWidth()) { Text("Add comment") } }
    }
    diffCommentWarning?.let { message -> item { Notice("Review comments", message) } }
    val markdown = page is WorkspacePage.Issue || page is WorkspacePage.IssueComments || page is WorkspacePage.Comments || page is WorkspacePage.ReviewComments
    items(links) { link ->
        val external = link.route.startsWith("https://github.com/")
        when {
            page is WorkspacePage.Changes -> DiffCard(link.title, link.subtitle, diffComments[link.title].orEmpty(),
                onOpen = if (external) ({ onOpenUrl(link.route) }) else null,
                onCommentLine = onCommentLine?.let { comment -> { line: DiffLine -> comment(link.title, line) } })
            markdown && (link.route.isBlank() || external) -> WorkspaceTextBlock(link.title, link.subtitle, markdown = true,
                onOpen = if (external) ({ onOpenUrl(link.route) }) else null)
            else -> NavRow(link.title, link.subtitle, link.status, onClick = if (link.route.isBlank()) null else {
                { if (external) onOpenUrl(link.route) else onNavigate(link.route) }
            })
        }
    }
    // The site card loads after the rest; below the rows, it can't push them down while you're about to tap one.
    if (page == WorkspacePage.Overview) pagesSite?.let { site ->
        item(key = "pages-site") { PagesSiteCard(site, repo.defaultBranch.ifBlank { "the default branch" }, onOpenUrl) }
    }
    if (page == WorkspacePage.Overview) readme?.let { r -> item(key = "readme") { ReadmePreviewCard(r) { onNavigate(WorkspacePage.Readme.route) } } }
    // Run page: jobs first, then what you can do about them.
    if (page is WorkspacePage.Run) {
        // Builds first: for a green run, installing what it built is usually why you're here.
        if (!response.cached) runBuilds(page.id)
        item { SectionHeader("Act") }
        if (hasFailedJobs(response.body)) item {
            Button(onClick = onRerun, enabled = !rerunning && !response.cached, modifier = Modifier.fillMaxWidth()) {
                Text(if (rerunning) "Requesting rerun…" else "Rerun failed jobs")
            }
        }
        item { OutlinedButton(onClick = onHandover, modifier = Modifier.fillMaxWidth()) { Text("Prepare agent handover") } }
        if (!response.cached) runExtras(page.id)
    }
}

@Composable
internal fun WorkspaceTextBlock(title: String, text: String, markdown: Boolean = false, onOpen: (() -> Unit)? = null) {
    VardeCard {
        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Text(title, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold, color = MaterialTheme.colorScheme.primary)
            if (markdown) WorkspaceMarkdown(text)
            else Text(text, style = MaterialTheme.typography.bodySmall, fontFamily = FontFamily.Default, color = MaterialTheme.colorScheme.onSurface)
            if (onOpen != null) TextButton(onClick = onOpen) { Text("Open on GitHub") }
        }
    }
}

internal fun workspaceLinks(page: WorkspacePage, body: String): List<WorkspaceLink> {
    if (page == WorkspacePage.Overview) {
        val details = JSONObject(body)
        return listOf(
            WorkspaceLink("Repository details",
                    "README · default branch ${jsonText(details, "default_branch", "unknown")} · ${details.optInt("open_issues_count")} open issues and " +
                            "PRs", WorkspacePage.Readme.route),
            WorkspaceLink("Commits", "Recent changes", WorkspacePage.Commits.route),
            WorkspaceLink("Issues", "Open issues", WorkspacePage.Issues.route),
            WorkspaceLink("Pull requests", "Review changes and checks", WorkspacePage.Pulls.route),
            WorkspaceLink("Workflows", "Runs, jobs and logs", WorkspacePage.Runs.route),
            WorkspaceLink("Releases", "What's unreleased, and drafting the next release", WorkspacePage.Releases.route),
            WorkspaceLink("Builds and images", "Install an APK or compare workflow screenshots", WorkspacePage.Builds().route),
            WorkspaceLink("Docs", "README, guides and other markdown documents", WorkspacePage.Docs.route),
            WorkspaceLink("Files", "Browse repository files", WorkspacePage.Files("").route),
        )
    }
    val parsed = org.json.JSONTokener(body).nextValue()
    if (page is WorkspacePage.Issue && parsed is JSONObject) return listOf(
        WorkspaceLink(jsonText(parsed, "title"), jsonText(parsed, "body", "No description"), ""),
        WorkspaceLink("Comments", "Read conversation", WorkspacePage.IssueComments(page.number).route),
    )
    if (page is WorkspacePage.Checks && parsed is JSONObject) {
        val checks = parsed.optJSONArray("check_runs") ?: JSONArray()
        return (0 until checks.length()).map { i ->
            val o = checks.getJSONObject(i)
            val target = jsonText(o, "details_url").ifBlank { jsonText(o, "html_url") }
            WorkspaceLink(jsonText(o, "name"), "", actionJobRoute(target) ?: target, ciStatus(jsonText(o, "status"), jsonText(o, "conclusion")))
        }.ifEmpty { listOf(WorkspaceLink("No check runs", "No check runs were returned for this commit.", "")) }
    }
    if (page is WorkspacePage.Statuses && parsed is JSONObject) {
        val statuses = parsed.optJSONArray("statuses") ?: JSONArray()
        return (0 until statuses.length()).map { i -> val o = statuses.getJSONObject(i); WorkspaceLink(jsonText(o, "context"), jsonText(o, "description"),
                jsonText(o, "target_url"), commitStatus(jsonText(o, "state"))) }
            .ifEmpty { listOf(WorkspaceLink("No commit statuses", "GitHub checks may be available on the pull request page.", "")) }
    }
    val array = when {
        page == WorkspacePage.Runs && parsed is JSONObject -> parsed.optJSONArray("workflow_runs")
        page is WorkspacePage.Run && parsed is JSONObject -> parsed.optJSONArray("jobs")
        parsed is JSONArray -> parsed
        else -> null
    } ?: return emptyList()
    return (0 until array.length()).mapNotNull { i ->
        val o = array.optJSONObject(i) ?: return@mapNotNull null
        when (page) {
            WorkspacePage.Commits -> WorkspaceLink(o.optJSONObject("commit")?.optString("message")?.lineSequence()?.firstOrNull().orEmpty(), jsonText(o,
                    "sha").take(8), jsonText(o, "html_url"))
            WorkspacePage.Issues -> if (o.has("pull_request")) null
                else WorkspaceLink("#${o.optInt("number")} ${jsonText(o, "title")}", "Open issue", WorkspacePage.Issue(o.optInt("number")).route)
            WorkspacePage.Pulls -> WorkspaceLink("#${o.optInt("number")} ${jsonText(o, "title")}", o.optJSONObject("user")?.optString("login").orEmpty(),
                WorkspacePage.Pull(o.optInt("number")).route, pullState(jsonText(o, "state"), o.optBoolean("draft"), false))
            WorkspacePage.Runs -> WorkspaceLink(jsonText(o, "name", "Workflow"), listOf(jsonText(o, "head_branch"), jsonText(o,
                    "event")).filter { it.isNotBlank() }.joinToString(" · "),
                WorkspacePage.Run(o.optLong("id")).route, ciStatus(jsonText(o, "status"), jsonText(o, "conclusion")))
            is WorkspacePage.Run -> WorkspaceLink(jsonText(o, "name", "Job"), "", WorkspacePage.Log(o.optLong("id"), page.id).route,
                ciStatus(jsonText(o, "status"), jsonText(o, "conclusion")))
            is WorkspacePage.Changes -> WorkspaceLink(jsonText(o, "filename"), jsonText(o, "patch", "Patch unavailable"), jsonText(o, "blob_url"))
            is WorkspacePage.Comments, is WorkspacePage.ReviewComments, is WorkspacePage.IssueComments ->
                WorkspaceLink(o.optJSONObject("user")?.optString("login").orEmpty(), jsonText(o, "body"), jsonText(o, "html_url"))
            else -> null
        }
    }
}
