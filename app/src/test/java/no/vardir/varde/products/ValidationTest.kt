package no.vardir.varde.products

import kotlinx.coroutines.runBlocking
import no.vardir.varde.delegation.Delegation
import no.vardir.varde.delegation.checkDelegation
import no.vardir.varde.delegation.decodeDelegations
import no.vardir.varde.delegation.encodeDelegations
import no.vardir.varde.github.CachedResponse
import no.vardir.varde.github.Repo
import org.junit.Assert.*
import org.junit.Test

class ValidationTest {
    private val repo = Repo(1, "app", "org", "", false, false, "")
    private val sha = "a".repeat(40)
    private val next = "b".repeat(40)
    private val before = "2026-12-01T09:00:00Z"
    private val merge = "2026-12-01T10:00:00Z"
    private val after = "2026-12-01T11:00:00Z"
    private val d = Delegation("varde1234abcd", 1, "org/app", "Test", before, 12, done = true, outcome = "merged", mergedAt = merge, mergeSha = sha)
    private val item = WorkItem("m", "Test", repoId = 1).withDelegation(d.id, d.repository, before)
    private val evidence = TestEvidence(repo.id, next, setOf(sha))
    private fun state(work: WorkItem) = validationState(work, { d }, emptyMap())

    @Test fun compareOnlyFullHashesInTheRightDirection() = runBlocking {
        val result = verifyCommit(repo, next, listOf(d)) { path ->
            assertEquals("repos/org/app/compare/$sha...$next", path)
            CachedResponse("""{"status":"ahead"}""", false, 0)
        }
        assertEquals(evidence, result.evidence)
        assertEquals(setOf(sha), verifyCommit(repo, sha, listOf(d)) { error("unexpected lookup") }.evidence?.covered)
        assertNull(verifyCommit(repo, "abc1234", listOf(d)) { error("unexpected lookup") }.evidence)
        for (status in listOf("behind", "diverged", "unknown", "ahead")) {
            val check = verifyCommit(repo, next, listOf(d)) { CachedResponse("""{"status":"$status"}""", status == "ahead", 0) }
            assertEquals(emptySet<String>(), check.evidence?.covered)
        }
    }

    @Test fun actualMergeTimeAndEveryMergeMustBeCovered() {
        for (at in listOf(before, merge)) assertEquals(ValidationState.Waiting, state(item.withNote(NoteKind.Passed, "ok", at, evidence)))
        val passed = item.withNote(NoteKind.Passed, "ok", after, evidence)
        assertEquals(ValidationState.Verified, state(passed))
        assertEquals("Validated", missionStatus(passed, { d }, emptyMap()).label)
        assertEquals(ValidationState.Unknown, state(passed.copy(repoId = 7)))
        assertEquals(ValidationState.Unknown, state(item.withNote(NoteKind.Passed, "legacy", after)))
        val second = d.copy(id = "vardeabcd1234", mergeSha = next)
        val both = passed.copy(delegationIds = listOf(d.id, second.id))
        assertEquals(ValidationState.Unknown, validationState(both, { if (it == d.id) d else second }, emptyMap()))
        assertEquals(passed, decodeWorkItem(encodeWorkItem(passed)))
    }

    @Test fun completingWorkDoesNotClearFailureOrMissingEvidence() {
        fun checks(work: WorkItem, link: Delegation?) = assessRelease(Product("p", "App", work = listOf(work.copy(done = true))),
            listOf(repo), emptyMap(), null, { link }, emptyMap()).associate { it.check to it.state }
        assertEquals(RequirementState.Blocking, checks(item, d)[ReleaseCheck.MissionsValidated])
        assertEquals(RequirementState.Unknown, checks(item, null)[ReleaseCheck.MissionsValidated])
        assertEquals(RequirementState.Blocking, checks(item.withNote(NoteKind.Failed, "crash", after), d)[ReleaseCheck.NoFailedValidation])
        val unverified = item.withNote(NoteKind.Failed, "crash", before).withNote(NoteKind.Passed, "seems fixed", after)
        assertEquals(RequirementState.Blocking, checks(unverified, d)[ReleaseCheck.NoFailedValidation])
        assertEquals(RequirementState.Met, checks(item.withNote(NoteKind.Passed, "ok", after, evidence), d)[ReleaseCheck.MissionsValidated])
    }

    @Test fun mergeMetadataComesFromGitHubAndSurvivesReload() = runBlocking {
        val start = d.copy(mergedAt = "", mergeSha = "", outcome = "", done = false)
        val updated = checkDelegation(start, repo) {
            CachedResponse("""{"number":12,"state":"closed","merged":true,"merge_commit_sha":"$sha","merged_at":"$merge"}""", false, 0)
        }.first
        assertEquals(sha, updated.mergeSha)
        assertEquals(merge, updated.mergedAt)
        assertEquals(updated, decodeDelegations(encodeDelegations(listOf(updated))).single())
        assertTrue(decodeDelegations("""{"version":1,"delegations":[]}""").isEmpty())
    }
}
