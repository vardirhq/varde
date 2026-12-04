package no.vardir.varde.products

import org.junit.Assert.*
import org.junit.Test
import no.vardir.varde.delegation.Delegation
import no.vardir.varde.delegation.DelegationStage
import no.vardir.varde.delegation.DelegationStatus
import no.vardir.varde.delegation.decodeDelegations
import no.vardir.varde.delegation.encodeDelegations
import no.vardir.varde.delegation.label
import no.vardir.varde.inbox.AttentionKind
import no.vardir.varde.inbox.attentionReason
import no.vardir.varde.repository.title
import no.vardir.varde.Varde

class MissionsTest {
    private val at = "2026-12-01T10:00:00Z"
    private val mission = WorkItem("m1", "Offline sync", details = "Make the inbox usable offline.", repoId = 7,
        acceptance = "- Opens without network\n- Shows when data was saved", constraints = "No backend", questions = "Cache logs?")
    private fun delegation(id: String, outcome: String = "", done: Boolean = outcome.isNotBlank(), pull: Int? = 12) =
        Delegation(id, 7, "vardir/varde", "Offline sync", at, pull, done = done, outcome = outcome)
    private fun status(stage: DelegationStage) = DelegationStatus(stage, "")

    @Test fun missionFieldsAndHistorySurviveTheRoundTrip() {
        val item = mission.withDelegation("vardeabcd1234", "vardir/varde", at).withNote(NoteKind.Failed, "Crashes on Pixel 8", at)
        val product = Product("p", "Varde", work = listOf(item, WorkItem("d", "Storage", kind = "Decision", options = "Room\nPreferences")))
        assertEquals(listOf(product), decodeProducts(encodeProducts(listOf(product))))
    }

    @Test fun version2PortfoliosStillLoad() {
        val raw = """{"version":2,"products":[{"id":"p","name":"X","work":[{"id":"w","title":"T","kind":"Task","details":"d","url":"","done":false}]}]}"""
        val item = decodeProducts(raw).single().work.single()
        assertEquals("T", item.title)
        assertTrue(item.log.isEmpty() && item.delegationIds.isEmpty() && item.repoId == null)
    }

    @Test fun unknownNoteKindsAreRejectedNotDropped() {
        val raw = """{"version":3,"products":[{"id":"p","name":"X","work":[{"id":"w","title":"T","log":[{"at":"x","kind":"Bogus","text":"t"}]}]}]}"""
        assertThrows(IllegalArgumentException::class.java) { decodeProducts(raw) }
    }

    @Test fun historyIsCappedAndBlankNotesIgnored() {
        var item = mission
        repeat(MaxNotes + 5) { item = item.withNote(NoteKind.Note, "n$it", at) }
        assertEquals(MaxNotes, item.log.size)
        assertEquals("n${MaxNotes + 4}", item.log.last().text)
        assertSame(item, item.withNote(NoteKind.Note, "   ", at))
    }

    @Test fun linkingTheSameDelegationTwiceDoesNothing() {
        val once = mission.withDelegation("vardeabcd1234", "vardir/varde", at)
        assertEquals(once, once.withDelegation("vardeabcd1234", "vardir/varde", at))
        assertEquals(NoteKind.Delegated, once.log.single().kind)
    }

    @Test fun missionStatusFollowsDelegationEvidence() {
        val linked = mission.withDelegation("vardeabcd1234", "vardir/varde", at)
        val d = delegation("vardeabcd1234", done = false)
        fun s(stage: DelegationStage?) = missionStatus(linked, { if (it == d.id) d else null },
            stage?.let { mapOf(d.id to status(it)) } ?: emptyMap()).label
        assertEquals("Planned", missionStatus(mission, { null }, emptyMap()).label)
        assertEquals("Delegated", s(null))
        assertEquals("Delegated", s(DelegationStage.Waiting))
        assertEquals("In progress", s(DelegationStage.InProgress))
        assertEquals("Checks failing", s(DelegationStage.ChecksFailing))
        assertEquals("Ready for review", s(DelegationStage.ReadyForReview))
        assertEquals("Validate", s(DelegationStage.Merged))
        assertEquals("Closed unmerged", s(DelegationStage.Closed))
    }

