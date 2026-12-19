package no.vardir.varde.products

import org.junit.Assert.*
import org.junit.Test

class MissionIssueTest {
    private val mission = WorkItem("m1", "Offline sync", details = "Make the inbox usable offline.", repoId = 7,
        acceptance = "- Opens without network\n- Shows when data was saved", constraints = "No backend", questions = "Cache logs?")
    private val ref = IssueRef("vardirhq", "varde", 36)
    private fun snapshot(body: String, title: String = mission.title) = IssueSnapshot(ref, title, body, "open", "", emptyList(), emptyList(), "")

    @Test fun readsIssueLinksAndTypedReferences() {
        assertEquals(ref, issueRef("https://github.com/vardirhq/varde/issues/36"))
        assertNull(issueRef("https://github.com/vardirhq/varde/pull/36"))
        assertNull(issueRef("https://example.com/vardirhq/varde/issues/36"))
        assertEquals(ref, parseIssueInput("#36", "vardirhq/varde"))
        assertEquals(ref, parseIssueInput(" 36 ", "vardirhq/varde"))
        assertEquals(ref, parseIssueInput("vardirhq/varde#36", null))
        assertNull(parseIssueInput("36", null))
        assertNull(parseIssueInput("#0", "vardirhq/varde"))
        assertNull(parseIssueInput("fix it", "vardirhq/varde"))
        assertEquals("repos/vardirhq/varde/issues/36", ref.apiPath)
    }

    @Test fun newIssueBodyHasTheMissionSectionsWithCriteriaAsCheckboxes() {
        val body = missionIssueBody(mission)
        assertEquals("""
            ## Objective

            Make the inbox usable offline.

            ## Acceptance criteria

            - [ ] Opens without network
            - [ ] Shows when data was saved

            ## Constraints

            No backend

            ## Open questions

            Cache logs?
        """.trimIndent(), body)
        assertFalse("## Constraints" in missionIssueBody(mission.copy(constraints = " ")))
    }

    @Test fun bodyRoundTripsIntoTheSameFields() {
        val issue = snapshot(missionIssueBody(mission))
        assertEquals(emptyList<String>(), issueDifferences(mission, issue))
        val adopted = WorkItem("n", "").adoptIssue(issue, onlyBlank = true)
        assertEquals(mission.title, adopted.title)
        assertEquals(mission.details, adopted.details)
        assertEquals("Opens without network\nShows when data was saved", adopted.acceptance)
        assertEquals(ref.url, adopted.url)
        assertEquals(issue.synced, adopted.issueSynced)
    }

    @Test fun criteriaIgnoreListMarkersAndCheckboxes() {
        assertEquals(listOf("a", "b", "c", "d"), criteria("- a\n* [x] b\n\n1. c\n  [ ] d"))
        assertEquals(setOf("done thing"), tickedCriteria("- [x] Done  thing\n- [ ] other"))
    }

    @Test fun updateKeepsOtherTextAndTickedCriteria() {
        val current = """
            Reported from the phone.

            ## Acceptance criteria
            - [x] Opens without network
            - [ ] Old criterion

            ### Screenshots
            ![shot](https://example.com/a.png)

            ```
            ## not a heading
            ```
        """.trimIndent()
        val updated = updatedIssueBody(current, mission)
        assertTrue(updated.startsWith("Reported from the phone."))
        assertTrue("- [x] Opens without network" in updated)
        assertTrue("- [ ] Shows when data was saved" in updated)
        assertFalse("Old criterion" in updated)
        assertTrue("### Screenshots\n\n![shot](https://example.com/a.png)" in updated)
        assertTrue("```\n## not a heading\n```" in updated)
        // Sections the issue lacked follow the last of Varde's sections, in order, and nothing is duplicated.
        val order = listOf("## Acceptance criteria", "## Objective", "## Constraints", "## Open questions", "### Screenshots").map { updated.indexOf(it) }
        assertEquals(order.sorted(), order)
        assertEquals(1, Regex("## Objective").findAll(updated).count())
        assertEquals(emptyList<String>(), issueDifferences(mission, snapshot(updated)))
    }

    @Test fun clearingAFieldRemovesItsSection() {
        val updated = updatedIssueBody(missionIssueBody(mission), mission.copy(questions = ""))
        assertFalse("Open questions" in updated)
        assertTrue("## Constraints" in updated)
    }

