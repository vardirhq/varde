package no.vardir.varde.products

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import no.vardir.varde.delegation.label
import no.vardir.varde.github.Repo
import no.vardir.varde.github.GitHubApi
import no.vardir.varde.github.Unauthorized
import no.vardir.varde.delegation.Delegation
import no.vardir.varde.builds.InstalledBuild
import no.vardir.varde.builds.describeBuild
import no.vardir.varde.repository.title
import no.vardir.varde.github.validWorkLink

/** Adds or edits a work item. Mission and decision fields appear for the kinds that use them. */
@Composable
internal fun WorkEditor(item: WorkItem, repos: List<Repo>, onCancel: () -> Unit, onSave: (WorkItem) -> Unit) {
    var draft by remember { mutableStateOf(item) }
    var kindMenu by remember { mutableStateOf(false) }
    var repoMenu by remember { mutableStateOf(false) }
    val isNew = item.title.isBlank()
    AlertDialog(onDismissRequest = onCancel, title = { Text(if (isNew) "Add ${item.kind.lowercase()}" else "Edit ${item.kind.lowercase()}") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(draft.title, { draft = draft.copy(title = it) }, label = { Text("Title") }, singleLine = true)
                Box {
                    OutlinedButton(onClick = { kindMenu = true }) { Text("${draft.kind} ▾") }
                    DropdownMenu(expanded = kindMenu, onDismissRequest = { kindMenu = false }) {
                        WorkKinds.forEach { value -> DropdownMenuItem(text = { Text(value) },
                                onClick = { draft = draft.copy(kind = value); kindMenu = false }) }
                    }
                }
                val isTask = draft.kind == "Task"
                val isDecision = draft.kind == "Decision"
                OutlinedTextField(draft.details, { draft = draft.copy(details = it) }, minLines = 2,
                    label = { Text(if (isTask) "Objective and rationale" else if (isDecision) "Question and context" else "Details") })
                if (isTask) {
                    if (repos.isNotEmpty()) Box {
                        val current = repos.firstOrNull { it.id == draft.repoId }
                        OutlinedButton(onClick = { repoMenu = true }) { Text("Repository: ${current?.name ?: "not set"} ▾") }
                        DropdownMenu(expanded = repoMenu, onDismissRequest = { repoMenu = false }) {
                            DropdownMenuItem(text = { Text("Not set") }, onClick = { draft = draft.copy(repoId = null); repoMenu = false })
                            repos.forEach { r -> DropdownMenuItem(text = { Text("${r.owner}/${r.name}") },
                                onClick = { draft = draft.copy(repoId = r.id); repoMenu = false }) }
                        }
                    }
                    OutlinedTextField(draft.acceptance, { draft = draft.copy(acceptance = it) }, minLines = 2,
                        label = { Text("Acceptance criteria") }, supportingText = { Text("How you'll know it's done; one per line.") })
                    OutlinedTextField(draft.constraints, { draft = draft.copy(constraints = it) }, label = { Text("Constraints") })
                    OutlinedTextField(draft.questions, { draft = draft.copy(questions = it) }, label = { Text("Open questions") })
                }
                if (isDecision) OutlinedTextField(draft.options, { draft = draft.copy(options = it) }, minLines = 2,
                    label = { Text("Options") }, supportingText = { Text("One per line, with trade-offs if you know them.") })
                if (!isDecision) OutlinedTextField(draft.url, { draft = draft.copy(url = it) }, label = { Text("GitHub issue or PR URL (optional)") },
                    isError = !validWorkLink(draft.url), supportingText = { if (!validWorkLink(draft.url)) Text("Use a GitHub issue or pull request URL.") })
            }
        },
        confirmButton = { TextButton(enabled = draft.title.isNotBlank() && validWorkLink(draft.url),
            onClick = { onSave(draft.copy(title = draft.title.trim().take(200), url = draft.url.trim())) }) { Text("Save") } },
        dismissButton = { TextButton(onClick = onCancel) { Text("Cancel") } })
}

