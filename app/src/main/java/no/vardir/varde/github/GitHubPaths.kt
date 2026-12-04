package no.vardir.varde.github

import org.json.JSONObject
import java.net.URLEncoder

/** One URL path segment, percent-encoded. */
internal fun pathPart(value: String): String = URLEncoder.encode(value, "UTF-8").replace("+", "%20")
internal fun repoApi(repo: Repo): String = "repos/${pathPart(repo.owner)}/${pathPart(repo.name)}"
internal fun jsonText(item: JSONObject, key: String, fallback: String = ""): String =
    if (item.isNull(key)) fallback else item.optString(key, fallback)

/** True for a blank value or an https://github.com issue or pull request URL. */
internal fun validWorkLink(value: String): Boolean {
    if (value.isBlank()) return true
    val uri = runCatching { java.net.URI(value.trim()) }.getOrNull() ?: return false
    return uri.scheme == "https" && uri.host == "github.com" &&
        Regex("""/[^/]+/[^/]+/(issues|pull)/[0-9]+/?""").matches(uri.path ?: "") &&
        uri.userInfo == null && uri.port == -1
}
