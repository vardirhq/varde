package no.vardir.varde.builds

import android.content.Context
import org.json.JSONObject

/** The build of a repository last installed from Varde: what it was and where it came from. */
internal data class InstalledBuild(
    val repoId: Long, val title: String, val version: String, val installedAt: String,
    val branch: String = "", val sha: String = "", val runId: Long = 0, val tag: String = "",
)

internal fun installedBuild(source: BuildSource, identity: ApkIdentity?, at: String): InstalledBuild = when (source) {
    is BuildSource.Artifact -> InstalledBuild(source.repo.id, source.title, identity?.versionName.orEmpty(), at,
        source.artifact.branch, source.artifact.headSha, source.artifact.runId)
    is BuildSource.Asset -> InstalledBuild(source.repo.id, source.title, identity?.versionName.orEmpty(), at, tag = source.apk.tag)
}

/** One line naming the build, for validation notes, so a result can be traced to a commit or release. */
internal fun describeBuild(b: InstalledBuild): String = buildString {
    append("Tested build: ").append(b.title)
    if (b.version.isNotBlank()) append(" (version ").append(b.version).append(")")
    if (b.tag.isNotBlank()) append(", release ").append(b.tag)
    if (b.branch.isNotBlank()) append(", branch ").append(b.branch)
    if (b.sha.isNotBlank()) append(" at ").append(b.sha.take(7))
    if (b.runId > 0) append(", workflow run ").append(b.runId)
    append(", installed ").append(b.installedAt.take(10)).append(".")
}

internal fun encodeInstalledBuild(b: InstalledBuild): String = JSONObject().put("repoId", b.repoId).put("title", b.title)
    .put("version", b.version).put("installedAt", b.installedAt).put("branch", b.branch).put("sha", b.sha).put("runId", b.runId)
    .put("tag", b.tag).toString()

internal fun decodeInstalledBuild(raw: String): InstalledBuild? = runCatching {
    val o = JSONObject(raw)
    InstalledBuild(o.getLong("repoId"), o.getString("title"), o.optString("version"), o.getString("installedAt"),
        o.optString("branch"), o.optString("sha"), o.optLong("runId"), o.optString("tag"))
}.getOrNull()

/** Last installed build per repository, in app-private storage; cleared on sign-out with the rest of the account's data. */
internal object InstalledBuilds {
    private fun prefs(context: Context) = context.getSharedPreferences("installed_builds", Context.MODE_PRIVATE)
    fun record(context: Context, build: InstalledBuild) { prefs(context).edit().putString(build.repoId.toString(), encodeInstalledBuild(build)).apply() }
    fun find(context: Context, repoId: Long): InstalledBuild? = prefs(context).getString(repoId.toString(), null)?.let(::decodeInstalledBuild)
    fun clear(context: Context) { prefs(context).edit().clear().apply() }
}
