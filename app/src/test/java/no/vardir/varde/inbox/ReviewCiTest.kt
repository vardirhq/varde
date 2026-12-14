package no.vardir.varde.inbox

import java.time.Instant
import kotlinx.coroutines.runBlocking
import no.vardir.varde.completionAlert
import no.vardir.varde.finishedWatches
import no.vardir.varde.github.CachedResponse
import no.vardir.varde.github.RateLimited
import no.vardir.varde.github.Repo
import no.vardir.varde.repository.CheckSummary
import no.vardir.varde.repository.parsePullRequest
import org.junit.Assert.*
import org.junit.Test

class ReviewCiTest {
    private val repos = (1L..6L).map { Repo(it, "r$it", "team", "", false, false, "") }
    private val passed = CheckSummary(2, 2, 0, 0, false, false)
    private val pr = parsePullRequest("""{"state":"open","mergeable":true,"mergeable_state":"clean","number":8}""")
    private val done = """{"id":42,"name":"Test","status":"completed","conclusion":"failure","updated_at":"2026-01-01T00:02:03Z","run_started_at":"2026-01-01T00:00:00Z"}"""

    @Test fun readinessRequiresPositiveEvidence() {
        assertTrue(PullFilter.Ready in PullReview(pr, passed).filters)
        for (checks in listOf(null, passed.copy(cached = true), passed.copy(truncated = true), passed.copy(passed = 1), passed.copy(total = 0, passed = 0))) {
            assertFalse(PullFilter.Ready in PullReview(pr, checks).filters)
        }
        for (other in listOf(pr.copy(mergeable = null), pr.copy(mergeableState = "blocked"), pr.copy(draft = true))) {
            assertFalse(PullFilter.Ready in PullReview(other, passed).filters)
        }
        val filters = PullReview(pr.copy(draft = true, mergeable = false), passed.copy(failed = 1, pending = 1)).filters
        assertTrue(filters.containsAll(listOf(PullFilter.Failed, PullFilter.Draft, PullFilter.Pending, PullFilter.Conflict)))
    }

    @Test fun activeFirstAndCachedIsPartial() = runBlocking {
        val results = loadCi(repos.take(2)) {
            val run = if ("r1/" in it) done else """{"id":24,"status":"queued"}"""
            CachedResponse("""{"workflow_runs":[$run]}""", "r1/" in it, 0)
        }
        assertTrue(results.partial)
        assertEquals(listOf(24L, 42L), results.runs.map { it.id })
        assertEquals("2m 3s", results.runs.single(RunFilter.Failed::accepts).duration(Instant.EPOCH))
        assertEquals(24L, results.runs.single(RunFilter.Active::accepts).id)
    }

    @Test fun limitsStopNewBatches() = runBlocking {
        val result = loadCi(repos) { path ->
            if ("r1/" in path) throw RateLimited(null)
            CachedResponse("""{"workflow_runs":[$done]}""", false, 0)
        }
        assertTrue(result.limited && result.partial)
        assertEquals(3, result.runs.size)
    }

    @Test fun watchesOnlyNotifyForTheRequestedCompletedRunInIncludedRepos() = runBlocking {
        val result = finishedWatches(mapOf(42L to 1L, 43L to 1L, 44L to 3L, 45L to 1L), repos.take(1)) { path ->
            assertFalse("r3/" in path)
            if (path.endsWith("/45")) """{"id":45,"status":"in_progress"}""" else done
        }
        assertEquals("run:42", result.single().completionAlert().page)
    }
}
