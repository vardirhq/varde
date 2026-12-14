package no.vardir.varde.products

import no.vardir.varde.delegation.Delegation
import no.vardir.varde.delegation.DelegationStatus
import no.vardir.varde.github.Repo
import no.vardir.varde.inbox.AttentionItem
import no.vardir.varde.inbox.AttentionKind
import no.vardir.varde.inbox.attentionRoute
import no.vardir.varde.repository.WorkspacePage
import no.vardir.varde.ui.plural

/*
 * A product's release requirements, chosen per product. Each is checked against evidence: GitHub's answers, or what you
 * recorded in Varde. A requirement that can't be checked is "unknown", never assumed met.
 */

/** Where a fact comes from, shown next to it so GitHub data and your own records are never confused. */
internal enum class FactSource(val label: String) { GitHub("GitHub"), Records("Your records") }

internal enum class ReleaseCheck(val label: String, val source: FactSource) {
    ChecksPassing("Default-branch checks pass", FactSource.GitHub),
    NoFailingPulls("No open pull request is failing checks", FactSource.GitHub),
    SomethingToRelease("There are changes since the last release", FactSource.GitHub),
    MissionsValidated("Merged missions are validated", FactSource.Records),
    NoFailedValidation("No mission has an unresolved failed validation", FactSource.Records),
    DecisionsMade("No decision is open", FactSource.Records),
}

internal val DefaultReleaseChecks = setOf(ReleaseCheck.ChecksPassing, ReleaseCheck.SomethingToRelease, ReleaseCheck.MissionsValidated,
    ReleaseCheck.NoFailedValidation, ReleaseCheck.DecisionsMade)

internal enum class RequirementState { Met, Blocking, Unknown }

/** Where to go to clear a requirement. */
internal sealed interface ReleaseAction {
    data class OpenRepo(val repoId: Long, val route: String) : ReleaseAction
    data class OpenWork(val itemId: String) : ReleaseAction
}

internal data class RequirementResult(val check: ReleaseCheck, val state: RequirementState, val detail: String, val action: ReleaseAction? = null)

/**
 * Checks [product]'s requirements. [readiness] holds what has loaded so far; [failingPulls] is null when the inbox feed
 * is incomplete. Missions and decisions come from the product's own records.
 */
internal fun assessRelease(
    product: Product, repos: List<Repo>, readiness: Map<Long, RepoReadiness>, failingPulls: List<AttentionItem>?,
    find: (String) -> Delegation?, statuses: Map<String, DelegationStatus>,
): List<RequirementResult> = ReleaseCheck.entries.filter { it in (product.releaseChecks ?: DefaultReleaseChecks) }.map { check ->
    when (check) {
        ReleaseCheck.ChecksPassing -> checksPassing(repos, readiness)
        ReleaseCheck.SomethingToRelease -> somethingToRelease(repos, readiness)
        ReleaseCheck.NoFailingPulls -> when {
            failingPulls == null -> RequirementResult(check, RequirementState.Unknown, "The inbox didn't load completely; refresh it.")
            else -> {
                val failing = failingPulls.filter { it.kind == AttentionKind.ChecksFailing && it.repositoryId in product.repositoryIds }
                if (failing.isEmpty()) RequirementResult(check, RequirementState.Met, "None failing.")
                else RequirementResult(check, RequirementState.Blocking, plural(failing.size, "pull request") + " failing: " +
                    failing.joinToString(limit = 2) { it.title },
                    attentionRoute(failing.first())?.let { ReleaseAction.OpenRepo(failing.first().repositoryId, it) })
            }
        }
        ReleaseCheck.MissionsValidated -> {
            val tasks = product.work.filter { it.kind == "Task" }.groupBy { validationState(it, find, statuses) }
            val waiting = tasks[ValidationState.Waiting].orEmpty() + tasks[ValidationState.Failed].orEmpty()
            val unknown = tasks[ValidationState.Unknown].orEmpty()
            when {
                waiting.isNotEmpty() -> fromRecords(check, waiting, "need a passing test after merge")
                unknown.isNotEmpty() -> RequirementResult(check, RequirementState.Unknown,
                    "Check tracking and tested commit for ${unknown.first().title}.", ReleaseAction.OpenWork(unknown.first().id))
                else -> RequirementResult(check, RequirementState.Met, "No merged missions awaiting validation.")
            }
        }
        ReleaseCheck.NoFailedValidation -> fromRecords(check, product.work.filter {
            it.kind == "Task" && it.log.any { note -> note.kind == NoteKind.Failed } &&
                (it.lastValidation()?.kind == NoteKind.Failed ||
                    validationState(it, find, statuses) !in setOf(ValidationState.Verified, ValidationState.NotRequired))
        }, "with a failed validation")
        ReleaseCheck.DecisionsMade -> fromRecords(check, product.work.filter { it.kind == "Decision" && !it.done }, "open")
    }
}


