package no.vardir.varde.products

import org.json.JSONArray
import org.json.JSONObject
import no.vardir.varde.delegation.Delegation
import no.vardir.varde.delegation.DelegationStage
import no.vardir.varde.delegation.DelegationStatus
import no.vardir.varde.delegation.isTrackingId
import no.vardir.varde.delegation.label
import no.vardir.varde.inbox.section
import no.vardir.varde.repository.title
import no.vardir.varde.ui.StatusTone
import no.vardir.varde.ui.plural

/*
 * Missions and decisions are product work items (see WorkItem), kept locally with the portfolio. GitHub stays the source
 * of truth for code and pull requests; a mission links to the delegations made for it and records what happened in its
 * history, so work can be picked up again by another agent, a person, or on another device (through the portfolio backup).
 * Status is derived from evidence (delegation stages, recorded validation), never estimated.
 */

internal enum class NoteKind(val label: String) {
    Note("Note"),
    Passed("Validation passed"),
    Failed("Validation failed"),
    Decided("Decided"),
    Delegated("Delegated"),
}

/** One dated entry in a work item's history. [at] is an ISO-8601 instant. */
internal data class WorkNote(val at: String, val kind: NoteKind, val text: String, val evidence: TestEvidence? = null)

internal const val MaxNoteLength = 4000
internal const val MaxNotes = 200

internal fun encodeWorkItem(w: WorkItem): JSONObject = JSONObject().put("id", w.id).put("title", w.title)
    .put("kind", w.kind).put("details", w.details).put("url", w.url).put("done", w.done)
    .put("repoId", w.repoId ?: JSONObject.NULL).put("acceptance", w.acceptance).put("constraints", w.constraints)
    .put("questions", w.questions).put("delegations", JSONArray().apply { w.delegationIds.forEach { put(it) } })
    .put("options", w.options).put("decision", w.decision).put("createdAt", w.createdAt).put("issueSynced", w.issueSynced)
    .put("log", JSONArray().apply { w.log.forEach {
        put(JSONObject().put("at", it.at).put("kind", it.kind.name).put("text", it.text).put("evidence", it.evidence?.encode()))
    } })

/** Reads version 1–4 work items; fields added later default to empty. Unknown note kinds are rejected, not dropped. */
internal fun decodeWorkItem(o: JSONObject): WorkItem {
    val delegations = o.optJSONArray("delegations") ?: JSONArray()
    val log = o.optJSONArray("log") ?: JSONArray()
    return WorkItem(
        id = o.getString("id"), title = o.getString("title"), kind = o.optString("kind", "Task"),
        details = o.optString("details", ""), url = o.optString("url", ""), done = o.optBoolean("done", false),
        repoId = if (o.isNull("repoId")) null else o.optLong("repoId").takeIf { it > 0 },
        acceptance = o.optString("acceptance", ""), constraints = o.optString("constraints", ""), questions = o.optString("questions", ""),
        delegationIds = (0 until delegations.length()).map { delegations.getString(it) }.filter(::isTrackingId).distinct(),
        options = o.optString("options", ""), decision = o.optString("decision", ""), createdAt = o.optString("createdAt", ""),
        issueSynced = o.optString("issueSynced", ""),
        log = (0 until log.length()).map { i ->
            val n = log.getJSONObject(i)
            WorkNote(n.getString("at"), NoteKind.valueOf(n.getString("kind")), n.getString("text"),
                if (n.isNull("evidence")) null else decodeEvidence(n.getJSONObject("evidence")))
        },
    )
}

/** Appends a history entry, keeping the newest [MaxNotes]. Blank text is ignored. */
internal fun WorkItem.withNote(kind: NoteKind, text: String, at: String, evidence: TestEvidence? = null): WorkItem {
    val trimmed = text.trim().take(MaxNoteLength)
    if (trimmed.isBlank()) return this
    return copy(log = (log + WorkNote(at, kind, trimmed, evidence)).takeLast(MaxNotes))
}

