package no.vardir.varde

import android.content.ComponentName
import android.content.Context
import androidx.activity.ComponentActivity
import android.graphics.Bitmap
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.Column
import no.vardir.varde.builds.ArtifactGallery
import no.vardir.varde.builds.ImageArchive
import no.vardir.varde.builds.imageNames
import no.vardir.varde.builds.parseArtifacts
import no.vardir.varde.ui.landscapePixels
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.test.core.app.ApplicationProvider
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import no.vardir.varde.assist.MlKitTextModel
import no.vardir.varde.assist.OnDeviceAssistant
import no.vardir.varde.delegation.Delegation
import no.vardir.varde.delegation.DelegationTracker
import no.vardir.varde.github.CachedResponse
import no.vardir.varde.github.GitHubApi
import no.vardir.varde.github.Repo
import no.vardir.varde.github.WriteAction
import no.vardir.varde.inbox.AttentionInbox
import no.vardir.varde.inbox.AttentionItem
import no.vardir.varde.inbox.AttentionKind
import no.vardir.varde.inbox.DismissedItems
import no.vardir.varde.inbox.InboxScreen
import no.vardir.varde.products.*
import no.vardir.varde.repository.ReposScreen
import no.vardir.varde.repository.RepositoryState
import no.vardir.varde.repository.RepositoryWorkspace
import no.vardir.varde.settings.SettingsScreen
import no.vardir.varde.settings.SignInContent
import no.vardir.varde.ui.VardeTheme
import org.json.JSONObject
import org.junit.Rule
import org.junit.Test
import org.junit.rules.RuleChain
import org.junit.rules.TestWatcher
import org.junit.runner.Description
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File
import java.time.Instant
import java.time.temporal.ChronoUnit

