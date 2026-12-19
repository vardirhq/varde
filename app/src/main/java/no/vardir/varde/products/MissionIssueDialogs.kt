package no.vardir.varde.products

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import org.json.JSONObject
import no.vardir.varde.delegation.MaxGitHubBody
import no.vardir.varde.github.GitHubApi
import no.vardir.varde.github.Repo
import no.vardir.varde.github.WriteOutcomeUnknown

/**
 * Links a mission to an existing issue, named by URL, `owner/name#12` or a number in the chosen repository. Linking is
 * local; fields the mission doesn't have yet are filled from the issue, and the rest stay as they are.
 */
@Composable
internal fun LinkIssueDialog(github: GitHubApi, item: WorkItem, repos: List<Repo>, onCancel: () -> Unit, onLinked: (WorkItem) -> Unit) {
    val scope = rememberCoroutineScope()
    var repoId by remember { mutableStateOf(item.repoId ?: repos.firstOrNull()?.id) }
    var input by remember { mutableStateOf("") }
    var menu by remember { mutableStateOf(false) }
    var busy by remember { mutableStateOf(false) }
    var found by remember { mutableStateOf<IssueSnapshot?>(null) }
    var error by remember { mutableStateOf<String?>(null) }
    val repo = repos.firstOrNull { it.id == repoId }
    val ref = parseIssueInput(input, repo?.let { "${it.owner}/${it.name}" })
    val isNew = item.title.isBlank()
    AlertDialog(onDismissRequest = { if (!busy) onCancel() }, title = { Text(if (isNew) "Add work from an issue" else "Link an issue") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                val issue = found
                if (issue == null) {
                    if (repos.isNotEmpty()) Box {
                        OutlinedButton(onClick = { menu = true }) { Text(repo?.let { "${it.owner}/${it.name} ▾" } ?: "Repository ▾") }
                        DropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
                            repos.forEach { r -> DropdownMenuItem(text = { Text("${r.owner}/${r.name}") }, onClick = { repoId = r.id; menu = false }) }
                        }
                    }
                    OutlinedTextField(input, { input = it; error = null }, label = { Text("Issue number or URL") }, singleLine = true,
                        isError = input.isNotBlank() && ref == null,
                        supportingText = { Text("#12 in the repository above, owner/name#12, or a github.com issue link.") })
                } else {
                    Text("${issue.ref.fullName}#${issue.ref.number}", style = MaterialTheme.typography.labelLarge)
                    Text(issue.title, style = MaterialTheme.typography.titleSmall)
                    Text(issueStatus(issue).label, style = MaterialTheme.typography.bodySmall)
                    Text(if (isNew) "Creates a mission with the issue's title and sections. GitHub isn't changed."
                        else "Fields this mission doesn't have yet are filled from the issue; the rest stay as they are. GitHub isn't changed.",
                        style = MaterialTheme.typography.bodySmall)
                }
                error?.let { Text(it, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall) }
            }
        },
        confirmButton = {
            val issue = found
            if (issue == null) TextButton(enabled = ref != null && !busy, onClick = {
                val target = ref ?: return@TextButton
                busy = true
                scope.launch {
                    try { found = loadIssue(github, target).first }
                    catch (e: CancellationException) { throw e } catch (e: Exception) { error = e.message ?: "Could not load the issue." }
                    finally { busy = false }
                }
            }) { Text(if (busy) "Finding…" else "Find") }
            else TextButton(onClick = {
                val matched = repos.firstOrNull { it.owner.equals(issue.ref.owner, true) && it.name.equals(issue.ref.name, true) }
                val linked = item.adoptIssue(issue, onlyBlank = true).let { if (it.repoId == null) it.copy(repoId = matched?.id) else it }
                onLinked(linked.withNote(NoteKind.Note, "Linked to issue ${issue.ref.fullName}#${issue.ref.number}.", java.time.Instant.now().toString()))
            }) { Text(if (isNew) "Add" else "Link") }
        },
        dismissButton = { TextButton(enabled = !busy, onClick = { if (found != null) found = null else onCancel() }) {
            Text(if (found != null) "Back" else "Cancel") } })
}

