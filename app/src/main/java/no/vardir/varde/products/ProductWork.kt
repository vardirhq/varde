package no.vardir.varde.products

import android.content.Intent
import androidx.compose.foundation.layout.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import java.time.Instant
import no.vardir.varde.builds.InstalledBuilds
import java.util.UUID
import no.vardir.varde.delegation.DelegationTracker
import no.vardir.varde.delegation.label
import no.vardir.varde.github.GitHubApi
import no.vardir.varde.github.Repo
import no.vardir.varde.repository.title
import no.vardir.varde.ui.SectionHeader
import no.vardir.varde.ui.StatusBadge
import no.vardir.varde.ui.StatusLabel
import no.vardir.varde.ui.Tag
import no.vardir.varde.ui.VardeCard
import no.vardir.varde.ui.VardeTheme
import no.vardir.varde.github.validWorkLink

/** A request to hand a mission (or the whole product, when [mission] is null) to an agent. */
internal data class HandoverStart(val mission: WorkItem? = null, val followUp: String = "")

/** Missions, decisions, ideas and milestones of a product. Everything here is local until an action says otherwise. */
@Composable
internal fun ProductWork(
    portfolio: PortfolioStore, github: GitHubApi, delegations: DelegationTracker, product: Product, repos: List<Repo>,
    focusItem: String?, onDelegate: (HandoverStart) -> Unit,
) {
    var editing by remember { mutableStateOf<WorkItem?>(null) }
    var dialog by remember { mutableStateOf<WorkDialog?>(null) }
    var uncertainIssues by remember { mutableStateOf<Set<String>>(emptySet()) }
    val context = LocalContext.current
    fun update(item: WorkItem): Boolean {
        val items = if (product.work.any { it.id == item.id }) product.work.map { if (it.id == item.id) item else it }
            else product.work + item
        return portfolio.save(product.copy(work = items))
    }
    fun now() = Instant.now().toString()
    editing?.let { item -> WorkEditor(item, repos, onCancel = { editing = null }, onSave = {
        // A different link is a different issue: forget what Varde last read of the old one.
        if (update(if (it.url != item.url) it.copy(issueSynced = "") else it)) editing = null
    }) }
    when (val d = dialog) {
        null -> {}
        is WorkDialog.Delete -> AlertDialog(onDismissRequest = { dialog = null }, title = { Text("Delete ${d.item.kind.lowercase()}?") },
            text = { Text(d.item.title + "\n\nIts history is deleted too. Tracked delegations and GitHub are unchanged.") },
            confirmButton = { TextButton(onClick = {
                portfolio.save(product.copy(work = product.work.filterNot { it.id == d.item.id })); dialog = null
            }) { Text("Delete") } },
            dismissButton = { TextButton(onClick = { dialog = null }) { Text("Cancel") } })
        is WorkDialog.Issue -> ProductIssueDialog(github, d.item, repos, onClose = { dialog = null },
            onUncertain = { uncertainIssues = uncertainIssues + d.item.id }, onCreated = { url, synced ->
                update(d.item.copy(url = url, issueSynced = synced).withNote(NoteKind.Note, "Opened issue $url.", now()))
            })
        is WorkDialog.Link -> LinkIssueDialog(github, d.item, repos, onCancel = { dialog = null }) { if (update(it)) dialog = null }
        is WorkDialog.UpdateIssue -> UpdateIssueDialog(github, d.item, d.ref, onClose = { dialog = null },
            onUncertain = { uncertainIssues = uncertainIssues + d.item.id }) { synced ->
            update(d.item.copy(issueSynced = synced).withNote(NoteKind.Note, "Updated issue #${d.ref.number} from this mission.", now()))
        }
        is WorkDialog.Copy -> CopyFromIssueDialog(d.item, d.issue, onCancel = { dialog = null }) {
            if (update(it.withNote(NoteKind.Note, "Copied the text of issue #${d.issue.ref.number} into this mission.", now()))) dialog = null
        }
        is WorkDialog.Note -> NoteDialog(d.validation, d.item.repoId?.let { InstalledBuilds.find(context, it) },
            github, repos.firstOrNull { it.id == d.item.repoId }, d.item.delegationIds.mapNotNull(delegations::find).filter { it.outcome == "merged" },
            onCancel = { dialog = null }) { kind, text, evidence ->
            if (update(d.item.withNote(kind, text, now(), evidence))) dialog = null
        }
        is WorkDialog.Decide -> DecisionDialog(d.item, onCancel = { dialog = null }) { option, rationale ->
            if (update(d.item.decide(option, rationale, now()))) dialog = null
        }
    }
    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        SectionHeader("Missions & decisions")
        portfolio.error?.let { Text(it, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall) }
        Text("Kept on this phone with the portfolio. Status comes from tracked delegations and the validation you record.",
            style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlinedButton(onClick = { editing = WorkItem(UUID.randomUUID().toString(), "", createdAt = now()) },
                modifier = Modifier.weight(1f)) { Text("Add work") }
            OutlinedButton(onClick = { editing = WorkItem(UUID.randomUUID().toString(), "", kind = "Decision", createdAt = now()) },
                modifier = Modifier.weight(1f)) { Text("Add decision") }
        }
        if (repos.isNotEmpty()) TextButton(onClick = { dialog = WorkDialog.Link(WorkItem(UUID.randomUUID().toString(), "", createdAt = now())) }) {
            Text("Add work from a GitHub issue…")
        }
        if (product.work.isEmpty()) Text("Nothing added yet.", style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant)
        product.work.forEachIndexed { index, item ->
            val repo = repos.firstOrNull { it.id == item.repoId }
            WorkCard(item, repo, github, delegations, expandedInitially = item.id == focusItem,
                issueUncertain = item.id in uncertainIssues, canCreateIssue = repos.isNotEmpty(),
                actions = WorkActions(
                    toggleDone = { update(item.copy(done = !item.done)) },
                    move = { delta ->
                        val target = index + delta
                        if (target in product.work.indices) portfolio.save(product.copy(work = product.work.toMutableList()
                            .also { java.util.Collections.swap(it, index, target) }))
                    },
                    edit = { editing = item },
                    delete = { dialog = WorkDialog.Delete(item) },
                    createIssue = { dialog = WorkDialog.Issue(item) },
                    linkIssue = { dialog = WorkDialog.Link(item) },
                    updateIssue = { ref -> dialog = WorkDialog.UpdateIssue(item, ref) },
                    copyFromIssue = { issue -> dialog = WorkDialog.Copy(item, issue) },
                    issueRead = { synced -> update(item.copy(issueSynced = synced)) },
                    note = { validation -> dialog = WorkDialog.Note(item, validation) },
                    decide = { dialog = WorkDialog.Decide(item) },
                    reopen = { update(item.reopenDecision(now())) },
                    delegate = { followUp -> onDelegate(HandoverStart(item, followUp)) },
                    share = {
                        val record = workRecord(product, item, repo?.let { "${it.owner}/${it.name}" }, delegations::find)
                        context.startActivity(Intent.createChooser(Intent(Intent.ACTION_SEND).setType("text/plain")
                            .putExtra(Intent.EXTRA_TEXT, record), "Share ${item.kind.lowercase()}"))
                    },
                ))
        }
    }
}

