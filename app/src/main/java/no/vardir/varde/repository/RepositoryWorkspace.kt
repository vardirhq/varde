package no.vardir.varde.repository

import java.text.DateFormat
import java.util.Date
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import org.json.JSONArray
import org.json.JSONObject
import no.vardir.varde.assist.OnDeviceAssistant
import no.vardir.varde.builds.BuildsPage
import no.vardir.varde.builds.RunBuilds
import no.vardir.varde.delegation.DelegationTracker
import no.vardir.varde.delegation.HandoverDialog
import no.vardir.varde.github.GitHubApi
import no.vardir.varde.github.Repo
import no.vardir.varde.github.WriteKind
import no.vardir.varde.inbox.DismissedItems
import no.vardir.varde.ui.CenteredLoader
import no.vardir.varde.ui.DetailTopBar
import no.vardir.varde.ui.LocalInAppLink
import no.vardir.varde.ui.LocalRepoImages
import no.vardir.varde.ui.Notice
import no.vardir.varde.ui.NoticeKind
import no.vardir.varde.ui.RepoImageLoader
import no.vardir.varde.ui.ScreenGutter
import no.vardir.varde.ui.SectionHeader
import no.vardir.varde.ui.VardeCard
import no.vardir.varde.github.repoApi
import no.vardir.varde.github.jsonText
import no.vardir.varde.github.CachedResponse

/** A diff line someone wants to comment on, with its file. */
private data class LineComment(val path: String, val line: DiffLine)