/** Records a note, or a validation result with its observations. */
@Composable
internal fun NoteDialog(
    validation: Boolean, build: InstalledBuild?, github: GitHubApi, repo: Repo?, merges: List<Delegation>,
    onCancel: () -> Unit, onSave: (NoteKind, String, TestEvidence?) -> Unit,
) {
    var kind by remember { mutableStateOf(if (validation) NoteKind.Passed else NoteKind.Note) }
    var text by remember { mutableStateOf("") }
    var sha by remember { mutableStateOf("") }
    var installed by remember { mutableStateOf(false) }
    val check = if (validation && repo != null && FullCommit.matches(sha)) key(repo.id, sha, merges) {
        produceState<CommitCheck?>(null) {
            try { value = verifyCommit(repo, sha, merges, github::load) }
            catch (_: Unauthorized) { /* SessionGitHub signs out. */ }
        }.value
    } else null
    val checking = validation && repo != null && FullCommit.matches(sha) && check == null
    val observations = if (installed && build != null) "$text\n${describeBuild(build)}" else text
    AlertDialog(onDismissRequest = onCancel, title = { Text(if (validation) "Record validation" else "Add note") },
        text = {
            NoteFields(validation, build, repo, installed, sha, checking, check, kind, text,
                onInstalled = { installed = it; sha = if (it) build?.sha.orEmpty().lowercase() else "" },
                onSha = { sha = it.trim().lowercase().take(41) }, onKind = { kind = it }, onText = { text = it.take(MaxNoteLength) })
        },
        confirmButton = {
            TextButton(enabled = !checking && text.isNotBlank() && (sha.isEmpty() || FullCommit.matches(sha)),
                onClick = { onSave(kind, observations, check?.evidence) }) { Text("Save") }
        },
        dismissButton = { TextButton(onClick = onCancel) { Text("Cancel") } })
}

@Composable
internal fun NoteFields(
    validation: Boolean, build: InstalledBuild?, repo: Repo?, installed: Boolean, sha: String, checking: Boolean,
    check: CommitCheck?, kind: NoteKind, text: String, onInstalled: (Boolean) -> Unit, onSha: (String) -> Unit,
    onKind: (NoteKind) -> Unit, onText: (String) -> Unit,
) {
    Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        if (validation) {
            Text("Which revision did you test?", style = MaterialTheme.typography.titleSmall)
            if (build != null) {
                Text(describeBuild(build).removePrefix("Tested build: "), style = MaterialTheme.typography.bodySmall)
                OutlinedButton(onClick = {
                    onInstalled(!installed)
                }) { Text(if (installed) "Use a different build" else "I tested this build") }
            }
            if (repo != null && (!installed || build?.sha.isNullOrBlank())) {
                OutlinedTextField(sha, onSha, modifier = Modifier.fillMaxWidth(), singleLine = true,
                    label = { Text("Tested commit SHA (optional)") })
            }
            val message = when {
                checking -> "Checking commit history…"
                check != null -> check.message
                repo == null -> "Choose an included mission repository to verify a commit."
                sha.isNotBlank() -> "Enter the full 40-character commit SHA from the tested revision."
                else -> "You can save observations without a commit. Merged work will remain unverified."
            }
            Text(message, style = MaterialTheme.typography.bodySmall)
            Column(Modifier.selectableGroup()) {
                listOf(NoteKind.Passed, NoteKind.Failed).forEach { option ->
                    Row(Modifier.fillMaxWidth().heightIn(min = 48.dp).selectable(kind == option, role = Role.RadioButton) { onKind(option) },
                        verticalAlignment = Alignment.CenterVertically) {
                        RadioButton(kind == option, onClick = null)
                        Text(option.label, Modifier.padding(start = 8.dp))
                    }
                }
            }
        }
        OutlinedTextField(text, onText, modifier = Modifier.fillMaxWidth(), minLines = 3,
            label = { Text(if (validation) "Build, steps and observations" else "Note") })
    }
}

/** Chooses one of a decision's options and records why. */
@Composable
internal fun DecisionDialog(item: WorkItem, onCancel: () -> Unit, onDecide: (String, String) -> Unit) {
    val options = decisionOptions(item)
    var chosen by remember { mutableStateOf<String?>(null) }
    var rationale by remember { mutableStateOf("") }
    AlertDialog(onDismissRequest = onCancel, title = { Text(item.title) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                if (item.details.isNotBlank()) Text(item.details, style = MaterialTheme.typography.bodyMedium)
                Column(Modifier.selectableGroup()) {
                    options.forEach { option ->
                        Row(Modifier.fillMaxWidth().selectable(chosen == option, role = Role.RadioButton) { chosen = option }.padding(vertical = 4.dp),
                            verticalAlignment = Alignment.CenterVertically) {
                            RadioButton(chosen == option, onClick = null)
                            Text(option, Modifier.padding(start = 8.dp))
                        }
                    }
                }
                OutlinedTextField(rationale, { rationale = it.take(MaxNoteLength) }, minLines = 2, label = { Text("Rationale") },
                    supportingText = { Text("Kept in the history, so the reason survives.") })
            }
        },
        confirmButton = { TextButton(enabled = chosen != null, onClick = { chosen?.let { onDecide(it, rationale) } }) { Text("Record decision") } },
        dismissButton = { TextButton(onClick = onCancel) { Text("Cancel") } })
}
