package no.vardir.varde

import android.app.Application
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import no.vardir.varde.assist.MlKitTextModel
import no.vardir.varde.assist.OnDeviceAssistant
import no.vardir.varde.delegation.DelegationTracker
import no.vardir.varde.builds.InstalledBuilds
import no.vardir.varde.github.GitHub
import no.vardir.varde.github.GitHubApi
import no.vardir.varde.github.ResponseCache
import no.vardir.varde.github.SessionGitHub
import no.vardir.varde.github.TokenStore
import no.vardir.varde.github.Unauthorized
import no.vardir.varde.inbox.assignedWork
import no.vardir.varde.inbox.AttentionInbox
import no.vardir.varde.inbox.DismissedItems
import no.vardir.varde.products.PortfolioStore
import no.vardir.varde.products.ProductInsights
import no.vardir.varde.repository.RepositoryState

/** Account-wide sync state that tab screens show and can trigger. */
internal interface SyncInfo {
    val busy: Boolean
    val error: String?
    /** Non-null when repositories come from the saved offline copy. */
    val snapshotTime: Long?
    fun refresh()
}

/**
 * Owns the GitHub session and keeps the feature state in step with it: repositories, portfolio and inbox are
 * opened for the signed-in account, refreshed together and cleared on sign-out. Screens receive only the part they use.
 */
class AppViewModel(application: Application) : AndroidViewModel(application), SyncInfo {
    private val store = TokenStore(application)
    private val client = GitHub(BuildConfig.GH_CLIENT_ID)
    private var token = store.load()
    private var job: Job? = null

    var signedIn by mutableStateOf(token != null); private set
    var user by mutableStateOf(""); private set
    /** Device-flow code to enter on GitHub while signing in. */
    var code by mutableStateOf<String?>(null); private set
    override var busy by mutableStateOf(false); private set
    override var error by mutableStateOf<String?>(null); private set

    internal val github: GitHubApi = SessionGitHub(ResponseCache.workspace(application.applicationContext), client,
            ::sessionExpired) { token?.let { user to it } }
    internal val repositories = RepositoryState(application.applicationContext, onVisibilityChanged = ::restartFeed)
    internal val portfolio = PortfolioStore(application.applicationContext)
    internal val inbox = AttentionInbox(viewModelScope)
    internal val delegations = DelegationTracker(application.applicationContext)
    internal val dismissed = DismissedItems(application.applicationContext)
    private var delegationJob: Job? = null
    internal val notifications = NotificationPrefs(application.applicationContext)
    internal val insights = ProductInsights()
    /** Optional on-device assistance; ML Kit is only touched once it has been switched on. */
    internal val assistant = OnDeviceAssistant(application.applicationContext) { MlKitTextModel(application.applicationContext) }
    private val appContext = application.applicationContext
    override val snapshotTime: Long? get() = repositories.snapshotTime

    init {
        // Older versions kept responses in preferences, where they grew without limit.
        ResponseCache.removeLegacy(application.applicationContext)
        if (signedIn) {
            val previous = repositories.lastUser()
            if (previous.isNotBlank()) {
                user = previous
                portfolio.open(previous)
                delegations.open(previous)
                dismissed.open(previous)
                repositories.open(previous, fromSnapshot = true)
            }
            refresh()
            if (notifications.enabled) BackgroundChecks.schedule(appContext)
        }
        if (assistant.enabled) viewModelScope.launch { assistant.refresh() }
    }

    internal fun setAssistance(enabled: Boolean) { viewModelScope.launch { assistant.setEnabled(enabled) } }
    internal fun downloadAssistantModel() { viewModelScope.launch { assistant.download() } }
    internal fun testAssistant() { viewModelScope.launch { assistant.test() } }

    /** Turns background checks on or off. Permission is requested by the caller before enabling. */
    internal fun setNotifications(enabled: Boolean) {
        notifications.updateEnabled(enabled)
        if (enabled && signedIn) BackgroundChecks.schedule(appContext) else BackgroundChecks.cancel(appContext)
    }

    private fun runTask(block: suspend () -> Unit) {
        if (busy) return
        busy = true; error = null
        job = viewModelScope.launch {
            try { block() }
            catch (e: CancellationException) { throw e }
            catch (_: Unauthorized) { reset(); error = "Session expired. Sign in again." }
            catch (e: Exception) { error = e.message ?: "Request failed." }
            finally { busy = false; code = null }
        }
    }

    fun signIn(privateAccess: Boolean, publicWrite: Boolean) = runTask {
        val device = client.start(privateAccess, publicWrite)
        code = device.userCode
        val access = client.authorize(device,
            onConnectionProblem = { error = "Can't reach GitHub. Check your connection; retrying until the code expires." },
            onReconnected = { error = null }
        )
        store.save(access); token = access; signedIn = true
        sync(access)
        if (notifications.enabled) BackgroundChecks.schedule(appContext)
    }

    private suspend fun sync(access: String) {
        user = client.login(access)
        portfolio.open(user)
        delegations.open(user)
        dismissed.open(user)
        repositories.open(user)
        repositories.replace(user, client.repositories(access))
        inbox.loadAssigned { client.assignedWork(access) }
        restartFeed()
        refreshDelegations()
    }

    /** Checks tracked delegations on GitHub without blocking the rest of the sync. */
    internal fun refreshDelegations() {
        if (token == null || user.isBlank()) return
        delegationJob?.cancel()
        delegationJob = viewModelScope.launch {
            delegations.retainMissionLinks(portfolio.products.flatMap { it.work }.flatMap { it.delegationIds }.toSet())
            try { delegations.refresh(repositories::find, github::load) }
            catch (e: CancellationException) { throw e }
            catch (_: Unauthorized) { reset(); error = "Session expired. Sign in again." }
        }
    }

    private fun restartFeed() {
        val access = token ?: return
        val cache = ConditionalCache(ResponseCache.conditional(appContext), client, user, access)
        inbox.startFeed(repositories.included, user, onUnauthorized = ::sessionExpired) { cache.get(it) }
    }

    override fun refresh() = runTask { token?.let { sync(it) } }
    fun cancel() { job?.cancel() }

    /** Any screen's request found the token rejected: sign out once, on the main thread. */
    private fun sessionExpired() {
        viewModelScope.launch(kotlinx.coroutines.Dispatchers.Main.immediate) {
            if (!signedIn) return@launch
            job?.cancel(); reset(); error = "Session expired. Sign in again."
        }
    }

    private fun reset() {
        BackgroundChecks.cancel(appContext); notifications.forgetAccounts(); ResponseCache.clearAll(appContext); InstalledBuilds.clear(appContext)
        delegationJob?.cancel(); inbox.clear(); insights.clear(); delegations.clear(); dismissed.clear(); repositories.clear(); portfolio.clear()
        store.clear(); token = null; signedIn = false; user = ""
    }

    fun logout() { job?.cancel(); reset(); error = null }
}
