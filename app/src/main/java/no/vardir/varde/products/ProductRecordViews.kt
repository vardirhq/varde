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
import no.vardir.varde.ui.NavRow
import no.vardir.varde.ui.StatusBadge
import no.vardir.varde.ui.StatusLabel
import no.vardir.varde.ui.StatusTone
import no.vardir.varde.ui.Tag
import no.vardir.varde.ui.VardeCard

/** Last activity (GitHub) and the state of decisions and validation (your records). */
@Composable
internal fun ProductRecordCard(product: Product, repos: List<Repo>, delegations: DelegationTracker, onOpenWork: (String) -> Unit) {
    val record = productRecord(product, delegations::find, delegations.statuses)
    val now = remember { Instant.now() }
    val last = lastPush(repos)
    val quiet = quietDays(product, repos, now)
    VardeCard {
        Text("Project record", Modifier.semantics { heading() }, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
        Fact(FactSource.GitHub, when {
            repos.isEmpty() -> "No repositories linked."
            last == null -> "Last push unknown."
            quiet != null -> "No pushes for $quiet days."
            else -> "Last push " + (relativeAge(last.toString(), now)?.let { if (it == "now") "just now" else "$it ago" } ?: "unknown") + "."
        }, if (quiet != null) StatusTone.Pending else null)
        Fact(FactSource.Records, listOfNotNull(
            "${record.missionsInFlight} delegated mission${if (record.missionsInFlight == 1) "" else "s"} in flight",
            "${record.toValidate.size} to validate",
            record.failedValidation.size.takeIf { it > 0 }?.let { "$it failed validation" },
            "${record.openDecisions.size} open decision${if (record.openDecisions.size == 1) "" else "s"}",
        ).joinToString(" · ") + ".", if (record.failedValidation.isNotEmpty()) StatusTone.Failure else null)
        (record.failedValidation + record.toValidate + record.openDecisions).take(4).forEach { item ->
            NavRow(item.title, item.kind) { onOpenWork(item.id) }
        }
        if (record.recentDecisions.isNotEmpty()) {
            Text("Recent decisions", style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.primary)
            record.recentDecisions.forEach { (item, note) ->
                NavRow(item.title, "${note.at.take(10)} · ${item.decision}") { onOpenWork(item.id) }
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun Fact(source: FactSource, text: String, tone: StatusTone?) {
    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Tag(source.label)
        if (tone != null) StatusBadge(StatusLabel(tone, if (tone == StatusTone.Failure) "Attention" else "Note"))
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
        Text("Release requirements", Modifier.weight(1f).semantics { heading() }, style = MaterialTheme.typography.titleMedium,
            fontWeight = FontWeight.SemiBold)
        TextButton(onClick = { choosing = true }, enabled = editable) { Text("Choose…") }
    }
    Text(releaseVerdict(results), style = MaterialTheme.typography.bodyMedium)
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
