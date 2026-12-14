package no.vardir.varde.inbox

import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import java.time.Instant
import no.vardir.varde.AlertCategory
import no.vardir.varde.NotificationPrefs
import no.vardir.varde.VardeNotifications
import no.vardir.varde.github.GitHubApi
import no.vardir.varde.github.Repo
import no.vardir.varde.github.Unauthorized
import no.vardir.varde.ui.*

@Composable
internal fun rememberCi(github: GitHubApi, repos: List<Repo>, reload: Int): CiResults? = key(github, repos, reload) {
    produceState<CiResults?>(null) {
        try { value = loadCi(repos, github::load) }
        catch (_: Unauthorized) { /* The session signs out. */ }
    }.value
}

@Composable
internal fun FilterStrip(labels: List<String>, selected: Int, select: (Int) -> Unit) {
    Row(Modifier.horizontalScroll(rememberScrollState()).padding(horizontal = ScreenGutter), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        labels.forEachIndexed { index, label ->
            FilterChip(selected == index, onClick = { select(index) }, label = { Text(label) })
        }
    }
}

internal fun LazyListScope.ciSection(result: CiResults?, filter: RunFilter, select: (RunFilter) -> Unit, user: String, open: (Long, Long) -> Unit) {
    val gutter = Modifier.padding(horizontal = ScreenGutter)
    if (result == null) {
        item { Notice("Loading workflow runs…", "Checking included repositories.", modifier = gutter) }
        return
    }
    item {
        FilterStrip(RunFilter.entries.map { it.label }, filter.ordinal) { select(RunFilter.entries[it]) }
        Text("Latest 20 runs per repository · active first", gutter, style = MaterialTheme.typography.bodySmall)
    }
    if (result.partial) item {
        Notice("Results may be missing or outdated", if (result.limited) "GitHub rate limit reached. Refresh later."
            else "Some repositories were unavailable or loaded from saved data.", NoticeKind.Warning, gutter)
    }
    val runs = result.runs.filter(filter::accepts)
    if (runs.isEmpty()) item { Notice("No matching runs shown", "Try another filter or refresh.", modifier = gutter) }
    items(runs, key = { "run:${it.repo.id}:${it.id}" }) { run ->
        VardeCard(gutter, onClick = { open(run.repo.id, run.id) }) {
            Row {
                Text("${run.name} #${run.number}", Modifier.weight(1f), style = MaterialTheme.typography.titleSmall)
                StatusBadge(run.status)
            }
            Text("${run.repo.owner}/${run.repo.name} · ${run.branch}", style = MaterialTheme.typography.bodyMedium)
            val now = Instant.now()
            val detail = listOfNotNull(run.sha.take(7).ifBlank { null }, run.duration(now), relativeAge(run.updated, now)?.let { "Updated $it" })
            Text(detail.joinToString(" · "), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            if (!run.completed) WatchRun(user, run)
        }
    }
}

@Composable
private fun WatchRun(user: String, run: CiRun) {
    val context = LocalContext.current
    val prefs = remember { NotificationPrefs(context) }
    var watching by remember(user, run.id) { mutableStateOf(run.id in prefs.watches(user).keys) }
    var hint by rememberSaveable { mutableStateOf(false) }
    TextButton(onClick = {
        prefs.reload()
        hint = !watching && (!prefs.enabled || AlertCategory.Watched !in prefs.categories || !VardeNotifications.canPost(context))
        if (!hint) {
            prefs.watch(user, run.id, run.repo.id, !watching)
            watching = !watching
        }
    }) { Text(if (watching) "Stop watching" else "Notify when finished") }
    if (hint) Text("Enable notifications and Watched runs in Settings first.", style = MaterialTheme.typography.bodySmall)
    if (watching) Text("Checked about every 30 minutes.", style = MaterialTheme.typography.bodySmall)
}
