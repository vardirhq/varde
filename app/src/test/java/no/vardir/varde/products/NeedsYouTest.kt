package no.vardir.varde.products

import org.junit.Assert.*
import org.junit.Test
import no.vardir.varde.delegation.Delegation
import no.vardir.varde.delegation.DelegationStage
import no.vardir.varde.delegation.DelegationStatus

class NeedsYouTest {
    private val at = "2026-12-01T10:00:00Z"
    private val merged = Delegation("vardemerged01", 7, "vardir/varde", "Sync", at, 12, done = true, outcome = "merged")
    private val review = Delegation("vardereview01", 7, "vardir/varde", "Cache", at, 13)
    private val find = { id: String -> listOf(merged, review).firstOrNull { it.id == id } }
    private val statuses = mapOf(review.id to DelegationStatus(DelegationStage.ReadyForReview, ""))
    private val failed = WorkItem("f", "Failed one").withNote(NoteKind.Failed, "Crashes", at)
    private val toValidate = WorkItem("v", "To validate").withDelegation(merged.id, merged.repository, at)
    private val inReview = WorkItem("r", "In review").withDelegation(review.id, review.repository, at)
    private val decision = WorkItem("d", "Storage?", kind = "Decision", options = "A\nB")

    @Test fun needsYouListsWhatWaitsMostUrgentFirst() {
        val product = Product("p", "Varde", work = listOf(decision, WorkItem("plan", "Planned"), toValidate, inReview, failed,
            WorkItem("i", "Idea", kind = "Idea"), WorkItem("done", "Done", done = true).withNote(NoteKind.Failed, "x", at)))
        assertEquals(listOf("f", "r", "v", "d"), needsYou(product, find, statuses).map { it.first.id })
    }

    @Test fun recordLineLeavesOutZeros() {
        assertEquals("No missions in flight and no open decisions.", recordLine(ProductRecord(emptyList(), emptyList(), emptyList(), emptyList(), 0)))
        assertEquals("1 delegated mission in flight · 1 open decision.",
            recordLine(ProductRecord(listOf(decision), emptyList(), emptyList(), emptyList(), 1)))
        assertEquals("2 delegated missions in flight · 1 failed validation · 2 open decisions.",
            recordLine(ProductRecord(listOf(decision, decision), emptyList(), emptyList(), listOf(failed), 2)))
    }

    private fun actions(item: WorkItem) = workActions(item, missionStatus(item, find, statuses))

    @Test fun theActionThatMovesWorkForwardComesFirst() {
        assertEquals(WorkAction.Delegate, actions(WorkItem("plan", "Planned")).first())
        assertEquals(WorkAction.RecordValidation, actions(toValidate).first())
        assertEquals(WorkAction.DelegateFix, actions(failed).first())
        assertEquals(WorkAction.Decide, actions(decision).first())
        assertEquals(WorkAction.Reopen, actions(decision.copy(done = true)).first())
        assertEquals(listOf(WorkAction.AddNote), actions(WorkItem("i", "Idea", kind = "Idea")))
        assertEquals(listOf(WorkAction.AddNote), actions(WorkItem("t", "Done", done = true)))
    }

    @Test fun actionsAreNotRepeatedAndFollowUpsReplaceFirstDelegation() {
        val all = actions(inReview)
        assertEquals(all.distinct(), all)
        assertTrue(WorkAction.FollowUp in all && WorkAction.Delegate !in all)
        // A failed validation keeps "Delegate a fix" available even while a newer attempt is in flight.
        val fixInFlight = failed.withDelegation(review.id, review.repository, at)
        assertEquals(WorkAction.RecordValidation, actions(fixInFlight).first())
        assertTrue(WorkAction.DelegateFix in actions(fixInFlight))
    }
}