/** Links a delegation to a mission and records it in the history. */
internal fun WorkItem.withDelegation(id: String, repository: String, at: String): WorkItem =
    if (id in delegationIds) this
    else copy(delegationIds = delegationIds + id).withNote(NoteKind.Delegated, "Handed over in $repository (tracking ID $id).", at)

/** A decision's options: one per non-blank line, with list markers removed. */
internal fun decisionOptions(item: WorkItem): List<String> =
    item.options.lines().map { it.trim().removePrefix("-").removePrefix("*").trim() }.filter { it.isNotBlank() }.distinct()

/** Records the chosen option and the rationale as history, and closes the decision. */
internal fun WorkItem.decide(option: String, rationale: String, at: String): WorkItem {
    require(kind == "Decision" && option.isNotBlank()) { "Not a decision" }
    val text = "Chose: ${option.trim()}" + if (rationale.isBlank()) "" else "\nRationale: ${rationale.trim()}"
    return copy(decision = option.trim(), done = true).withNote(NoteKind.Decided, text, at)
}

/** Reopens a decision; the earlier choice stays in the history. */
internal fun WorkItem.reopenDecision(at: String): WorkItem =
    copy(decision = "", done = false).withNote(NoteKind.Note, "Decision reopened.", at)

internal data class MissionStatus(val label: String, val tone: StatusTone, val detail: String)

/** The newest validation result recorded, if any. */
internal fun WorkItem.lastValidation(): WorkNote? = log.lastOrNull { it.kind == NoteKind.Passed || it.kind == NoteKind.Failed }

/**
 * Where a mission stands, from what is known: its linked delegations' GitHub stages and recorded validation. When a
 * delegation was merged after the last validation, the mission waits for validation.
 */
internal fun missionStatus(item: WorkItem, find: (String) -> Delegation?, statuses: Map<String, DelegationStatus>): MissionStatus {
    if (item.kind == "Decision") return if (item.done) MissionStatus("Decided", StatusTone.Success, item.decision)
        else MissionStatus("Decision needed", StatusTone.Pending, decisionOptions(item).size.let { if (it == 0) "No options listed yet." else "$it options." })
    if (item.done) return MissionStatus("Done", StatusTone.Neutral, "Marked done.")
    val linked = item.delegationIds.mapNotNull { id -> find(id)?.let { it to statuses[id] } }
    val stages = linked.mapNotNull { (d,
            s) -> s?.stage ?: if (d.outcome == "merged") DelegationStage.Merged else if (d.outcome == "closed") DelegationStage.Closed else null }
    val validation = item.lastValidation()
    val evidence = validationState(item, find, statuses)
    fun pull(stage: DelegationStage) = linked.firstOrNull { (d, s) -> (s?.stage ?: DelegationStage.Unknown) == stage || (stage == DelegationStage.Merged &&
            d.outcome == "merged") }
        ?.first?.pullNumber?.let { " (#$it)" }.orEmpty()
    return when {
        DelegationStage.ChecksFailing in stages -> MissionStatus("Checks failing", StatusTone.Failure,
                "Agent's pull request is failing checks${pull(DelegationStage.ChecksFailing)}.")
        DelegationStage.ReadyForReview in stages -> MissionStatus("Ready for review", StatusTone.Success,
                "Agent's pull request is ready for your review${pull(DelegationStage.ReadyForReview)}.")
        DelegationStage.InProgress in stages -> MissionStatus("In progress", StatusTone.Pending,
                "An agent is working on it${pull(DelegationStage.InProgress)}.")
        DelegationStage.Waiting in stages -> MissionStatus("Delegated", StatusTone.Pending, "Waiting for the agent's pull request.")
        evidence == ValidationState.Waiting -> MissionStatus("Validate", StatusTone.Pending,
            "Merged${pull(DelegationStage.Merged)}. Record a test after the latest merge.")
        evidence == ValidationState.Unknown && validation?.kind == NoteKind.Passed ->
            MissionStatus("Validate", StatusTone.Pending, "Check the tracked PR and record the commit you tested.")
        validation?.kind == NoteKind.Failed -> MissionStatus("Validation failed", StatusTone.Failure, validation.text.lineSequence().first())
        validation?.kind == NoteKind.Passed -> MissionStatus("Validated", StatusTone.Success, "Validation passed; mark it done when finished.")
        item.delegationIds.isNotEmpty() && linked.isEmpty() -> MissionStatus("Not tracked", StatusTone.Neutral, "Its delegations are no longer tracked.")
        linked.isNotEmpty() && stages.size < linked.size -> MissionStatus("Delegated", StatusTone.Neutral, "Not checked yet. Refresh the Inbox.")
        linked.isNotEmpty() -> MissionStatus("Closed unmerged", StatusTone.Neutral, "The agent's pull request was closed without merging.")
        else -> MissionStatus("Planned", StatusTone.Neutral, "Not delegated yet.")
    }
}