    @Test fun unsectionedIssuesBecomeTheObjectiveAndAreReportedAsSuch() {
        val issue = snapshot("The app crashes when offline.\n\nSteps: open it in airplane mode.")
        assertEquals(listOf("Sections"), issueDifferences(mission, issue))
        assertEquals(emptyList<String>(), issueDifferences(WorkItem("n", mission.title), issue))
        val adopted = WorkItem("n", "Crash").adoptIssue(issue, onlyBlank = true)
        assertEquals("Crash", adopted.title)
        assertEquals(issue.body, adopted.details)
        val updated = updatedIssueBody(issue.body, mission)
        assertTrue(updated.startsWith("The app crashes when offline."))
        assertTrue(updated.endsWith("## Open questions\n\nCache logs?"))
    }

    @Test fun differencesNameTheFieldsThatDiffer() {
        val issue = snapshot(missionIssueBody(mission.copy(constraints = "Use WorkManager")), title = "Offline")
        assertEquals(listOf("Title", "Constraints"), issueDifferences(mission, issue))
        val copied = mission.adoptIssue(issue, onlyBlank = false)
        assertEquals("Offline", copied.title)
        assertEquals("Use WorkManager", copied.constraints)
        assertEquals(mission.details, copied.details)
    }

    @Test fun editsOnGitHubAreNoticedButCommentsAndLineEndingsAreNot() {
        val body = missionIssueBody(mission)
        val synced = mission.copy(issueSynced = issueSyncKey(mission.title, body))
        assertFalse(changedOnGitHub(synced, snapshot(body.replace("\n", "\r\n"))))
        assertTrue(changedOnGitHub(synced, snapshot("$body\n\nEdited")))
        assertTrue(changedOnGitHub(mission, snapshot(body)))
    }

    @Test fun parsesIssuesButNotPullRequests() {
        val raw = """{"number":36,"title":"T","body":null,"state":"closed","state_reason":"completed","updated_at":"2026-12-19T10:00:00Z",
            "labels":[{"name":"enhancement"}],"assignees":[{"login":"octocat"}]}"""
        val issue = parseIssueSnapshot(ref, raw)!!
        assertEquals("", issue.body)
        assertEquals(listOf("enhancement"), issue.labels)
        assertEquals(listOf("octocat"), issue.assignees)
        assertEquals("Issue closed", issueStatus(issue).label)
        assertNull(parseIssueSnapshot(ref, """{"number":36,"title":"T","pull_request":{}}"""))
        assertNull(parseIssueSnapshot(ref, """{"number":37,"title":"T"}"""))
    }

    @Test fun linkedPullsComeFromCrossReferences() {
        fun event(n: Int, merged: String?) = """{"event":"cross-referenced","source":{"issue":{"number":$n,"title":"Fix $n","state":"closed",
            "html_url":"https://github.com/vardirhq/varde/pull/$n","repository":{"full_name":"vardirhq/varde"},
            "pull_request":{"merged_at":${merged?.let { "\"$it\"" } ?: "null"}}}}}"""
        val raw = "[" + listOf(event(50, "2026-12-19T10:00:00Z"), """{"event":"labeled"}""",
            """{"event":"cross-referenced","source":{"issue":{"number":9,"title":"Other issue"}}}""", event(51, null), event(50, "2026-12-19T10:00:00Z"))
            .joinToString(",") + "]"
        val pulls = parseLinkedPulls(raw)
        assertEquals(listOf(50, 51), pulls.map { it.number })
        assertEquals(listOf(true, false), pulls.map { it.merged })
        assertEquals(emptyList<LinkedPull>(), parseLinkedPulls("not json"))
    }

    @Test fun issueSyncSurvivesThePortfolioRoundTrip() {
        val item = mission.copy(url = ref.url, issueSynced = "abc123")
        assertEquals(item, decodeProducts(encodeProducts(listOf(Product("p", "P", work = listOf(item))))).single().work.single())
    }

    @Test fun handoverNamesTheIssue() {
        assertTrue("GitHub issue: ${ref.url}" in missionRequest(mission.copy(url = ref.url), { null }))
        assertFalse("GitHub issue" in missionRequest(mission.copy(url = "https://github.com/vardirhq/varde/pull/3"), { null }))
    }
}
