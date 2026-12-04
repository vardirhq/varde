package no.vardir.varde.products

import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import java.time.Instant
import no.vardir.varde.delegation.DelegationTracker
import no.vardir.varde.delegation.label
import no.vardir.varde.github.GitHubApi
import no.vardir.varde.github.Repo
import no.vardir.varde.inbox.AttentionInbox
import no.vardir.varde.inbox.AttentionItem
import no.vardir.varde.inbox.AttentionKind
import no.vardir.varde.inbox.attentionRoute
import no.vardir.varde.inbox.mergeAttention
import no.vardir.varde.inbox.relativeAge
import no.vardir.varde.repository.RepositoryState
import no.vardir.varde.repository.WorkspacePage
import no.vardir.varde.repository.title
import no.vardir.varde.ui.CenteredLoader
import no.vardir.varde.ui.CollapsibleCard
import no.vardir.varde.ui.NavRow
import no.vardir.varde.ui.Notice
import no.vardir.varde.ui.StatusBadge
import no.vardir.varde.ui.StatusLabel
import no.vardir.varde.ui.StatusTone

/** Release readiness is checked for at most this many of a product's repositories. */
internal const val ReadinessRepoLimit = 12

/** Open pull requests failing checks and failed default-branch workflows in the product's repositories. */
internal fun productFailing(product: Product, inbox: AttentionInbox, repositories: RepositoryState): List<AttentionItem> =
    mergeAttention(productAttention(product, inbox.feedItems, repositories.excluded)
        .filter { it.kind == AttentionKind.ChecksFailing || it.kind == AttentionKind.WorkflowFailed })

/**
 * What happened in a product this week and what's stuck, collapsed to one line until opened. Everything is counted from
 * GitHub; nothing is scored or estimated.
 */