/**
 * Renders the main screens with sample data to PNGs for visual review. Runs only when SHOTS_DIR is set; see
 * docs/SCREENSHOTS.md. Screens are rendered alone, without the bottom bar, and dialogs are not captured.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = "w411dp-h891dp-xxhdpi")
class Screenshots {
    private val compose = createAndroidComposeRule<ComponentActivity>()
    // The host activity is registered here rather than through ui-test-manifest, which would add an exported activity to debug builds.
    private val hostActivity = object : TestWatcher() {
        override fun starting(description: Description) {
            shadowOf(context.packageManager).addActivityIfNotPresent(ComponentName(context, ComponentActivity::class.java))
        }
    }
    @get:Rule val rules: RuleChain = RuleChain.outerRule(hostActivity).around(compose)
    private val context: Context get() = ApplicationProvider.getApplicationContext()
    private val user = "chris"
    private fun ago(days: Long, hours: Long = 0) = Instant.now().minus(days, ChronoUnit.DAYS).minus(hours, ChronoUnit.HOURS).toString()

    private val varde = Repo(1, "varde", "vardirhq", "Mobile development command center", false, false, "https://github.com/vardirhq/varde", "main", ago(0, 3))
    private val sindri = Repo(2, "sindri", "vardirhq", "Game engine", false, true, "https://github.com/vardirhq/sindri", "main", ago(2))
    private val api = Repo(3, "sindri-api", "vardirhq", "Asset service", false, true, "https://github.com/vardirhq/sindri-api", "main", ago(5))
    private val notes = Repo(4, "field-notes", "chris", "Notes app", false, false, "https://github.com/chris/field-notes", "main", ago(52))
    private val repos = listOf(varde, sindri, api, notes)

    private fun search(vararg items: Triple<Repo, Int, String>) = JSONObject().put("total_count", items.size).put("items",
        org.json.JSONArray().apply { items.forEach { (r, n, title) -> put(JSONObject().put("number", n).put("title", title)
            .put("html_url", "https://github.com/${r.owner}/${r.name}/pull/$n").put("updated_at", ago(0, n.toLong() % 20))
            .put("repository_url", "https://api.github.com/repos/${r.owner}/${r.name}").put("pull_request", JSONObject().put("merged_at", ago(2)))) } }).toString()

    private fun respond(path: String): String = when {
        "vardezzzz9999" in path -> JSONObject().put("total_count", 0).put("items", org.json.JSONArray()).toString()
        "review-requested" in path -> search(Triple(sindri, 88, "Physics: fixed timestep for rigid bodies"), Triple(api, 14, "Cache asset manifests"))
        "changes_requested" in path -> search(Triple(varde, 31, "Inbox: group by product"))
        "status%3Afailure" in path -> search(Triple(sindri, 91, "Upgrade to Kotlin 2.4"))
        "mentions" in path -> search(Triple(varde, 27, "Release notes summaries are too long"))
        "is%3Amerged" in path -> search(Triple(varde, 24, "Missions and decisions"), Triple(varde, 25, "Release requirements"), Triple(sindri, 86, "Audio mixer"))
        "order=desc" in path && "is%3Aopen" in path -> search(Triple(varde, 42, "Offline sync for the inbox"), Triple(sindri, 88, "Physics: fixed timestep for rigid bodies"))
        "is%3Aopen" in path -> search(Triple(sindri, 70, "Experimental Vulkan backend"))
        "actions/artifacts" in path -> """{"artifacts":[{"id":2,"name":"screenshots","size_in_bytes":930000,"workflow_run":{"head_sha":"abc1234def","id":33}}]}"""
        "actions/runs?per_page=20" in path -> {
            val active = "/sindri/" in path
            val failed = "sindri-api" in path
            val id = repos.first { "/${it.name}/" in path }.id
            JSONObject().put("workflow_runs", org.json.JSONArray().put(JSONObject().put("id", id).put("run_number", 100 + id)
                .put("name", if (active) "Engine tests" else if (failed) "Deploy" else "Android").put("head_branch", "main").put("head_sha", "abc1234def")
                .put("status", if (active) "in_progress" else "completed").put("conclusion", if (active) "" else if (failed) "failure" else "success")
                .put("updated_at", ago(0, id)).put("run_started_at", ago(0, id + 1)))).toString()
        }
        "actions/runs" in path && "sindri-api" in path -> JSONObject().put("workflow_runs", org.json.JSONArray().put(JSONObject().put("workflow_id", 1)
            .put("name", "Deploy").put("conclusion", "failure").put("head_branch", "main").put("event", "push").put("updated_at", ago(1))
            .put("html_url", "https://github.com/vardirhq/sindri-api/actions/runs/777"))).toString()
        "actions/runs" in path -> JSONObject().put("workflow_runs", org.json.JSONArray()).toString()
        path.endsWith("varde/actions/workflows?per_page=100") -> JSONObject().put("workflows", org.json.JSONArray()
            .put(JSONObject().put("id", 1).put("name", "Android").put("path", ".github/workflows/android.yml").put("state", "active"))
            .put(JSONObject().put("id", 2).put("name", "Docs site").put("path", ".github/workflows/pages.yml").put("state", "active"))).toString()
        "varde/contents/.github/workflows/" in path -> JSONObject().put("content", java.util.Base64.getEncoder().encodeToString(
            (if ("pages" in path) "steps:\n  - uses: actions/deploy-pages@v4" else "steps:\n  - run: gradle build").toByteArray())).toString()
        path.endsWith("varde/deployments?environment=github-pages&per_page=5") -> org.json.JSONArray()
            .put(JSONObject().put("id", 31).put("sha", "4e1f9a2c0b")).put(JSONObject().put("id", 30).put("sha", "77aa01bc9d")).toString()
        path.endsWith("varde/deployments/31/statuses?per_page=1") -> org.json.JSONArray().put(JSONObject().put("state", "success")
            .put("created_at", ago(0, 3))).toString()
        path.endsWith("varde/commits/4e1f9a2c0b") -> JSONObject().put("sha", "4e1f9a2c0b")
            .put("commit", JSONObject().put("message", "Docs: explain release requirements")).toString()
        path == "repos/vardirhq/varde/pages" -> JSONObject().put("html_url", "https://vardirhq.github.io/varde/").put("build_type", "workflow").toString()
        path.endsWith("/pulls/88") -> respond("repos/vardirhq/varde/pulls/42").let { JSONObject(it).put("number", 88).toString() }
        path.endsWith("/pulls/42") -> JSONObject().put("number", 42).put("title", "Offline sync for the inbox").put("state", "open").put("draft", false)
            .put("merged", false).put("user", JSONObject().put("login", "claude")).put("head", JSONObject().put("ref", "claude/offline").put("sha", "abc1234def"))
            .put("base", JSONObject().put("ref", "main")).put("html_url", "https://github.com/vardirhq/varde/pull/42").put("body", "Tracking ID: vardeabcd1234\n\nAdds offline sync.")
            .put("additions", 420).put("deletions", 37).put("changed_files", 12).put("commits", 5).put("mergeable", true).put("mergeable_state", "clean").toString()
        "check-runs" in path -> JSONObject().put("total_count", 3).put("check_runs", org.json.JSONArray()
            .put(JSONObject().put("name", "build").put("status", "completed").put("conclusion", "success"))
            .put(JSONObject().put("name", "rules").put("status", "completed").put("conclusion", "success"))
            .put(JSONObject().put("name", "lint").put("status", "completed").put("conclusion", if ("sindri" in path) "failure" else "success"))).toString()
        path.endsWith("/releases?per_page=10") || path.endsWith("/releases?per_page=30") -> org.json.JSONArray().put(JSONObject().put("tag_name", "v0.4.0")
            .put("name", "v0.4.0").put("published_at", ago(3)).put("draft", false).put("prerelease", false).put("assets", org.json.JSONArray())).toString()
        "/compare/" in path -> JSONObject().put("ahead_by", 7).put("total_commits", 7).put("commits", org.json.JSONArray()).toString()
        path == "repos/vardirhq/varde/issues/36" -> JSONObject().put("number", 36).put("title", "Group the inbox by product")
            .put("body", "## Objective\n\nLet focused products lead.\n\n## Acceptance criteria\n\n- [x] Focused products first")
            .put("state", "open").put("updated_at", ago(1)).put("labels", org.json.JSONArray().put(JSONObject().put("name", "agent-ready")))
            .put("assignees", org.json.JSONArray().put(JSONObject().put("login", "Copilot"))).toString()
        path.startsWith("repos/vardirhq/varde/issues/36/timeline") -> org.json.JSONArray().put(JSONObject().put("event", "cross-referenced")
            .put("source", JSONObject().put("issue", JSONObject().put("number", 52).put("title", "Group inbox items by product").put("state", "open")
                .put("html_url", "https://github.com/vardirhq/varde/pull/52").put("repository", JSONObject().put("full_name", "vardirhq/varde"))
                .put("pull_request", JSONObject().put("merged_at", JSONObject.NULL))))).toString()
        path == "repos/vardirhq/varde" -> JSONObject().put("full_name", "vardirhq/varde").put("html_url", varde.url).put("default_branch", "main")
            .put("description", varde.description).put("has_pages", true).put("language", "Kotlin").put("open_issues_count", 9).put("stargazers_count", 12).toString()
        else -> throw java.io.IOException("No fixture for $path")
    }

    private val github = object : GitHubApi {
        override suspend fun load(path: String) = CachedResponse(respond(path), false, System.currentTimeMillis())
        override suspend fun submitWrite(repo: Repo, action: WriteAction) = error("read only")
        override suspend fun rerunFailedJobs(repo: Repo, runId: Long) = error("read only")
        override suspend fun rawFile(repo: Repo, path: String, maxBytes: Long): ByteArray = error("read only")
        override suspend fun download(path: String, accept: String, dest: File, maxBytes: Long, onProgress: (Long, Long) -> Unit) = sampleImages(dest)
        override suspend fun deleteRun(repo: Repo, runId: Long) = error("read only")
        override suspend fun disableWorkflow(repo: Repo, workflowId: Long) = error("read only")
        override suspend fun createIssue(repo: Repo, title: String, body: String): String = error("read only")
        override suspend fun send(method: String, path: String, what: String, json: JSONObject?): String = error("read only")
        override suspend fun graphql(query: String, variables: JSONObject, what: String): JSONObject = error("read only")
    }

    private val sync = object : SyncInfo {
        override val busy = false; override val error: String? = null; override val snapshotTime: Long? = null
        override fun refresh() {}
    }

    private fun portfolio(): PortfolioStore = PortfolioStore(context).apply {
        open(user)
        val merged = "vardeabcd1234"
        save(Product("varde", "Varde", "Mobile command center for AI-assisted development", "Building", "High",
            "Ship release requirements and get feedback from daily use", "v0.5: missions in daily use", "Screenshot validation",
            listOf(1), focused = true, work = listOf(
                WorkItem("m1", "Offline sync for the inbox", details = "Open the inbox without a connection.", repoId = 1,
                    acceptance = "- Opens offline\n- Shows when data was saved", constraints = "No backend", createdAt = ago(9))
                    .withDelegation(merged, "vardirhq/varde", ago(6)),
                WorkItem("m2", "Group the inbox by product", details = "Let focused products lead.", repoId = 1,
                    acceptance = "- Focused products first\n- Groups survive rotation", url = "https://github.com/vardirhq/varde/issues/36")
                    .withNote(NoteKind.Failed, "Tested build: varde-debug (0.4.0-dev.61). Groups collapse on rotation.", ago(1)),
                WorkItem("d1", "Where do screenshots live?", kind = "Decision", details = "Validation needs screenshots.",
                    options = "App-private storage, shared on export\nAttach to a GitHub issue comment\nDon't keep screenshots"),
                WorkItem("d0", "Storage format for missions", kind = "Decision", options = "JSON in preferences\nRoom")
                    .decide("JSON in preferences", "Small data; backups stay simple.", ago(4)),
                WorkItem("i1", "Widget for the inbox count", kind = "Idea"),
            )))
        save(Product("sindri", "Sindri", "Game engine and asset service", "Building", "Normal", "Physics rewrite", "", "",
            listOf(2, 3)))
        save(Product("notes", "Field notes", "Notes app", "Maintaining", "High", "", "", "", listOf(4), focused = true))
    }

    private fun repositories() = RepositoryState(context) {}.apply { open(user); replace(user, this@Screenshots.repos) }

    private fun delegations() = DelegationTracker(context).apply {
        open(user)
        add(Delegation("vardeabcd1234", 1, "vardirhq/varde", "Offline sync for the inbox", ago(6), 42))
        add(Delegation("vardezzzz9999", 2, "vardirhq/sindri", "Fix asset loader leak", ago(1)))
        runBlocking { refresh({ id -> repos.firstOrNull { it.id == id } }) { github.load(it) } }
    }

    private fun inbox(repositories: RepositoryState) = AttentionInbox(CoroutineScope(Dispatchers.Unconfined)).apply {
        runBlocking {
            loadAssigned { listOf(AttentionItem("Crash when opening a large log", "vardirhq/varde", AttentionKind.AssignedIssue,
                "https://github.com/vardirhq/varde/issues/30", 1, ago(3))) to false }
        }
        startFeed(repositories.included, user) { respond(it) }
    }

    private fun shot(name: String, dark: Boolean = false, content: @Composable () -> Unit) {
        // Infinite animations (the landscape, loaders) never go idle, so time is advanced by hand.
        compose.mainClock.autoAdvance = false
        // A Surface supplies content colours, as the app's Scaffold does.
        compose.setContent { VardeTheme(dark = dark) { Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) { content() } } }
        repeat(20) { compose.mainClock.advanceTimeBy(250); org.robolectric.shadows.ShadowLooper.idleMainLooper() }
        // captureToImage waits for a redraw signal Robolectric never sends; draw the window instead.
        val view = compose.activity.window.decorView
        val image = Bitmap.createBitmap(view.width, view.height, Bitmap.Config.ARGB_8888)
        view.draw(android.graphics.Canvas(image))
        val dir = File(checkNotNull(System.getProperty("shots.dir")) { "Set SHOTS_DIR" }).also { it.mkdirs() }
        File(dir, "$name.png").outputStream().use { image.compress(Bitmap.CompressFormat.PNG, 100, it) }
    }

    private fun inboxScreen(dark: Boolean, name: String, tab: Int = 0) {
        val r = repositories(); val p = portfolio(); val d = delegations()
        val dismissed = DismissedItems(context).apply { open(user) }
        val inbox = inbox(r)
        shot(name, dark) { InboxScreen(sync, user, inbox, r, p, d, dismissed, {}, {}, { _, _ -> }, {}, { _, _ -> }, {}, github, { _, _ -> }, tab) }
    }

    @Test fun inbox() = inboxScreen(false, "01-inbox")
    @Config(qualifiers = "w320dp-h640dp-xhdpi") @Test fun inboxNarrow() = inboxScreen(false, "01-inbox-narrow")
    @Test fun inboxDark() = inboxScreen(true, "02-inbox-dark")
    @Test fun openPulls() = inboxScreen(false, "01-open-pulls", 1)
    @Test fun ci() = inboxScreen(false, "01-ci", 2)
    @Config(qualifiers = "w411dp-h2400dp-xxhdpi") @Test fun inboxFull() = inboxScreen(false, "03-inbox-full")

    private fun sampleImages(file: File) {
        ZipOutputStream(file.outputStream()).use { out ->
            for (night in listOf(false, true)) {
                out.putNextEntry(ZipEntry(if (night) "night.png" else "day.png"))
                Bitmap.createBitmap(landscapePixels(7L, night), 240, 90, Bitmap.Config.ARGB_8888).compress(Bitmap.CompressFormat.PNG, 100, out)
                out.closeEntry()
            }
        }
    }

    @Test fun gallery() {
        val file = File.createTempFile("gallery", ".zip", context.cacheDir)
        try {
            sampleImages(file)
            val archive = ImageArchive(file, imageNames(file))
            val current = parseArtifacts(respond("actions/artifacts")).single()
            shot("11-gallery") { Column { ArtifactGallery(github, varde, current, archive) } }
        } finally { file.delete() }
    }

    @Test fun validation() {
        val build = no.vardir.varde.builds.InstalledBuild(1, "varde-debug", "0.2.0", ago(0), "main", "a".repeat(40), 42)
        shot("12-validation") {
            NoteFields(true, build, varde, true, build.sha, false, CommitCheck(null, "Commit aaaaaaa contains all 2 tracked merge commits."),
                NoteKind.Passed, "Opened the inbox in airplane mode.", {}, {}, {}, {})
        }
    }

    @Test fun previews() {
        shot("01-previews") {
            val data = JSONObject(respond("actions/artifacts"))
            val items = data.getJSONArray("artifacts")
            val run = items.getJSONObject(0).getJSONObject("workflow_run").put("head_branch", "main")
            items.put(JSONObject().put("id", 3).put("name", "varde-debug").put("size_in_bytes", 24000000).put("workflow_run", run))
            no.vardir.varde.builds.BuildsPage(github, varde, data.toString(), false, "abc1234def")
        }
    }

    @Test fun products() {
        val r = repositories(); val p = portfolio(); val insights = ProductInsights(); val inbox = inbox(r)
        runBlocking { p.products.forEach { insights.refresh(it, it.repositoryIds.mapNotNull(r::find), github::load) } }
        shot("04-products") { ProductsScreen(p, insights, inbox, r, github, {}, {}) }
    }

    @Config(qualifiers = "w411dp-h4200dp-xxhdpi")
    @Test fun product() {
        val r = repositories(); val p = portfolio(); val d = delegations(); val insights = ProductInsights()
        val assistant = OnDeviceAssistant(context) { MlKitTextModel(context) }; val inbox = inbox(r)
        shot("05-product-full") { ProductScreen(p, r, inbox, d, assistant, github, insights, "varde", "m2", {}, {}, { _, _ -> }, {}) }
    }

    @Test fun productTop() {
        val r = repositories(); val p = portfolio(); val d = delegations(); val insights = ProductInsights()
        val assistant = OnDeviceAssistant(context) { MlKitTextModel(context) }; val inbox = inbox(r)
        shot("06-product-top") { ProductScreen(p, r, inbox, d, assistant, github, insights, "varde", null, {}, {}, { _, _ -> }, {}) }
    }

    @Test fun signIn() = shot("00-sign-in") { SignInContent(null, false, null, { _, _ -> }, {}) }

    @Test fun reposScreen() { val r = repositories(); shot("07-repos") { ReposScreen(sync, r) {} } }

    @Config(qualifiers = "w411dp-h1600dp-xxhdpi")
    @Test fun settings() {
        val r = repositories(); val p = portfolio()
        val assistant = OnDeviceAssistant(context) { MlKitTextModel(context) }
        shot("08-settings") { SettingsScreen(sync, user, {}, r, p, NotificationPrefs(context), {}, assistant, {}, {}, {}, {}) }
    }

    @Config(qualifiers = "w411dp-h1600dp-xxhdpi")
    @Test fun repoOverview() {
        val assistant = OnDeviceAssistant(context) { MlKitTextModel(context) }
        shot("09-repo-overview") { RepositoryWorkspace(github, delegations(), assistant, DismissedItems(context).apply { open(user) }, varde, "overview", {}, {}) }
    }

    @Config(qualifiers = "w411dp-h1600dp-xxhdpi")
    @Test fun pullRequest() {
        val assistant = OnDeviceAssistant(context) { MlKitTextModel(context) }
        shot("10-pull-request") { RepositoryWorkspace(github, delegations(), assistant, DismissedItems(context).apply { open(user) }, varde, "pull:42", {}, {}) }
    }
}
