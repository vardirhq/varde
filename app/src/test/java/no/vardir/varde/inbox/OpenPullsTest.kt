package no.vardir.varde.inbox

import kotlinx.coroutines.runBlocking
import no.vardir.varde.github.CachedResponse
import no.vardir.varde.github.RateLimited
import no.vardir.varde.github.Repo
import org.junit.Assert.*
import org.junit.Test

class OpenPullsTest {
    private val repos = (1L..17L).map { Repo(it, "r$it", "team", "", false, false, "https://github.com/team/r$it", "main") }

    private fun pull(id: Int) =
        """{"repository_url":"https://api.github.com/repos/team/r$id","number":7,"draft":true,"title":"Work","updated_at":"2026-12-0${id}T12:00:00Z"}"""

    @Test fun keepsDraftsAcrossRepositoriesAndSortsAcrossBatches() = runBlocking {
        var calls = 0
        val result = loadOpenPulls(repos.take(9)) { path ->
            assertTrue(path.contains("is%3Apr") && path.contains("is%3Aopen") && path.contains("order=desc"))
            val id = if (++calls == 1) 1 else 9
            CachedResponse("""{"items":[${pull(id)},${pull(id)},${pull(0)}]}""", false, 0)
        }
        assertEquals(2, calls)
        assertEquals(listOf(9L, 1L), result.pulls.map { it.repoId })
        assertTrue(result.pulls.all { it.draft && it.number == 7 })
        assertFalse(result.incomplete)
    }

    @Test fun rateLimitStopsFurtherSearchesAndPreservesEarlierResults() = runBlocking {
        var calls = 0
        val result = loadOpenPulls(repos) {
            if (++calls > 1) throw RateLimited(null)
            CachedResponse("""{"items":[${pull(1)}]}""", false, 0)
        }
        assertEquals(2, calls)
        assertTrue(result.incomplete)
        assertEquals(1L, result.pulls.single().repoId)
    }

    @Test fun missingOrCachedResultsCannotClaimAnEmptyInbox() = runBlocking {
        val one = repos.take(1)
        assertTrue(loadOpenPulls(one) { error("offline") }.incomplete)
        assertTrue(loadOpenPulls(one) { CachedResponse("""{"items":[]}""", true, 0) }.incomplete)
        assertTrue(loadOpenPulls(one) { CachedResponse("""{"total_count":101,"items":[]}""", false, 0) }.incomplete)
        assertFalse(loadOpenPulls(emptyList()) { error("unexpected search") }.incomplete)
    }
}