@Composable
internal fun ProductThisWeek(
    github: GitHubApi, insights: ProductInsights, inbox: AttentionInbox, delegations: DelegationTracker, repositories: RepositoryState,
    product: Product, repos: List<Repo>, onOpenRepo: (Repo, String) -> Unit,
) {
    val scope = rememberCoroutineScope()
    var refreshing by remember { mutableStateOf(false) }
    LaunchedEffect(product.id, repos) { insights.refresh(product, repos, github::load) }
    val week = insights.weeks[product.id]
    val now = remember(week) { Instant.now() }
    val failing = productFailing(product, inbox, repositories)
    val waiting = delegations.active.filter { it.repoId in product.repositoryIds && delegations.statuses[it.id]?.stage?.needsYou == true }
    fun repo(id: Long) = repos.firstOrNull { it.id == id }
    fun ago(at: String) = relativeAge(at, now)?.let { if (it == "now") "just now" else "$it ago" }
    val summary = when {
        repos.isEmpty() -> "No repositories linked."
        week == null -> "Checking…"
        else -> (weekLine(week, failing.size)?.removePrefix("This week: ") ?: "Quiet: nothing merged, released or stuck.")
    }
    CollapsibleCard("This week", summary, summaryTone = if (failing.isNotEmpty()) StatusTone.Failure else null, action = {
        TextButton(enabled = !refreshing && repos.isNotEmpty(), contentPadding = PaddingValues(0.dp), onClick = {
            refreshing = true
            scope.launch { try { insights.refresh(product, repos, github::load, force = true) } finally { refreshing = false } }
        }) { Text(if (refreshing) "Checking…" else "Check again") }
    }) {
        when {
            repos.isEmpty() -> Notice("No repositories linked", "Link repositories to see what merged, shipped and stalled.")
            week == null -> CenteredLoader("Checking this week…", Modifier.height(160.dp))
            else -> {
                if (week.incomplete) Text("Some GitHub data couldn't be loaded or was cut short, so this may be missing items.",
                    style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
                // Stuck first: what needs someone to act, most urgent first.
                WeekGroup("Failing", failing.size, StatusTone.Failure) {
                    failing.forEach { item -> repo(item.repositoryId)?.let { r ->
                        NavRow(item.title, listOfNotNull(r.name, item.kind.label, ago(item.updatedAt)).joinToString(" · ")) {
                            onOpenRepo(r, attentionRoute(item) ?: WorkspacePage.Overview.route)
                        }
                    } }
                }
                WeekGroup("Waiting for you", waiting.size, StatusTone.Pending) {
                    waiting.forEach { d -> repo(d.repoId)?.let { r ->
                        val status = delegations.statuses[d.id]
                        NavRow(d.title, listOfNotNull(r.name, status?.stage?.label).joinToString(" · "),
                            status?.stage?.let { StatusLabel(it.tone, it.label) }) {
                            onOpenRepo(r, (status?.pull?.number ?: d.pullNumber)?.let { WorkspacePage.Pull(it).route } ?: WorkspacePage.Overview.route)
                        }
                    } }
                }
                WeekGroup("Merged", week.merged.size, StatusTone.Success) {
                    week.merged.take(8).forEach { item -> repo(item.repoId)?.let { r ->
                        NavRow(item.title, listOfNotNull(item.repo, ago(item.at)).joinToString(" · ")) { onOpenRepo(r, item.route) }
                    } }
                    More(week.merged.size - 8)
                }
                WeekGroup("Released", week.released.size, StatusTone.Success) {
                    week.released.forEach { item -> repo(item.repoId)?.let { r ->
                        NavRow(item.title, listOfNotNull(item.repo, item.detail.ifBlank { null }, ago(item.at)).joinToString(" · ")) {
                            onOpenRepo(r, item.route)
                        }
                    } }
                }
                WeekGroup("Idle for a week or more", week.idle.size, StatusTone.Neutral) {
                    week.idle.take(6).forEach { item -> repo(item.repoId)?.let { r ->
                        NavRow(item.title, listOfNotNull(item.repo, item.detail.ifBlank { null },
                            relativeAge(item.at, now)?.let { "untouched for $it" }).joinToString(" · ")) { onOpenRepo(r, item.route) }
                    } }
                    More(week.idle.size - 6)
                }
            }
        }
    }
}

@Composable
private fun More(hidden: Int) {
    if (hidden > 0) Text("and $hidden more", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
}

@Composable
private fun WeekGroup(title: String, count: Int, tone: StatusTone, content: @Composable ColumnScope.() -> Unit) {
    if (count == 0) return
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        StatusBadge(StatusLabel(tone, "$title · $count"))
        content()
    }
}

/** Each repository's unreleased commits and default-branch checks, loaded one repository at a time. */
@Composable
internal fun rememberReadiness(github: GitHubApi, repos: List<Repo>): Map<Long, RepoReadiness> {
    var readiness by remember(repos) { mutableStateOf<Map<Long, RepoReadiness>>(emptyMap()) }
    LaunchedEffect(repos) {
        for (repo in repos.take(ReadinessRepoLimit)) {
            val r = try { loadReadiness(repo, github::load) } catch (e: CancellationException) { throw e } catch (_: Exception) {
                RepoReadiness(repo, null, null, null, failed = true)
            }
            readiness = readiness + (repo.id to r)
        }
    }
    return readiness
}

/** The verdict on one line; opened, each repository's readiness and the product's release requirements. */
@Composable
internal fun ProductRelease(
    product: Product, repos: List<Repo>, readiness: Map<Long, RepoReadiness>, results: List<RequirementResult>, editable: Boolean,
    onSave: (Set<ReleaseCheck>) -> Unit, onOpenRepo: (Repo, String) -> Unit, onOpenWork: (String) -> Unit,
) {
    val tone = when {
        results.any { it.state == RequirementState.Blocking } -> StatusTone.Failure
        results.isNotEmpty() && results.all { it.state == RequirementState.Met } -> StatusTone.Success
        else -> null
    }
    CollapsibleCard("Release", releaseVerdict(results), summaryTone = tone) {
        repos.take(ReadinessRepoLimit).forEach { repo ->
            val r = readiness[repo.id]
            NavRow(repo.name, r?.let(::readinessLine) ?: "Checking…", r?.let { StatusLabel(readinessTone(it), readinessBadge(it)) }) {
                onOpenRepo(repo, WorkspacePage.Releases.route)
            }
        }
        if (repos.size > ReadinessRepoLimit) Text("Showing the first $ReadinessRepoLimit repositories.", style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant)
        ReleaseRequirementsView(product, results, editable, onSave) { action ->
            when (action) {
                is ReleaseAction.OpenRepo -> repos.firstOrNull { it.id == action.repoId }?.let { onOpenRepo(it, action.route) }
                is ReleaseAction.OpenWork -> onOpenWork(action.itemId)
            }
        }
    }
}

private fun readinessBadge(r: RepoReadiness): String = when (readinessTone(r)) {
    StatusTone.Failure -> "Failing"
    StatusTone.Pending -> "Running"
    StatusTone.Success -> "Ready"
    else -> when {
        r.latestTag == null && !r.failed -> "No release"
        r.unreleased == 0 -> "Up to date"
        else -> "Unknown"
    }
}