private sealed interface WorkDialog {
    data class Delete(val item: WorkItem) : WorkDialog
    data class Issue(val item: WorkItem) : WorkDialog
    data class Link(val item: WorkItem) : WorkDialog
    data class UpdateIssue(val item: WorkItem, val ref: IssueRef) : WorkDialog
    data class Copy(val item: WorkItem, val issue: IssueSnapshot) : WorkDialog
    data class Note(val item: WorkItem, val validation: Boolean) : WorkDialog
    data class Decide(val item: WorkItem) : WorkDialog
}

internal class WorkActions(
    val toggleDone: () -> Unit, val move: (Int) -> Unit, val edit: () -> Unit, val delete: () -> Unit, val createIssue: () -> Unit,
    val note: (validation: Boolean) -> Unit, val decide: () -> Unit, val reopen: () -> Unit, val delegate: (String) -> Unit,
    val share: () -> Unit, val linkIssue: () -> Unit, val updateIssue: (IssueRef) -> Unit, val copyFromIssue: (IssueSnapshot) -> Unit,
    val issueRead: (String) -> Unit,
)

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun WorkCard(
    item: WorkItem, repo: Repo?, github: GitHubApi, delegations: DelegationTracker, expandedInitially: Boolean, issueUncertain: Boolean,
    canCreateIssue: Boolean, actions: WorkActions,
) {
    var expanded by remember(item.id) { mutableStateOf(expandedInitially) }
    val uriHandler = LocalUriHandler.current
    val structured = item.kind == "Task" || item.kind == "Decision"
    val status = if (structured) missionStatus(item, delegations::find, delegations.statuses) else null
    VardeCard(contentPadding = PaddingValues(12.dp), onClick = { expanded = !expanded }) {
        Row(Modifier.fillMaxWidth()) {
            if (item.kind != "Decision") Checkbox(item.done, { actions.toggleDone() })
            Column(Modifier.weight(1f).padding(top = 8.dp, start = if (item.kind == "Decision") 4.dp else 0.dp),
                verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text(item.title, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Tag(item.kind)
                    repo?.let { Tag(it.name) }
                    status?.let { StatusBadge(StatusLabel(it.tone, it.label)) }
                }
                status?.detail?.takeIf { it.isNotBlank() && item.kind == "Task" }?.let {
                    Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
        }
        if (!expanded) return@VardeCard
        WorkFields(item)
        if (issueUncertain) Text("Check GitHub, then reopen this product before retrying.",
            color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall)
        val issue = issueRef(item.url)?.takeIf { item.kind != "Decision" }
        if (issue != null) MissionIssuePanel(github, item, issue, onInSync = actions.issueRead, onUpdate = { actions.updateIssue(issue) },
            onCopy = actions.copyFromIssue)
        else if (item.url.isNotBlank() && validWorkLink(item.url)) TextButton(onClick = { runCatching { uriHandler.openUri(item.url.trim()) } }) {
            Text("Open linked GitHub item")
        }
        WorkHistory(item.log)
        WorkActionRow(item, status, issueUncertain, canCreateIssue, actions)
    }
}

/** The action that moves the item forward as a button, a note beside it, everything else in a menu with Delete last. */
@Composable
private fun WorkActionRow(item: WorkItem, status: MissionStatus?, issueUncertain: Boolean, canCreateIssue: Boolean, actions: WorkActions) {
    val all = workActions(item, status)
    val primary = all.first().takeIf { it != WorkAction.AddNote }
    var menu by remember { mutableStateOf(false) }
    fun run(action: WorkAction) = when (action) {
        WorkAction.Decide -> actions.decide()
        WorkAction.Reopen -> actions.reopen()
        WorkAction.Delegate, WorkAction.FollowUp -> actions.delegate("")
        WorkAction.DelegateFix -> item.lastValidation()?.let { actions.delegate(correctiveFollowUp(it)) } ?: actions.delegate("")
        WorkAction.RecordValidation -> actions.note(true)
        WorkAction.AddNote -> actions.note(false)
    }
    Row(Modifier.fillMaxWidth().padding(top = 4.dp), verticalAlignment = Alignment.CenterVertically) {
        primary?.let { action ->
            FilledTonalButton(onClick = { run(action) }, enabled = action != WorkAction.Decide || decisionOptions(item).isNotEmpty()) {
                Text(action.label)
            }
        }
        TextButton(onClick = { actions.note(false) }) { Text(WorkAction.AddNote.label) }
        Spacer(Modifier.weight(1f))
        Box {
            IconButton(onClick = { menu = true }) { Icon(Icons.Default.MoreVert, contentDescription = "More actions for ${item.title}") }
            DropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
                val more = all.filter { it != primary && it != WorkAction.AddNote }.map { it.label to { run(it) } } +
                    (if (item.url.isBlank() && canCreateIssue && item.kind != "Decision" && !issueUncertain)
                        listOf("Create GitHub issue…" to actions.createIssue, "Link an existing issue…" to actions.linkIssue) else emptyList()) +
                    listOf("Share" to actions.share, "Edit" to actions.edit, "Move up" to { actions.move(-1) }, "Move down" to { actions.move(1) })
                more.forEach { (label, onClick) -> DropdownMenuItem(text = { Text(label) }, onClick = { menu = false; onClick() }) }
                HorizontalDivider()
                DropdownMenuItem(text = { Text("Delete…", color = MaterialTheme.colorScheme.error) }, onClick = { menu = false; actions.delete() })
            }
        }
    }
}

@Composable
private fun WorkFields(item: WorkItem) {
    val fields = listOf(
        (if (item.kind == "Decision") "Question" else if (item.kind == "Task") "Objective" else "Details") to item.details,
        "Acceptance criteria" to item.acceptance, "Constraints" to item.constraints, "Open questions" to item.questions,
        "Options" to item.options, "Decision" to item.decision,
    ).filter { it.second.isNotBlank() }
    fields.forEach { (label, value) ->
        Text(label, style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.primary)
        Text(value.trim(), style = MaterialTheme.typography.bodyMedium)
    }
}

@Composable
private fun WorkHistory(log: List<WorkNote>) {
    if (log.isEmpty()) return
    var all by remember { mutableStateOf(false) }
    Text("History", style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.primary)
    val shown = if (all) log.asReversed() else log.asReversed().take(3)
    shown.forEach { note ->
        Text("${note.at.take(10)} · ${note.kind.label}", style = MaterialTheme.typography.labelMedium,
            color = if (note.kind == NoteKind.Failed) VardeTheme.colors.danger else MaterialTheme.colorScheme.onSurfaceVariant)
        note.evidence?.let { proof ->
            Text("Tested ${proof.tested.take(12)} · ${proof.covered.size} merges confirmed", style = MaterialTheme.typography.labelMedium)
        }
        Text(note.text, style = MaterialTheme.typography.bodySmall)
    }
    if (log.size > 3) TextButton(onClick = { all = !all }) { Text(if (all) "Show less" else "Show all ${log.size}") }
}