    @Test fun mergedWorkWaitsForValidationUntilAResultIsRecorded() {
        val linked = mission.withDelegation("vardeabcd1234", "vardir/varde", at)
        val merged = delegation("vardeabcd1234", outcome = "merged")
        val find = { id: String -> if (id == merged.id) merged else null }
        assertEquals("Validate", missionStatus(linked, find, emptyMap()).label)
        assertTrue(missionStatus(linked, find, emptyMap()).detail.contains("#12"))
        assertEquals("Validated", missionStatus(linked.withNote(NoteKind.Passed, "OK on Pixel", at), find, emptyMap()).label)
        val failed = linked.withNote(NoteKind.Failed, "Crashes on start\nsteps", at)
        assertEquals("Validation failed", missionStatus(failed, find, emptyMap()).label)
        assertEquals("Crashes on start", missionStatus(failed, find, emptyMap()).detail)
        // A follow-up delegation merged after the failed validation needs validating again.
        val retried = failed.withDelegation("vardezzzz9999", "vardir/varde", at)
        val second = delegation("vardezzzz9999", outcome = "merged", pull = 13)
        assertEquals("Validate", missionStatus(retried, { listOf(merged, second).firstOrNull { d -> d.id == it } }, emptyMap()).label)
    }

    @Test fun forgottenDelegationsAreSaidNotGuessed() {
        val linked = mission.withDelegation("vardeabcd1234", "vardir/varde", at)
        assertEquals("Not tracked", missionStatus(linked, { null }, emptyMap()).label)
        assertEquals("Done", missionStatus(linked.copy(done = true), { null }, emptyMap()).label)
    }

    @Test fun decisionsRecordTheChoiceAndRationale() {
        val decision = WorkItem("d", "Storage", kind = "Decision", options = "- Room\n* Preferences\n\nRoom")
        assertEquals(listOf("Room", "Preferences"), decisionOptions(decision))
        assertEquals("Decision needed", missionStatus(decision, { null }, emptyMap()).label)
        val decided = decision.decide("Room", "Queries over history", at)
        assertTrue(decided.done)
        assertEquals("Room", decided.decision)
        assertEquals("Chose: Room\nRationale: Queries over history", decided.log.single().text)
        assertEquals("Decided", missionStatus(decided, { null }, emptyMap()).label)
        val reopened = decided.reopenDecision(at)
        assertFalse(reopened.done)
        assertEquals(2, reopened.log.size)
        assertThrows(IllegalArgumentException::class.java) { mission.decide("x", "", at) }
    }

    @Test fun localAttentionListsOpenDecisionsAndMissionsToValidate() {
        val merged = delegation("vardeabcd1234", outcome = "merged")
        val toValidate = mission.withDelegation(merged.id, "vardir/varde", at)
        val product = Product("p", "Varde", work = listOf(
            toValidate,
            WorkItem("d", "Storage", kind = "Decision", options = "Room\nPreferences"),
            WorkItem("d2", "Done one", kind = "Decision", options = "A", done = true),
            WorkItem("i", "Idea", kind = "Idea"),
            WorkItem("t", "Planned task"),
        ))
        val local = localAttention(listOf(product), { if (it == merged.id) merged else null }, emptyMap())
        assertEquals(listOf("m1", "d"), local.map { it.itemId })
        assertEquals("Decision needed: Room or Preferences", local[1].reason)
    }

    @Test fun missionRequestCarriesCriteriaAndEarlierWork() {
        val merged = delegation("vardeabcd1234", outcome = "merged")
        val item = mission.withDelegation(merged.id, "vardir/varde", at).withNote(NoteKind.Failed, "Crashes on start", at)
        val text = missionRequest(item, { if (it == merged.id) merged else null }, correctiveFollowUp(item.lastValidation()!!))
        listOf("Mission: Offline sync", "Objective:", "Acceptance criteria:\n- Opens without network", "Constraints:\nNo backend",
            "Open questions", "This assignment:\nManual validation failed on 2026-12-01", "vardir/varde #12: merged",
            "Validation failed (2026-12-01): Crashes on start").forEach { assertTrue(it, text.contains(it)) }
    }

    @Test fun workRecordIsReadableWithoutVarde() {
        val record = workRecord(Product("p", "Varde"), mission.withNote(NoteKind.Passed, "OK", at), "vardir/varde") { null }
        assertTrue(record.startsWith("# Offline sync"))
        listOf("Repository: vardir/varde", "## Acceptance criteria", "## History", "Validation passed: OK").forEach { assertTrue(it, record.contains(it)) }
    }

    @Test fun delegationOutcomeIsStoredAndValidated() {
        val list = listOf(delegation("vardeabcd1234", outcome = "merged"), delegation("vardezzzz9999", done = true))
        assertEquals(list, decodeDelegations(encodeDelegations(list)))
        val raw = encodeDelegations(list).replace("\"merged\"", "\"weird\"")
        assertEquals("", decodeDelegations(raw).first().outcome)
    }

    @Test fun everyAttentionKindExplainsItself() {
        AttentionKind.entries.forEach { assertTrue(attentionReason(it).endsWith(".")) }
    }
}