@Composable
internal fun RepositoryWorkspace(github: GitHubApi, delegations: DelegationTracker, assistant: OnDeviceAssistant, dismissed: DismissedItems, repo: Repo,
        route: String, onNavigate: (String) -> Unit, onBack: () -> Unit) {
    val page = remember(route) { WorkspacePage.parse(route) }
    if (page == null) {
        Column(Modifier.fillMaxSize()) {
            DetailTopBar("Page not found", onBack, eyebrow = "${repo.owner} / ${repo.name}")
            Notice("This page can't be opened", "The link may be from an older version of Varde.", NoticeKind.Warning,
                    Modifier.padding(horizontal = ScreenGutter))
        }
        return
    }
    var payload by remember { mutableStateOf<CachedResponse?>(null) }
    var error by remember { mutableStateOf<String?>(null) }
    var loading by remember { mutableStateOf(true) }
    var generation by remember { mutableIntStateOf(0) }
    var showHandover by remember { mutableStateOf(false) }
    var confirmRerun by remember { mutableStateOf(false) }
    var runWorkflow by remember { mutableStateOf(false) }
    var writeKind by remember { mutableStateOf<WriteKind?>(null) }
    var lineComment by remember { mutableStateOf<LineComment?>(null) }
    // The result of the last GitHub action on this page, shown at the top.
    var notice by remember(route) { mutableStateOf<Pair<NoticeKind, String>?>(null) }
    var rerunning by remember { mutableStateOf(false) }
    // The overview also shows a README preview; a missing README just means no card.
    var readme by remember(repo.id) { mutableStateOf<Readme?>(null) }
    // And the repository's Pages site, when its workflows or settings show one.
    var pagesSite by remember(repo.id) { mutableStateOf<PagesSite?>(null) }
    var diffComments by remember { mutableStateOf<Map<String, List<String>>>(emptyMap()) }
    var diffCommentWarning by remember { mutableStateOf<String?>(null) }
    val scope = rememberCoroutineScope()
    val uri = LocalUriHandler.current
    fun navigate(next: String) = onNavigate(next)
    fun done(message: String) { notice = NoticeKind.Success to message; generation++ }
    val source = page.source(repo)

    LaunchedEffect(repo.id, route, generation) {
        loading = true; error = null; payload = null
        try { payload = if (source.all) github.loadAll(source.path, source.maxItems) else github.load(source.path) }
        catch (e: CancellationException) { throw e }
        catch (e: Exception) { error = e.message ?: "Unable to load this view." }
        finally { loading = false }
    }
    LaunchedEffect(repo.id, route, generation) {
        if (page != WorkspacePage.Overview) return@LaunchedEffect
        readme = try { parseReadme(github.load(repoApi(repo) + "/readme").body) } catch (e: CancellationException) { throw e } catch (_: Exception) { null }
    }
    LaunchedEffect(repo.id, payload) {
        val body = payload?.body
        if (page != WorkspacePage.Overview || body == null) return@LaunchedEffect
        val site = findPagesSite(github, repo, runCatching { JSONObject(body).optBoolean("has_pages") }.getOrDefault(false))
        pagesSite = site
        // Show the site at once; what's live and how fresh it is follows.
        if (site != null && site.deploy == null) findPagesDeploy(github, repo)?.let { pagesSite = site.copy(deploy = it) }
    }
    LaunchedEffect(repo.id, route, generation) {
        diffComments = emptyMap()
        diffCommentWarning = null
        if (page is WorkspacePage.Changes) {
            try {
                val response = github.loadAll(WorkspacePage.ReviewComments(page.number).source(repo).path)
                val comments = JSONArray(response.body)
                diffComments = (0 until comments.length()).mapNotNull { comments.optJSONObject(it) }
                    .groupBy { jsonText(it, "path") }
                    .mapValues { (_, entries) -> entries.map {
                        val author = it.optJSONObject("user")?.optString("login").orEmpty()
                        val line = if (it.isNull("line")) "outdated line" else "line " + it.optInt("line")
                        "$author · $line\n" + jsonText(it, "body")
                    } }
                if (response.cached || response.truncated) diffCommentWarning =
                    "Review comments may be cached or incomplete. Open GitHub for the full conversation."
            } catch (e: CancellationException) { throw e }
            catch (_: Exception) { diffCommentWarning = "Review comments couldn't be loaded." }
        }
    }

    // Dialogs
    writeKind?.let { kind ->
        val number = page.itemNumber
        val data = payload
        if (number != null && data != null) {
            val sha = runCatching { JSONObject(data.body).optJSONObject("head")?.optString("sha").orEmpty() }.getOrDefault("")
            GitHubActionDialog(github, assistant, repo, number, kind, sha, page is WorkspacePage.Pull,
                onDismiss = { writeKind = null; generation++ }, onSuccess = { message -> writeKind = null; done(message) })
        }
    }
    lineComment?.let { target ->
        val number = page.itemNumber ?: return@let
        val side = if (target.line.side == DiffSide.LEFT) "removed" else "new"
        ConfirmedWriteDialog("Comment on ${target.path.substringAfterLast('/')}:${target.line.line}",
            "Posts a review comment on $side line ${target.line.line} of ${target.path} in #$number:\n\n${target.line.text.take(200)}",
            "Post comment", onDismiss = { lineComment = null }, onDone = { lineComment = null; done(it) }, field = WriteField("Comment")) { body ->
            // Comments attach to the pull request's current head commit, checked online right before posting.
            val pr = github.load(repoApi(repo) + "/pulls/$number")
            check(!pr.cached) { "Can't check the pull request offline. Reconnect and try again." }
            val head = parsePullRequest(pr.body)
            check(head.open) { "#$number is no longer open." }
            github.send("POST", repoApi(repo) + "/pulls/$number/comments", "Posting the comment", JSONObject().put("body", body)
                .put("commit_id", head.headSha).put("path", target.path).put("line", target.line.line).put("side", target.line.side?.name))
            "Comment posted on ${target.path.substringAfterLast('/')} line ${target.line.line}."
        }
    }
    if (runWorkflow) RunWorkflowDialog(github, repo, onDismiss = { runWorkflow = false }, onStarted = { runWorkflow = false; done(it) })
    if (showHandover) HandoverDialog(github, delegations, assistant, repo, route, payload) { showHandover = false }
    if (confirmRerun) AlertDialog(
        onDismissRequest = { confirmRerun = false },
        title = { Text("Rerun failed jobs?") },
        text = { Text("GitHub will rerun failed jobs in this workflow run. This may consume Actions minutes.") },
        confirmButton = { TextButton(onClick = {
            confirmRerun = false
            val runId = (page as? WorkspacePage.Run)?.id
            if (runId != null) scope.launch {
                rerunning = true
                try {
                    github.rerunFailedJobs(repo, runId)
                    notice = NoticeKind.Success to "GitHub accepted the rerun. Refresh to see the new attempt."
                } catch (e: CancellationException) { throw e }
                catch (e: Exception) { notice = NoticeKind.Error to (e.message ?: "Rerun failed.") }
                finally { rerunning = false }
            }
        }) { Text("Rerun failed jobs") } },
        dismissButton = { TextButton(onClick = { confirmRerun = false }) { Text("Cancel") } }
    )

    Surface(modifier = Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background, contentColor = MaterialTheme.colorScheme.onSurface) {
      // Links to other docs in this repository open here instead of in the browser.
      val images = remember(repo.id) { RepoImageLoader(github, repo) }
      CompositionLocalProvider(LocalRepoImages provides images, LocalInAppLink provides { url ->
          repoBlobPath(url.substringBefore('#'), repo.owner,
                  repo.name)?.takeIf { isDocPath(it) }?.let { navigate(WorkspacePage.Files(it).route); true } ?: false
      }) {
      Column(Modifier.fillMaxSize()) {
        DetailTopBar(if (page == WorkspacePage.Overview) repo.name else page.title, onBack,
            eyebrow = if (page == WorkspacePage.Overview) repo.owner else "${repo.owner} / ${repo.name}", actions = {
            IconButton(onClick = { generation++ }, enabled = !loading) { Icon(Icons.Default.Refresh, contentDescription = "Refresh") }
        }, titleActions = if (page != WorkspacePage.Overview) null else { {
            // The site turns up after the rest of the overview; beside the title, it doesn't move anything.
            pagesSite?.let { PagesSiteActions(it, repo.defaultBranch.ifBlank { "the default branch" }) { url -> runCatching { uri.openUri(url) } } }
        } })
        if (loading && payload == null && error == null) CenteredLoader(page.loadingLabel)
        else LazyColumn(
            modifier = Modifier.fillMaxSize(),
            contentPadding = PaddingValues(start = ScreenGutter, end = ScreenGutter, bottom = 28.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            if (page is WorkspacePage.Log || page is WorkspacePage.Changes) item {
                OutlinedButton(onClick = { showHandover = true }, modifier = Modifier.fillMaxWidth()) { Text("Prepare agent handover") }
            }
            notice?.let { (kind, message) -> item { Notice(if (kind == NoticeKind.Error) "Not done" else "Done", message, kind) } }
            error?.let { message -> item {
                if (page == WorkspacePage.Readme && message.contains("404")) Notice("No README", "This repository has no README on its default branch.")
                else Notice("Couldn't load this view", message, NoticeKind.Error)
            } }
            payload?.let { response ->
                if (response.cached) item { Notice("Offline copy", "Saved ${DateFormat.getDateTimeInstance().format(Date(response.savedAt))}") }
                if (response.truncated) item {
                    Notice("Not everything is shown", "This list is longer than Varde loads at once. Open it on GitHub for the rest.", NoticeKind.Warning)
                }
                when (page) {
                    is WorkspacePage.Log -> item { JobLogPanel(response.body, assistant) }
                    WorkspacePage.Docs -> item {
                        val index = runCatching { parseDocIndex(response.body) }.getOrNull()
                        if (index == null) Notice("Couldn't list docs", "Use Files to browse the repository.", NoticeKind.Warning)
                        else DocsList(index) { doc -> navigate(WorkspacePage.Files(doc.path).route) }
                    }
                    WorkspacePage.Readme -> item {
                        val parsed = parseReadme(response.body)
                        if (parsed == null) Notice("Couldn't show this README", "It may be binary or too unusual to display. Open it on GitHub.",
                                NoticeKind.Warning)
                        else VardeCard {
                            ReadmeContent(parsed)
                            if (parsed.htmlUrl.startsWith("https://github.com/")) {
                                TextButton(onClick = { runCatching { uri.openUri(parsed.htmlUrl) } }) { Text("Open on GitHub") }
                            }
                        }
                    }
                    is WorkspacePage.Builds -> item(key = "builds") { BuildsPage(github, repo, response.body, response.cached, page.sha) }
                    WorkspacePage.Releases -> item(key = "releases") { ReleasesPage(github, assistant, repo, response.body, response.cached,
                            onChanged = ::done) }
                    is WorkspacePage.Pull -> {
                        val pr = runCatching { parsePullRequest(response.body) }.getOrNull()
                        if (pr == null) item { Notice("Couldn't read this pull request", "The GitHub response could not be displayed.", NoticeKind.Error) }
                        else item(key = "pull:${pr.number}") {
                            PullRequestPage(github, repo, pr, response.cached, onNavigate = { navigate(it) },
                                onAction = { writeKind = it }, onHandover = { showHandover = true },
                                onOpenUrl = { runCatching { uri.openUri(it) } }, onChanged = ::done)
                        }
                    }
                    is WorkspacePage.Files -> fileItems(github, repo, page, response.body) { navigate(it) }
                    else -> linkItems(page, response, repo, readme, diffComments, diffCommentWarning, rerunning,
                        onNavigate = { navigate(it) }, onOpenUrl = { runCatching { uri.openUri(it) } },
                        onHandover = { showHandover = true }, onComment = { writeKind = WriteKind.COMMENT }, onRerun = { confirmRerun = true },
                        onRunWorkflow = { runWorkflow = true }, onCommentLine = if (response.cached) null else { path, line -> lineComment = LineComment(path,
                                line) },
                        runBuilds = { runId ->
                            item(key = "run-site") { RunPagesSite(github, repo, runId) { runCatching { uri.openUri(it) } } }
                            item(key = "run-builds") { RunBuilds(github, repo, runId) }
                        },
                        runExtras = { runId ->
                            item { CancelRun(github, repo, runId, onDone = ::done) }
                            item { SectionHeader("Not going to fix it?") }
                            item { RunActions(github, dismissed, repo, runId, onDeleted = onBack) }
                        })
                }
            }
        }
      }
      }
    }
}
