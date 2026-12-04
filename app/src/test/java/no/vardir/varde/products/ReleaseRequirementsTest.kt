package no.vardir.varde.products

import no.vardir.varde.delegation.Delegation
import no.vardir.varde.github.Repo
import no.vardir.varde.inbox.AttentionItem
import no.vardir.varde.inbox.AttentionKind
import no.vardir.varde.repository.CheckSummary
import org.junit.Assert.*
import org.junit.Test
import java.time.Instant

class ReleaseRequirementsTest {
    private val app = Repo(1, "app", "vardir", "", false, false, "u", "main")
    private val api = Repo(2, "api", "vardir", "", false, false, "u", "main")
    private fun checks(failed: Int = 0, pending: Int = 0) = CheckSummary(3, 3 - failed - pending, failed, pending, false, false)
    private fun ready(repo: Repo, tag: String? = "v1.0.0", unreleased: Int? = 2, checks: CheckSummary? = checks()) =
        RepoReadiness(repo, tag, unreleased, checks)
    private val product = Product("p", "Varde", repositoryIds = listOf(1, 2), releaseChecks = ReleaseCheck.entries.toSet())
    private fun assess(p: Product = product, readiness: Map<Long, RepoReadiness>, failing: List<AttentionItem>? = emptyList(),
        find: (String) -> Delegation? = { null }) = assessRelease(p, listOf(app, api), readiness, failing, find, emptyMap()).associateBy { it.check }

    @Test fun everythingMetWhenEvidenceSaysSo() {
        val results = assess(readiness = mapOf(1L to ready(app), 2L to ready(api, unreleased = 0)))
        assertTrue(results.values.all { it.state == RequirementState.Met })
        assertEquals("Every requirement is met.", releaseVerdict(results.values.toList()))
    }

    @Test fun missingEvidenceIsUnknownNeverMet() {
        val results = assess(readiness = mapOf(1L to ready(app)), failing = null)
        assertEquals(RequirementState.Unknown, results.getValue(ReleaseCheck.ChecksPassing).state)
        assertEquals(RequirementState.Unknown, results.getValue(ReleaseCheck.NoFailingPulls).state)
        // One repository with changes is enough to have something to release.
        assertEquals(RequirementState.Met, results.getValue(ReleaseCheck.SomethingToRelease).state)
        assertTrue(releaseVerdict(results.values.toList()).startsWith("Nothing blocking so far"))
    }

    @Test fun failingChecksBlockAndPointToRuns() {
        val r = assess(readiness = mapOf(1L to ready(app, checks = checks(failed = 1)), 2L to ready(api))).getValue(ReleaseCheck.ChecksPassing)
        assertEquals(RequirementState.Blocking, r.state)
        assertEquals(ReleaseAction.OpenRepo(1, "runs"), r.action)
        val running = assess(readiness = mapOf(1L to ready(app, checks = checks(pending = 1)), 2L to ready(api))).getValue(ReleaseCheck.ChecksPassing)
        assertEquals(RequirementState.Unknown, running.state)
    }

    @Test fun nothingNewSinceTheLastReleaseBlocks() {
        val r = assess(readiness = mapOf(1L to ready(app, unreleased = 0), 2L to ready(api, unreleased = 0)))
        assertEquals(RequirementState.Blocking, r.getValue(ReleaseCheck.SomethingToRelease).state)
        val never = assess(readiness = mapOf(1L to ready(app, tag = null, unreleased = null), 2L to ready(api, unreleased = 0)))
        assertEquals(RequirementState.Met, never.getValue(ReleaseCheck.SomethingToRelease).state)
    }

    @Test fun failingPullRequestsOfOtherProductsDontCount() {
        val other = AttentionItem("Elsewhere", "x/y", AttentionKind.ChecksFailing, "https://github.com/x/y/pull/3", 99)
        val mine = AttentionItem("Mine", "vardir/app", AttentionKind.ChecksFailing, "https://github.com/vardir/app/pull/7", 1)
        val readiness = mapOf(1L to ready(app), 2L to ready(api))
        assertEquals(RequirementState.Met, assess(readiness = readiness, failing = listOf(other)).getValue(ReleaseCheck.NoFailingPulls).state)
        val blocked = assess(readiness = readiness, failing = listOf(other, mine)).getValue(ReleaseCheck.NoFailingPulls)
        assertEquals(RequirementState.Blocking, blocked.state)
        assertEquals(ReleaseAction.OpenRepo(1, "pull:7"), blocked.action)
    }