/** Something in the portfolio that waits for you: an open decision, or a mission to validate. */
internal data class LocalAttention(val productId: String, val product: String, val itemId: String, val title: String,
    val label: String, val tone: StatusTone, val reason: String)

/**
 * Across products: focused or high-priority products that went [quiet] (days since the last push), open decisions, and
 * missions waiting for validation or a fix. Only local, tracked and repository-list data is used.
 */
internal fun localAttention(
    products: List<Product>, find: (String) -> Delegation?, statuses: Map<String, DelegationStatus>, quiet: (Product) -> Long? = { null },
): List<LocalAttention> = products.filter { it.focused || it.priority == "High" }.mapNotNull { p ->
    // Only products you said matter; quiet low-priority ones are not news.
    quiet(p)?.let { days -> LocalAttention(p.id, p.name, "", p.name, "Quiet", StatusTone.Neutral,
        "No pushes to its repositories for $days days. Plan its next step, or set its stage to Paused.") }
} + products.flatMap { p ->
        p.work.filterNot { it.done }.mapNotNull { item ->
            val reason = when {
                item.kind == "Decision" -> decisionOptions(item).size.let { n ->
                    if (n == 0) "No options listed yet; add them to decide." else "Choose between ${plural(n, "option")}." }
                item.kind != "Task" -> return@mapNotNull null
                else -> {
                    val s = missionStatus(item, find, statuses)
                    if (s.label != "Validate" && s.label != "Validation failed") return@mapNotNull null
                    s.detail
                }
            }
            val status = missionStatus(item, find, statuses)
            LocalAttention(p.id, p.name, item.id, item.title, status.label, status.tone, reason)
        }
    }

/**
 * The task section of a mission's handover: objective, criteria, constraints, open questions, and what happened before
 * (earlier delegations and recorded validation), so a new agent or person can continue the work.
 */
internal fun missionRequest(item: WorkItem, find: (String) -> Delegation?, followUp: String = ""): String = buildString {
    appendLine("Mission: ${item.title}")
    issueRef(item.url)?.let { appendLine("GitHub issue: ${it.url}") }
    if (item.details.isNotBlank()) appendLine("\nObjective:\n${item.details.trim()}")
    if (followUp.isNotBlank()) appendLine("\nThis assignment:\n${followUp.trim()}")
    if (item.acceptance.isNotBlank()) appendLine("\nAcceptance criteria:\n${item.acceptance.trim()}")
    if (item.constraints.isNotBlank()) appendLine("\nConstraints:\n${item.constraints.trim()}")
    if (item.questions.isNotBlank()) appendLine("\nOpen questions (ask rather than guess):\n${item.questions.trim()}")
    val earlier = item.delegationIds.mapNotNull(find)
    val history = item.log.filter { it.kind == NoteKind.Passed || it.kind == NoteKind.Failed || it.kind == NoteKind.Note }.takeLast(5)
    if (earlier.isNotEmpty() || history.isNotEmpty()) {
        appendLine("\nEarlier work on this mission:")
        earlier.forEach { d -> appendLine("- ${d.repository}" + (d.pullNumber?.let { " #$it" } ?: "") + ": " +
            (d.outcome.ifBlank { if (d.done) "done" else "open" })) }
        history.forEach { appendLine("- ${it.kind.label} (${it.at.take(10)}): ${it.text.replace("\n", " ").take(500)}") }
    }
}.trim()

