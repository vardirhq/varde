package no.vardir.varde.products

import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.CancellationException
import no.vardir.varde.github.CachedResponse
import no.vardir.varde.github.GitHubApi
import no.vardir.varde.ui.StatusBadge
import no.vardir.varde.ui.StatusLabel
import no.vardir.varde.ui.StatusTone
import no.vardir.varde.ui.Tag

/** Loads an issue and the pull requests that mention it. Timeline failures leave [IssueSnapshot.pulls] empty. */
internal suspend fun loadIssue(github: GitHubApi, ref: IssueRef): Pair<IssueSnapshot, CachedResponse> {
    val response = github.load(ref.apiPath)
    val issue = parseIssueSnapshot(ref, response.body) ?: error("${ref.fullName}#${ref.number} is not an issue.")
    val pulls = try { parseLinkedPulls(github.load(ref.apiPath + "/timeline?per_page=100").body) }
        catch (e: CancellationException) { throw e } catch (e: Exception) { emptyList() }
    return issue.copy(pulls = pulls) to response
}

internal fun issueStatus(issue: IssueSnapshot): StatusLabel = when {
    issue.state == "open" -> StatusLabel(StatusTone.Pending, "Issue open")
    issue.stateReason == "not_planned" -> StatusLabel(StatusTone.Neutral, "Closed as not planned")
    else -> StatusLabel(StatusTone.Success, "Issue closed")
}

/**
 * The issue behind a mission, shown in its expanded card: state, labels, assignees, linked pull requests, and what differs
 * from the mission. When the two agree, [onInSync] records the issue as read, so a later edit on GitHub is noticed.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun MissionIssuePanel(github: GitHubApi, item: WorkItem, ref: IssueRef, onInSync: (String) -> Unit,
        onUpdate: () -> Unit, onCopy: (IssueSnapshot) -> Unit) {
    val uri = LocalUriHandler.current
    var issue by remember(ref) { mutableStateOf<IssueSnapshot?>(null) }
    var cachedAt by remember(ref) { mutableStateOf<Long?>(null) }
    var error by remember(ref) { mutableStateOf<String?>(null) }
    LaunchedEffect(ref, item.issueSynced) {
        error = null
        try {
            val (loaded, response) = loadIssue(github, ref)
            issue = loaded
            cachedAt = response.savedAt.takeIf { response.cached }
            if (!response.cached && issueDifferences(item, loaded).isEmpty() && item.issueSynced != loaded.synced) onInSync(loaded.synced)
        } catch (e: CancellationException) { throw e } catch (e: Exception) { error = e.message ?: "Could not load the issue." }
    }
    Text("GitHub issue", style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.primary)
    TextButton(onClick = { runCatching { uri.openUri(ref.url) } }, contentPadding = PaddingValues(0.dp)) { Text("${ref.fullName}#${ref.number}") }
    error?.let { Text(it, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall) }
    val current = issue ?: run {
        if (error == null) Text("Loading the issue…", style = MaterialTheme.typography.bodySmall)
        return
    }
    FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
        StatusBadge(issueStatus(current))
        current.assignees.forEach { Tag("@$it") }
        current.labels.forEach { Tag(it) }
    }
    cachedAt?.let { Text("Saved copy from ${java.time.Instant.ofEpochMilli(it).toString().take(16).replace('T', ' ')} UTC.",
        style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant) }
    current.pulls.takeLast(5).forEach { pull ->
        val state = if (pull.merged) "merged" else pull.state
        TextButton(onClick = { runCatching { uri.openUri(pull.url) } }, contentPadding = PaddingValues(0.dp)) {
            Text("PR ${if (pull.repository == ref.fullName) "" else pull.repository}#${pull.number} ($state): ${pull.title}",
                style = MaterialTheme.typography.bodySmall)
        }
    }
    val differences = issueDifferences(item, current)
    if (differences.isEmpty()) {
        Text("The issue matches this mission.", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        return
    }
    Text(if (differences == listOf("Sections")) "The issue doesn't use the mission's sections yet."
        else "Differs from the issue: ${differences.joinToString(", ")}.", style = MaterialTheme.typography.bodySmall)
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        OutlinedButton(onClick = onUpdate, enabled = cachedAt == null) { Text("Update issue…") }
        TextButton(onClick = { onCopy(current) }) { Text("Copy from issue…") }
    }
}

/** Replaces the mission's fields with the issue's, after saying what will change. Local only. */
@Composable
internal fun CopyFromIssueDialog(item: WorkItem, issue: IssueSnapshot, onCancel: () -> Unit, onConfirm: (WorkItem) -> Unit) {
    val differences = issueDifferences(item, issue)
    AlertDialog(onDismissRequest = onCancel, title = { Text("Copy from issue #${issue.ref.number}?") },
        text = { Text("Replaces this mission's ${differences.joinToString(", ") { if (it == "Sections") "objective" else it.lowercase() }} " +
            "with the issue's text. " +
            "The issue isn't changed. Fields the issue has no section for are kept.") },
        confirmButton = { TextButton(onClick = { onConfirm(item.adoptIssue(issue, onlyBlank = false)) }) { Text("Copy") } },
        dismissButton = { TextButton(onClick = onCancel) { Text("Cancel") } })
}