    @Test fun recordsBlockWithTheItemToOpen() {
        val at = "2026-12-01T10:00:00Z"
        val merged = Delegation("vardeabcd1234", 1, "vardir/app", "t", at, 5, done = true, outcome = "merged")
        val p = product.copy(work = listOf(
            WorkItem("m", "Offline", repoId = 1).withDelegation(merged.id, "vardir/app", at),
            WorkItem("f", "Crash", repoId = 1).withNote(NoteKind.Failed, "Crashes", at),
            WorkItem("d", "Storage", kind = "Decision", options = "A\nB"),
        ))
        val r = assess(p, mapOf(1L to ready(app), 2L to ready(api)), find = { if (it == merged.id) merged else null })
        assertEquals(ReleaseAction.OpenWork("m"), r.getValue(ReleaseCheck.MissionsValidated).action)
        assertEquals(ReleaseAction.OpenWork("f"), r.getValue(ReleaseCheck.NoFailedValidation).action)
        assertEquals(ReleaseAction.OpenWork("d"), r.getValue(ReleaseCheck.DecisionsMade).action)
        assertEquals("Blocked by 3 requirements.", releaseVerdict(r.values.toList()))
    }

    @Test fun onlyChosenRequirementsAreChecked() {
        val p = product.copy(releaseChecks = setOf(ReleaseCheck.DecisionsMade))
        assertEquals(listOf(ReleaseCheck.DecisionsMade), assess(p, emptyMap()).keys.toList())
        assertEquals(DefaultReleaseChecks, assess(product.copy(releaseChecks = null), emptyMap()).keys)
        assertEquals("No release requirements chosen.", releaseVerdict(emptyList()))
    }

    @Test fun chosenRequirementsSurviveStorageAndUnknownOnesAreSkipped() {
        val p = product.copy(releaseChecks = setOf(ReleaseCheck.DecisionsMade, ReleaseCheck.ChecksPassing))
        assertEquals(listOf(p, product.copy(id = "q", releaseChecks = null)),
            decodeProducts(encodeProducts(listOf(p, product.copy(id = "q", releaseChecks = null)))))
        val raw = encodeProducts(listOf(p)).replace("\"DecisionsMade\"", "\"FromTheFuture\"")
        assertEquals(setOf(ReleaseCheck.ChecksPassing), decodeProducts(raw).single().releaseChecks)
    }
}

class ProductRecordTest {
    private val now = Instant.parse("2026-12-04T12:00:00Z")
    private fun repo(id: Long, pushed: String) = Repo(id, "r$id", "o", "", false, false, "u", "main", pushed)

    @Test fun quietMeansNoPushForThirtyDaysUnlessPaused() {
        val p = Product("p", "X", repositoryIds = listOf(1, 2))
        val old = listOf(repo(1, "2026-10-01T00:00:00Z"), repo(2, "2026-10-20T00:00:00Z"))
        assertEquals(Instant.parse("2026-10-20T00:00:00Z"), lastPush(old))
        assertEquals(45L, quietDays(p, old, now))
        assertNull(quietDays(p.copy(stage = "Paused"), old, now))
        assertNull(quietDays(p, old + repo(3, "2026-12-01T00:00:00Z"), now))
        assertNull("Unknown push times are not quiet", quietDays(p, listOf(repo(1, "")), now))
    }

    @Test fun onlyFocusedOrHighPriorityQuietProductsReachTheInbox() {
        val quiet = { _: Product -> 40L }
        val products = listOf(Product("a", "Focused", focused = true), Product("b", "High", priority = "High"), Product("c", "Low"))
        val local = localAttention(products, { null }, emptyMap(), quiet)
        assertEquals(listOf("a", "b"), local.map { it.productId })
        assertTrue(local.all { it.itemId.isEmpty() && it.reason.contains("40 days") })
    }

    @Test fun recordSummarizesDecisionsAndValidation() {
        val at = "2026-12-01T10:00:00Z"
        val product = Product("p", "X", work = listOf(
            WorkItem("d1", "Old", kind = "Decision", options = "A").decide("A", "", "2026-11-01T00:00:00Z"),
            WorkItem("d2", "New", kind = "Decision", options = "B").decide("B", "why", at),
            WorkItem("d3", "Open", kind = "Decision", options = "C"),
            WorkItem("f", "Broken").withNote(NoteKind.Failed, "no", at),
        ))
        val record = productRecord(product, { null }, emptyMap())
        assertEquals(listOf("d2", "d1"), record.recentDecisions.map { it.item.id })
        assertEquals(listOf("d3"), record.openDecisions.map { it.id })
        assertEquals(listOf("f"), record.failedValidation.map { it.id })
        assertEquals(0, record.missionsInFlight)
    }
}