/** A corrective assignment after a failed validation. */
internal fun correctiveFollowUp(note: WorkNote): String =
    "Manual validation failed on ${note.at.take(10)}. Fix the problem below without regressing the acceptance criteria.\n" + note.text

/** A portable, human-readable record of a mission or decision, for sharing or archiving. */
internal fun workRecord(product: Product, item: WorkItem, repoName: String?, find: (String) -> Delegation?): String = buildString {
    appendLine("# ${item.title}")
    appendLine()
    appendLine("Product: ${product.name} · ${item.kind}" + if (item.done) " · Done" else "")
    repoName?.let { appendLine("Repository: $it") }
    if (item.url.isNotBlank()) appendLine("GitHub: ${item.url}")
    fun section(title: String, value: String) { if (value.isNotBlank()) { appendLine(); appendLine("## $title"); appendLine(value.trim()) } }
    section(if (item.kind == "Decision") "Question" else "Objective", item.details)
    section("Acceptance criteria", item.acceptance)
    section("Constraints", item.constraints)
    section("Open questions", item.questions)
    section("Options", item.options)
    section("Decision", item.decision)
    val delegations = item.delegationIds.mapNotNull(find)
    if (delegations.isNotEmpty()) section("Delegations", delegations.joinToString("\n") { d ->
        "- ${d.id} in ${d.repository}" + (d.pullNumber?.let { " → #$it" } ?: "") + (if (d.outcome.isNotBlank()) " (${d.outcome})" else "") })
    if (item.log.isNotEmpty()) section("History", item.log.joinToString("\n") { "- ${it.at.take(16).replace('T', ' ')} · ${it.kind.label}: ${it.text}" })
}.trim()

/** What can be done with a mission or decision; the overflow menu holds the rest (edit, share, move, delete). */
internal enum class WorkAction(val label: String) {
    Decide("Decide…"), Reopen("Reopen"), Delegate("Delegate…"), FollowUp("Follow-up assignment…"), DelegateFix("Delegate a fix…"),
    RecordValidation("Record validation…"), AddNote("Add note…"),
}

/**
 * The actions for [item] in its current [status], the one that moves it forward first: decide an open decision, delegate
 * a fix after a failed validation, validate after a merge, follow up a closed attempt, delegate planned work.
 */
internal fun workActions(item: WorkItem, status: MissionStatus?): List<WorkAction> {
    if (item.kind == "Decision") return listOf(if (item.done) WorkAction.Reopen else WorkAction.Decide, WorkAction.AddNote)
    if (item.kind != "Task" || item.done) return listOf(WorkAction.AddNote)
    val failed = item.lastValidation()?.kind == NoteKind.Failed
    val delegate = if (item.delegationIds.isEmpty()) WorkAction.Delegate else WorkAction.FollowUp
    val first = when (status?.label) {
        "Validation failed" -> WorkAction.DelegateFix
        "Validate" -> WorkAction.RecordValidation
        "Planned", "Closed unmerged", "Not tracked", "Validated" -> delegate
        else -> WorkAction.RecordValidation
    }
    return (listOf(first) + listOfNotNull(WorkAction.DelegateFix.takeIf { failed }, delegate, WorkAction.RecordValidation, WorkAction.AddNote))
        .distinct()
}
