package no.vardir.varde.inbox

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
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

internal fun LazyListScope.openPullSection(result: OpenPulls?, repos: List<Repo>, now: Instant, onOpen: (Long, Int) -> Unit) {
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
    items(result.pulls, key = { "pull:${it.repoId}:${it.number}" }) { pull ->
        VardeCard(gutter, onClick = { onOpen(pull.repoId, pull.number) }) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text(pull.title, style = MaterialTheme.typography.titleSmall)
                    val age = relativeAge(pull.updatedAt, now)
                    Text("${names.getValue(pull.repoId)} #${pull.number}" + (age?.let { " · $it" } ?: ""),
                        style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    if (pull.draft) Tag("Draft")
                }
                Chevron()
            }
        }
    }
}
