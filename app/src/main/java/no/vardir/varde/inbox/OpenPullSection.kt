package no.vardir.varde.inbox

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.TextButton
import androidx.compose.material3.Text
import no.vardir.varde.github.RateLimited
import no.vardir.varde.products.FoundPull
import no.vardir.varde.ui.StatusBadge
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import java.time.Instant
import no.vardir.varde.github.GitHubApi
import no.vardir.varde.github.Repo
import no.vardir.varde.github.Unauthorized
import no.vardir.varde.ui.Chevron
import no.vardir.varde.ui.Notice
import no.vardir.varde.ui.NoticeKind
import no.vardir.varde.ui.ScreenGutter
import no.vardir.varde.ui.SectionHeader
import no.vardir.varde.ui.Tag
import no.vardir.varde.ui.VardeCard

@Composable
internal fun rememberOpenPulls(github: GitHubApi, repos: List<Repo>, reload: Int): OpenPulls? = key(github, repos, reload) {
    produceState<OpenPulls?>(null) {
        try { value = loadOpenPulls(repos, github::load) }
        catch (_: Unauthorized) { /* SessionGitHub signs out. */ }
    }.value
}

@Composable
internal fun rememberDetails(github: GitHubApi, repos: List<Repo>, result: OpenPulls, reload: Int, limit: Int): Map<FoundPull, PullReview> {
    val details = remember(github, repos, result, reload) { mutableStateMapOf<FoundPull, PullReview>() }
    LaunchedEffect(result, repos, limit, reload) {
        val included = repos.associateBy { it.id }
        for (pull in result.pulls.take(limit)) {
            if (pull in details) continue
            val repo = included[pull.repoId] ?: continue
            try { details[pull] = loadReview(repo, pull.number, github::load) }
            catch (_: Unauthorized) { break }
            catch (_: RateLimited) {
                result.pulls.take(limit).filterNot { it in details }.forEach { details[it] = PullReview(null, null) }
                break
            }
        }
    }
    return details.toMap()
}

internal fun LazyListScope.openPullSection(
    result: OpenPulls?, repos: List<Repo>, now: Instant, onOpen: (Long, Int) -> Unit, details: Map<FoundPull, PullReview>,
    filter: PullFilter, select: (PullFilter) -> Unit, limit: Int, more: () -> Unit,
) {
    val gutter = Modifier.padding(horizontal = ScreenGutter)
    if (result == null) {
        item { Notice("Loading open pull requests…", "Checking included repositories.", modifier = gutter) }
        return
    }
    if (result.incomplete) item {
        Notice("Pull requests may be missing or outdated",
            result.problem ?: "Some results were saved offline, unavailable, or limited by GitHub. Refresh to try again.", NoticeKind.Warning, gutter)
    }
    if (result.pulls.isEmpty()) {
        if (!result.incomplete) item {
            if (repos.isEmpty()) Notice("No included repositories", "Include a repository to see its pull requests.", modifier = gutter)
            else Notice("No open pull requests", "You're up to date across included repositories.", modifier = gutter)
        }
        return
    }
    val names = repos.associate { it.id to "${it.owner}/${it.name}" }
    item { SectionHeader(if (result.incomplete) "Showing ${result.pulls.size} results" else "Open pull requests · ${result.pulls.size}", gutter) }
    val visible = result.pulls.filter { pull ->
        val review = details[pull]
        filter == PullFilter.All || if (review != null) filter in review.filters else filter == PullFilter.Draft && pull.draft
    }
    item {
        FilterStrip(PullFilter.entries.map { it.title }, filter.ordinal) { select(PullFilter.entries[it]) }
        val checked = details.values.count { it.pr != null }
        if (checked < result.pulls.size) Text("Status available for $checked of ${result.pulls.size} PRs", gutter,
            style = MaterialTheme.typography.bodySmall)
        if (limit < result.pulls.size) TextButton(onClick = more, modifier = gutter) { Text("Check next 10") }
        if (visible.isEmpty()) Text("No matches in loaded results.", gutter)
    }
    items(visible, key = { "pull:${it.repoId}:${it.number}" }) { pull ->
        VardeCard(gutter, onClick = { onOpen(pull.repoId, pull.number) }) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text(pull.title, style = MaterialTheme.typography.titleSmall)
                    val age = relativeAge(pull.updatedAt, now)
                    Text("${names.getValue(pull.repoId)} #${pull.number}" + (age?.let { " · $it" } ?: ""),
                        style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    val detail = details[pull]
                    detail?.pr?.let { pr ->
                        Text("@${pr.author} · ${pr.changedFiles} files · +${pr.additions} −${pr.deletions}", style = MaterialTheme.typography.bodySmall)
                    }
                    if (detail != null) StatusBadge(detail.badge)
                    if ((detail?.pr?.draft ?: pull.draft) && detail?.badge?.label != "Draft") Tag("Draft")
                }
                Chevron()
            }
        }
    }
}
