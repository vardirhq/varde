package no.vardir.varde.products

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.selection.toggleable
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import java.time.Instant
import no.vardir.varde.delegation.DelegationTracker
import no.vardir.varde.github.Repo
import no.vardir.varde.inbox.relativeAge
import no.vardir.varde.ui.CollapsibleCard
import no.vardir.varde.ui.NavRow
import no.vardir.varde.ui.StatusLabel
import no.vardir.varde.ui.StatusTone
import no.vardir.varde.ui.Tag
import no.vardir.varde.ui.VardeCard

/** What in this product waits on you, most urgent first; the top of the product screen. */
@Composable
internal fun NeedsYouCard(product: Product, delegations: DelegationTracker, onOpenWork: (String) -> Unit) {
    val items = needsYou(product, delegations::find, delegations.statuses)
    VardeCard {
        Text("Needs you", Modifier.semantics { heading() }, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
        if (items.isEmpty()) Text("Nothing here waits on you. Missions show their status below.", style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant)
        items.forEach { (item, status) ->
            NavRow(item.title, status.detail.takeIf { item.kind == "Task" }.orEmpty(), StatusLabel(status.tone, status.label)) { onOpenWork(item.id) }
        }
    }
}

/** What's next, milestones and ideas in one card, with the whole-product handover. */
@Composable
internal fun ProductPlanCard(product: Product, onHandover: () -> Unit) {
    val parts = listOf("What's next" to product.next, "Milestones" to product.milestones, "Ideas" to product.ideas).filter { it.second.isNotBlank() }
    VardeCard {
        if (parts.isEmpty()) Text("No plan yet. Edit the product to add what's next.", style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant)
        parts.forEach { (title, value) ->
            Text(title, style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.primary)
            Text(value.trim(), style = MaterialTheme.typography.bodyMedium)
        }
        TextButton(onClick = onHandover, contentPadding = PaddingValues(0.dp)) { Text("Prepare agent handover…") }
    }
}

/** Last activity (GitHub) and the state of missions and decisions (your records), collapsed to the last push. */
@Composable
internal fun ProductRecordCard(product: Product, repos: List<Repo>, delegations: DelegationTracker, onOpenWork: (String) -> Unit) {
    val record = productRecord(product, delegations::find, delegations.statuses)
    val now = remember { Instant.now() }
    val last = lastPush(repos)
    val quiet = quietDays(product, repos, now)
    fun ago(at: String) = relativeAge(at, now)?.let { if (it == "now") "just now" else "$it ago" }
    val pushed = when {
        repos.isEmpty() -> "No repositories linked."
        last == null -> "Last push unknown."
        quiet != null -> "Quiet: no pushes for $quiet days."
        else -> "Last push " + (ago(last.toString()) ?: "unknown") + "."
    }
    CollapsibleCard("Project record", pushed, summaryTone = if (quiet != null) StatusTone.Pending else null) {
        Fact(FactSource.GitHub, pushed)
        Fact(FactSource.Records, recordLine(record))
        if (record.recentDecisions.isNotEmpty()) {
            Text("Recent decisions", style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.primary)
            record.recentDecisions.forEach { (item, note) ->
                NavRow(item.title, listOfNotNull(item.decision.ifBlank { null }, ago(note.at)).joinToString(" · ")) { onOpenWork(item.id) }
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun Fact(source: FactSource, text: String) {
    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Tag(source.label)
        Text(text, style = MaterialTheme.typography.bodyMedium)
    }
}

/** The product's release requirements, each with its state, evidence and where to fix it. */
@Composable
internal fun ReleaseRequirementsView(
    product: Product, results: List<RequirementResult>, editable: Boolean,
    onSave: (Set<ReleaseCheck>) -> Unit, onAction: (ReleaseAction) -> Unit,
) {
    var choosing by remember { mutableStateOf(false) }
    if (choosing) RequirementsDialog(product.releaseChecks ?: DefaultReleaseChecks, onCancel = { choosing = false }) { onSave(it); choosing = false }
    Row(Modifier.padding(top = 8.dp), verticalAlignment = Alignment.CenterVertically) {
        Text("Requirements", Modifier.weight(1f), style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.primary)
        TextButton(onClick = { choosing = true }, enabled = editable) { Text("Choose…") }
    }
    results.forEach { result ->
        val label = when (result.state) {
            RequirementState.Met -> StatusLabel(StatusTone.Success, "Met")
            RequirementState.Blocking -> StatusLabel(StatusTone.Failure, "Blocking")
            RequirementState.Unknown -> StatusLabel(StatusTone.Neutral, "Unknown")
        }
        val action = result.action
        NavRow(result.check.label, "${result.check.source.label}: ${result.detail}", label,
            onClick = if (action != null) ({ onAction(action) }) else null)
    }
}

@Composable
private fun RequirementsDialog(current: Set<ReleaseCheck>, onCancel: () -> Unit, onSave: (Set<ReleaseCheck>) -> Unit) {
    var chosen by remember { mutableStateOf(current) }
    AlertDialog(onDismissRequest = onCancel, title = { Text("Release requirements") }, text = {
        Column {
            Text("Choose what must hold before this product is released. Each is checked from GitHub or your records.",
                style = MaterialTheme.typography.bodySmall)
            ReleaseCheck.entries.forEach { check ->
                Row(Modifier.fillMaxWidth().toggleable(check in chosen, role = Role.Checkbox) {
                    chosen = if (it) chosen + check else chosen - check
                }.padding(vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                    Checkbox(check in chosen, onCheckedChange = null)
                    Column(Modifier.padding(start = 8.dp)) {
                        Text(check.label)
                        Text(check.source.label, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
            }
        }
    }, confirmButton = { TextButton(onClick = { onSave(chosen) }) { Text("Save") } },
        dismissButton = { TextButton(onClick = onCancel) { Text("Cancel") } })
}
