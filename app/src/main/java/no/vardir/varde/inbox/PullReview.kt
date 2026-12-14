package no.vardir.varde.inbox

import kotlinx.coroutines.CancellationException
import no.vardir.varde.github.CachedResponse
import no.vardir.varde.github.RateLimited
import no.vardir.varde.github.Repo
import no.vardir.varde.github.Unauthorized
import no.vardir.varde.repository.CheckSummary
import no.vardir.varde.repository.PullRequest
import no.vardir.varde.repository.WorkspacePage
import no.vardir.varde.repository.parseCheckRuns
import no.vardir.varde.repository.parsePullRequest
import no.vardir.varde.repository.source
import no.vardir.varde.ui.StatusLabel
import no.vardir.varde.ui.StatusTone

internal enum class PullFilter(val title: String, val tone: StatusTone = StatusTone.Neutral) {
    All("All"), Ready("Ready to merge", StatusTone.Success), Failed("Failing", StatusTone.Failure),
    Pending("Running", StatusTone.Pending), Conflict("Conflicts", StatusTone.Failure), Draft("Draft"), Other("Other")
}

internal data class PullReview(val pr: PullRequest?, val checks: CheckSummary?) {
    val filters: Set<PullFilter> get() = buildSet {
        add(PullFilter.All)
        if (pr == null || !pr.open) { add(PullFilter.Other); return@buildSet }
        if (pr.draft) add(PullFilter.Draft)
        if (pr.mergeable == false || pr.mergeableState == "dirty") add(PullFilter.Conflict)
        if (checks != null && !checks.cached) {
            if (checks.failed > 0) add(PullFilter.Failed)
            if (checks.pending > 0) add(PullFilter.Pending)
            if (size == 1 && pr.mergeable == true && pr.mergeableState == "clean" && !checks.truncated &&
                checks.total > 0 && checks.passed == checks.total) add(PullFilter.Ready)
        }
        if (size == 1) add(PullFilter.Other)
    }

    val badge: StatusLabel get() {
        val primary = PullFilter.entries.first { it != PullFilter.All && it in filters }
        val label = when {
            primary != PullFilter.Other -> primary.title
            pr == null -> "Status unavailable"
            !pr.open -> "No longer open"
            checks == null || checks.cached || checks.truncated -> "Checks unknown"
            checks.total == 0 -> "No checks"
            pr.mergeableState == "blocked" -> "Blocked"
            pr.mergeableState == "behind" -> "Behind base"
            else -> "Review needed"
        }
        return StatusLabel(primary.tone, label)
    }
}

internal suspend fun loadReview(repo: Repo, number: Int, load: suspend (String) -> CachedResponse): PullReview {
    var pr: PullRequest? = null
    try {
        val response = load(WorkspacePage.Pull(number).source(repo).path)
        if (!response.cached) pr = parsePullRequest(response.body).takeIf { it.number == number }
        val sha = pr?.headSha ?: return PullReview(null, null)
        if (pr.open && sha.isNotBlank()) {
            val checks = load(WorkspacePage.Checks(sha).source(repo).path)
            return PullReview(pr, parseCheckRuns(checks.body, checks.cached))
        }
    } catch (e: CancellationException) { throw e }
    catch (e: Unauthorized) { throw e }
    catch (e: RateLimited) { throw e }
    catch (_: Exception) { /* Retain any fresh PR metadata. */ }
    return PullReview(pr, null)
}
