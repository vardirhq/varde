package no.vardir.varde.inbox

import kotlinx.coroutines.CancellationException
import no.vardir.varde.github.CachedResponse
import no.vardir.varde.github.RateLimited
import no.vardir.varde.github.Repo
import no.vardir.varde.github.Unauthorized
import no.vardir.varde.github.pathPart
import no.vardir.varde.products.FoundPull
import no.vardir.varde.products.parseFoundPulls

internal data class OpenPulls(val pulls: List<FoundPull>, val incomplete: Boolean, val problem: String? = null)

/** Keep search traffic bounded to one page per batch, just like the attention feed. */
internal suspend fun loadOpenPulls(repos: List<Repo>, load: suspend (String) -> CachedResponse): OpenPulls {
    val pulls = mutableListOf<FoundPull>()
    var incomplete = false
    var problem: String? = null
    for (batch in repos.chunked(8)) {
        val qualifiers = batch.joinToString(" ") { "repo:${it.owner}/${it.name}" }
        try {
            val response = load("search/issues?q=" + pathPart("$qualifiers is:pr is:open") + "&sort=updated&order=desc&per_page=100")
            val (found, cut) = parseFoundPulls(response.body, batch)
            pulls += found
            if (cut || response.cached || response.truncated) incomplete = true
        } catch (e: CancellationException) { throw e }
        catch (e: Unauthorized) { throw e }
        catch (e: RateLimited) { incomplete = true; problem = e.message; break }
        catch (_: Exception) { incomplete = true }
    }
    return OpenPulls(pulls.sortedByDescending { it.updatedAt }.distinctBy { it.repoId to it.number }, incomplete, problem)
}
