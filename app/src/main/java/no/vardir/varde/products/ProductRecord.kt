package no.vardir.varde.products

import no.vardir.varde.delegation.Delegation
import no.vardir.varde.delegation.DelegationStatus
import no.vardir.varde.github.Repo
import java.time.Duration
import java.time.Instant

/*
 * What Varde knows about a product beyond this week's GitHub activity: when its repositories last moved (GitHub), and
 * its decisions and validation (your records). Facts only; no health score.
 */

/** A product whose repositories have had no push for this many days counts as quiet, unless it's paused. */
internal const val QuietDays = 30L

/** The newest push to any of [repos], or null when GitHub didn't say. */
internal fun lastPush(repos: List<Repo>): Instant? = repos.mapNotNull { runCatching { Instant.parse(it.pushedAt) }.getOrNull() }.maxOrNull()

/** Days since the last push when the product is quiet and not paused; null otherwise or when unknown. */
internal fun quietDays(product: Product, repos: List<Repo>, now: Instant): Long? {
    if (product.stage == "Paused" || repos.isEmpty()) return null
    val last = lastPush(repos) ?: return null
    return Duration.between(last, now).toDays().takeIf { it >= QuietDays }
}

/** A decision and the history entry that recorded it. */
internal data class DecidedItem(val item: WorkItem, val note: WorkNote)

internal data class ProductRecord(
    val openDecisions: List<WorkItem>,
    /** Newest first. */
    val recentDecisions: List<DecidedItem>,
    val toValidate: List<WorkItem>,
    val failedValidation: List<WorkItem>,
    val missionsInFlight: Int,
)

internal fun productRecord(product: Product, find: (String) -> Delegation?, statuses: Map<String, DelegationStatus>, recent: Int = 3): ProductRecord {
    val tasks = product.work.filter { it.kind == "Task" && !it.done }.map { it to missionStatus(it, find, statuses).label }
    return ProductRecord(
        openDecisions = product.work.filter { it.kind == "Decision" && !it.done },
        recentDecisions = product.work.filter { it.kind == "Decision" && it.done }
            .mapNotNull { item -> item.log.lastOrNull { it.kind == NoteKind.Decided }?.let { DecidedItem(item, it) } }
            .sortedByDescending { it.note.at }.take(recent),
        toValidate = tasks.filter { it.second == "Validate" }.map { it.first },
        failedValidation = tasks.filter { it.second == "Validation failed" }.map { it.first },
        missionsInFlight = tasks.count { it.second in setOf("Delegated", "In progress", "Checks failing", "Ready for review") },
    )
}

/** Mission and decision states that wait on you, most urgent first. */
private val NeedsYouOrder = listOf("Validation failed", "Checks failing", "Ready for review", "Validate", "Decision needed")

/**
 * A product's open missions and decisions that wait on you, with their status, most urgent first: failed validation,
 * an agent's pull request failing or ready for review, a merge to validate, an open decision.
 */
internal fun needsYou(product: Product, find: (String) -> Delegation?, statuses: Map<String, DelegationStatus>): List<Pair<WorkItem, MissionStatus>> =
    product.work.filter { !it.done && (it.kind == "Task" || it.kind == "Decision") }
        .map { it to missionStatus(it, find, statuses) }
        .filter { it.second.label in NeedsYouOrder }
        .sortedBy { NeedsYouOrder.indexOf(it.second.label) }

/** The record in one line, leaving out what's zero. */
internal fun recordLine(record: ProductRecord): String = listOfNotNull(
    record.missionsInFlight.takeIf { it > 0 }?.let { "$it delegated mission" + (if (it == 1) "" else "s") + " in flight" },
    record.toValidate.size.takeIf { it > 0 }?.let { "$it to validate" },
    record.failedValidation.size.takeIf { it > 0 }?.let { "$it failed validation" },
    record.openDecisions.size.takeIf { it > 0 }?.let { "$it open decision" + if (it == 1) "" else "s" },
).joinToString(" · ").ifEmpty { "No missions in flight and no open decisions" } + "."