private fun fromRecords(check: ReleaseCheck, blocking: List<WorkItem>, what: String): RequirementResult =
    if (blocking.isEmpty()) RequirementResult(check, RequirementState.Met, "None $what.")
    else RequirementResult(check, RequirementState.Blocking,
        "${blocking.size} $what: " + blocking.joinToString(limit = 2) { it.title }, ReleaseAction.OpenWork(blocking.first().id))

private fun checksPassing(repos: List<Repo>, readiness: Map<Long, RepoReadiness>): RequirementResult {
    val check = ReleaseCheck.ChecksPassing
    if (repos.isEmpty()) return RequirementResult(check, RequirementState.Unknown, "No repositories linked.")
    val failing = repos.filter { (readiness[it.id]?.checks?.failed ?: 0) > 0 }
    if (failing.isNotEmpty()) return RequirementResult(check, RequirementState.Blocking,
        "Failing on " + failing.joinToString { it.name } + ".", ReleaseAction.OpenRepo(failing.first().id, WorkspacePage.Runs.route))
    val unknown = repos.filter {
        val checks = readiness[it.id]?.checks
        checks == null || checks.cached || checks.truncated || checks.total == 0 || checks.passed + checks.pending != checks.total
    }
    val running = repos.filter { (readiness[it.id]?.checks?.pending ?: 0) > 0 }
    return when {
        unknown.isNotEmpty() -> RequirementResult(check, RequirementState.Unknown, "Not checked for " + unknown.joinToString { it.name } + ".")
        running.isNotEmpty() -> RequirementResult(check, RequirementState.Unknown, "Still running on " + running.joinToString { it.name } + ".",
            ReleaseAction.OpenRepo(running.first().id, WorkspacePage.Runs.route))
        else -> RequirementResult(check, RequirementState.Met, "Passing on " + if (repos.size == 1) "its repository." else "all ${repos.size} repositories.")
    }
}

private fun somethingToRelease(repos: List<Repo>, readiness: Map<Long, RepoReadiness>): RequirementResult {
    val check = ReleaseCheck.SomethingToRelease
    val known = repos.mapNotNull { readiness[it.id] }.filterNot { it.failed && it.latestTag == null }
    val withChanges = known.filter { it.latestTag == null || (it.unreleased ?: 0) > 0 }
    return when {
        withChanges.isNotEmpty() -> RequirementResult(check, RequirementState.Met, withChanges.joinToString { r ->
            if (r.latestTag == null) "${r.repo.name}: never released" else "${r.repo.name}: ${r.unreleased} since ${r.latestTag}" } + ".",
            ReleaseAction.OpenRepo(withChanges.first().repo.id, WorkspacePage.Releases.route))
        known.size < repos.size || known.any { it.unreleased == null } ->
            RequirementResult(check, RequirementState.Unknown, "Unreleased changes couldn't be counted everywhere yet.")
        else -> RequirementResult(check, RequirementState.Blocking, "Nothing new since the last release.")
    }
}

/** One line for the product: ready, blocked, or not yet known. */
internal fun releaseVerdict(results: List<RequirementResult>): String {
    val blocking = results.count { it.state == RequirementState.Blocking }
    val unknown = results.count { it.state == RequirementState.Unknown }
    return when {
        results.isEmpty() -> "No release requirements chosen."
        blocking > 0 -> "Blocked by ${plural(blocking, "requirement")}" + if (unknown > 0) "; $unknown not checked yet." else "."
        unknown > 0 -> "Nothing blocking so far; $unknown not checked yet."
        else -> "Every requirement is met."
    }
}
