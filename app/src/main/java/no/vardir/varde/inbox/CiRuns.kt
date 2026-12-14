package no.vardir.varde.inbox

import java.time.Duration
import java.time.Instant
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import no.vardir.varde.github.CachedResponse
import no.vardir.varde.github.RateLimited
import no.vardir.varde.github.Repo
import no.vardir.varde.github.Unauthorized
import no.vardir.varde.github.jsonText
import no.vardir.varde.github.repoApi
import no.vardir.varde.ui.StatusLabel
import no.vardir.varde.ui.StatusTone
import no.vardir.varde.ui.ciStatus
import org.json.JSONObject

internal data class CiRun(
    val repo: Repo, val id: Long, val name: String, val number: Int, val branch: String, val sha: String,
    val status: StatusLabel, val completed: Boolean, val started: String, val updated: String,
) {
    fun duration(now: Instant): String? = runCatching {
        val seconds = Duration.between(Instant.parse(started), if (completed) Instant.parse(updated) else now).seconds
        when {
            seconds < 0 -> null
            seconds < 60 -> "${seconds}s"
            seconds < 3600 -> "${seconds / 60}m ${seconds % 60}s"
            else -> "${seconds / 3600}h ${seconds / 60 % 60}m"
        }
    }.getOrNull()
}

internal fun parseCiRun(repo: Repo, o: JSONObject): CiRun {
    val state = jsonText(o, "status")
    return CiRun(repo, o.getLong("id"), jsonText(o, "name", "Workflow"), o.optInt("run_number"), jsonText(o, "head_branch"),
        jsonText(o, "head_sha"), ciStatus(state, jsonText(o, "conclusion")), state == "completed",
        jsonText(o, "run_started_at"), jsonText(o, "updated_at"))
}

internal enum class RunFilter(val label: String) {
    All("Recent"), Active("Active"), Failed("Failed"), Completed("Completed");

    fun accepts(run: CiRun) = when (this) {
        All -> true
        Active -> !run.completed
        Failed -> run.status.tone == StatusTone.Failure
        Completed -> run.completed
    }
}

internal data class CiResults(val runs: List<CiRun>, val partial: Boolean, val limited: Boolean)

/** One recent page per included repository. Stop scheduling new groups on rate limits. */
internal suspend fun loadCi(repos: List<Repo>, load: suspend (String) -> CachedResponse): CiResults = coroutineScope {
    val runs = mutableListOf<CiRun>()
    var partial = false
    var limited = false
    for (batch in repos.chunked(4)) {
        val results = batch.map { repo -> async {
            try {
                val response = load(repoApi(repo) + "/actions/runs?per_page=20&exclude_pull_requests=true")
                val array = JSONObject(response.body).getJSONArray("workflow_runs")
                CiResults(List(array.length()) { parseCiRun(repo, array.getJSONObject(it)) }, response.cached || response.truncated, false)
            } catch (e: CancellationException) { throw e }
            catch (e: Unauthorized) { throw e }
            catch (e: Exception) { CiResults(emptyList(), true, e is RateLimited) }
        } }.awaitAll()
        for (result in results) {
            runs += result.runs
            partial = partial || result.partial
            limited = limited || result.limited
        }
        if (limited) break
    }
    CiResults(runs.sortedWith(compareBy<CiRun> { it.completed }.thenByDescending { it.updated }), partial, limited)
}
