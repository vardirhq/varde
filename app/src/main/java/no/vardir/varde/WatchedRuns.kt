package no.vardir.varde

import kotlinx.coroutines.CancellationException
import no.vardir.varde.github.RateLimited
import no.vardir.varde.github.Repo
import no.vardir.varde.github.Unauthorized
import no.vardir.varde.github.repoApi
import no.vardir.varde.inbox.CiRun
import no.vardir.varde.inbox.parseCiRun
import org.json.JSONObject

internal suspend fun finishedWatches(watches: Map<Long, Long>, repos: List<Repo>, get: suspend (String) -> String): List<CiRun> {
    val finished = mutableListOf<CiRun>()
    for ((id, repoId) in watches) {
        val repo = repos.firstOrNull { it.id == repoId } ?: continue
        try {
            val run = parseCiRun(repo, JSONObject(get(repoApi(repo) + "/actions/runs/$id")))
            if (run.id == id && run.completed) finished += run
        } catch (e: CancellationException) { throw e }
        catch (e: Unauthorized) { throw e }
        catch (_: RateLimited) { break }
        catch (_: Exception) { /* Retry at the next background check. */ }
    }
    return finished
}

internal fun CiRun.completionAlert() = Alert("run:$id", AlertCategory.Watched, "${status.label} · ${repo.owner}/${repo.name}",
    "$name #$number · $branch", repo.id, "run:$id")