/**
 * Writes the mission's title and sections to its issue, keeping the rest of the issue body. It reads the issue from
 * GitHub first: when it changed since Varde last read or wrote it, the current text is shown before anything is replaced.
 */
@Composable
internal fun UpdateIssueDialog(github: GitHubApi, item: WorkItem, ref: IssueRef, onClose: () -> Unit, onUncertain: () -> Unit,
        onUpdated: (String) -> Unit) {
    val scope = rememberCoroutineScope()
    var fresh by remember { mutableStateOf<IssueSnapshot?>(null) }
    var busy by remember { mutableStateOf(false) }
    var unknown by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    LaunchedEffect(ref) {
        try {
            val response = github.load(ref.apiPath)
            check(!response.cached) { "GitHub couldn't be reached to read the issue first. Try again when you're online." }
            fresh = parseIssueSnapshot(ref, response.body) ?: error("${ref.fullName}#${ref.number} is not an issue.")
        } catch (e: CancellationException) { throw e } catch (e: Exception) { error = e.message ?: "Could not load the issue." }
    }
    val current = fresh
    val body = current?.let { updatedIssueBody(it.body, item) }.orEmpty()
    val changed = current != null && changedOnGitHub(item, current)
    AlertDialog(onDismissRequest = { if (!busy) onClose() }, title = { Text("Update issue #${ref.number}?") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                if (current == null && error == null) Text("Reading the issue from GitHub…")
                if (current != null) {
                    if (changed) {
                        Text("The issue changed on GitHub since Varde last read or wrote it" +
                            (if (item.issueSynced.isBlank()) " (or Varde never has)" else "") + ". Its current text:",
                            color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall)
                        Text(current.title, style = MaterialTheme.typography.titleSmall)
                        Text(current.body.ifBlank { "(no description)" }, style = MaterialTheme.typography.bodySmall)
                        Text("Consider Copy from issue instead, to keep those edits.", style = MaterialTheme.typography.bodySmall)
                        HorizontalDivider()
                    }
                    Text("Writes to ${ref.fullName}#${ref.number}, visible to anyone who can see the repository's issues. " +
                        "Other text in the issue is kept; ticked criteria stay ticked.", style = MaterialTheme.typography.bodySmall)
                    Text(item.title, style = MaterialTheme.typography.titleSmall)
                    Text(body.ifBlank { "(no description)" }, style = MaterialTheme.typography.bodySmall)
                    if (body.length > MaxGitHubBody) Text("The description is ${body.length} characters; GitHub allows about $MaxGitHubBody.",
                        color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall)
                }
                error?.let { Text(it, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall) }
            }
        },
        confirmButton = {
            TextButton(enabled = current != null && !busy && !unknown && body.length <= MaxGitHubBody && item.title.isNotBlank(), onClick = {
                busy = true; error = null
                scope.launch {
                    try {
                        val title = item.title.trim()
                        val response = github.send("PATCH", ref.apiPath, "Updating the issue", JSONObject().put("title", title).put("body", body))
                        onUpdated(parseIssueSnapshot(ref, response)?.synced ?: issueSyncKey(title, body))
                        onClose()
                    } catch (e: CancellationException) { throw e }
                    catch (e: WriteOutcomeUnknown) { unknown = true; onUncertain(); error = e.message }
                    catch (e: Exception) { error = e.message ?: "Could not update the issue." }
                    finally { busy = false }
                }
            }) { Text(if (busy) "Updating…" else if (changed) "Replace on GitHub" else "Update") }
        },
        dismissButton = { TextButton(enabled = !busy, onClick = onClose) { Text("Close") } })
}
