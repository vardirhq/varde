package no.vardir.varde.products

import java.time.Instant
import kotlinx.coroutines.CancellationException
import no.vardir.varde.delegation.Delegation
import no.vardir.varde.delegation.DelegationStage
import no.vardir.varde.delegation.DelegationStatus
import no.vardir.varde.github.CachedResponse
import no.vardir.varde.github.Repo
import no.vardir.varde.github.Unauthorized
import no.vardir.varde.github.repoApi
import org.json.JSONArray
import org.json.JSONObject

internal val FullCommit = Regex("[0-9a-f]{40}")

/** Only full hashes are compared. A typed or installed revision alone never proves ancestry. */
internal data class TestEvidence(val repoId: Long, val tested: String, val covered: Set<String>) {
    init { require(repoId > 0 && FullCommit.matches(tested) && covered.all(FullCommit::matches)) }
    fun encode(): JSONObject = JSONObject().put("repo", repoId).put("tested", tested).put("covered", JSONArray(covered.toList()))
}

internal fun decodeEvidence(json: JSONObject): TestEvidence {
    val covered = json.getJSONArray("covered")
    return TestEvidence(json.getLong("repo"), json.getString("tested"), List(covered.length()) { covered.getString(it) }.toSet())
}

internal enum class ValidationState { NotRequired, Waiting, Unknown, Failed, Verified }

private fun instant(raw: String) = runCatching { Instant.parse(raw) }.getOrNull()

/** Release evidence is independent of the current card action, completion flag and display labels. */
internal fun validationState(
    item: WorkItem, find: (String) -> Delegation?, statuses: Map<String, DelegationStatus>,
): ValidationState {
    val linked = item.delegationIds.mapNotNull(find)
    val merged = linked.filter { it.outcome == "merged" || statuses[it.id]?.stage == DelegationStage.Merged }
    val note = item.lastValidation()
    val uncertain = linked.size != item.delegationIds.size || linked.any {
        it.outcome.isEmpty() && (it.done || statuses[it.id]?.stage in listOf(null, DelegationStage.Unknown))
    }
    if (merged.isEmpty()) return if (uncertain) ValidationState.Unknown else ValidationState.NotRequired
    if (note == null) return ValidationState.Waiting
    val testedAt = instant(note.at) ?: return ValidationState.Unknown
    if (merged.any { instant(it.mergedAt)?.let { date -> !testedAt.isAfter(date) } == true }) return ValidationState.Waiting
    // For older records without a GitHub timestamp, a later assignment can invalidate a test but never prove it passed.
    if (merged.any { it.mergedAt.isBlank() } && item.log.lastIndexOf(note) < item.log.indexOfLast { it.kind == NoteKind.Delegated }) {
        return ValidationState.Waiting
    }
    if (note.kind == NoteKind.Failed) return ValidationState.Failed
    val evidence = note.evidence ?: return ValidationState.Unknown
    if (uncertain || evidence.repoId != item.repoId || merged.any {
        instant(it.mergedAt) == null || it.repoId != evidence.repoId || it.mergeSha !in evidence.covered
    }) return ValidationState.Unknown
    return ValidationState.Verified
}

internal data class CommitCheck(val evidence: TestEvidence?, val message: String)

internal suspend fun verifyCommit(
    repo: Repo, tested: String, merges: List<Delegation>, load: suspend (String) -> CachedResponse,
): CommitCheck {
    if (!FullCommit.matches(tested)) return CommitCheck(null, "Enter a full 40-character commit SHA.")
    val matched = mutableSetOf<String>()
    fun result(message: String) = CommitCheck(TestEvidence(repo.id, tested, matched.toSet()), message)
    if (merges.isEmpty()) return result("No tracked merge to compare yet.")
    for (merge in merges.distinctBy { it.repoId to it.mergeSha }) {
        val sha = merge.mergeSha
        if (merge.repoId != repo.id || !FullCommit.matches(sha) || instant(merge.mergedAt) == null) {
            return result("Merge details missing. Refresh the Inbox and check the mission repository.")
        }
        if (sha != tested) {
            try {
                val response = load(repoApi(repo) + "/compare/$sha...$tested")
                val comparison = JSONObject(response.body)
                if (response.cached || response.truncated) return result("Reconnect to verify the tested commit.")
                when (comparison.getString("status")) {
                    "ahead", "identical" -> Unit
                    "behind", "diverged" -> return result("This revision does not contain merge ${sha.take(7)}. Test a newer build.")
                    else -> return result("GitHub could not verify this revision.")
                }
            } catch (e: CancellationException) { throw e }
            catch (e: Unauthorized) { throw e }
            catch (_: Exception) { return result("Could not compare these commits. Check access and try again.") }
        }
        matched += sha
    }
    return result("Commit ${tested.take(7)} contains all ${matched.size} tracked merge commits.")
}
