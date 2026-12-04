package no.vardir.varde.products

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import no.vardir.varde.assist.OnDeviceAssistant
import no.vardir.varde.delegation.DelegationTracker
import no.vardir.varde.delegation.ProductHandover
import no.vardir.varde.github.GitHubApi
import no.vardir.varde.github.Repo
import no.vardir.varde.inbox.AttentionInbox
import no.vardir.varde.repository.RepositoryState
import no.vardir.varde.repository.title
import no.vardir.varde.ui.DetailTopBar
import no.vardir.varde.ui.NavRow
import no.vardir.varde.ui.Notice
import no.vardir.varde.ui.NoticeKind
import no.vardir.varde.ui.ScreenGutter
import no.vardir.varde.ui.ScreenTitle
import no.vardir.varde.ui.SectionHeader
import no.vardir.varde.ui.Tag
import no.vardir.varde.ui.VardeCard
import no.vardir.varde.ui.VardeTheme
import no.vardir.varde.ui.plural

private fun prioritySort(priority: String) = when (priority) { "High" -> 0; "Normal" -> 1; else -> 2 }

@Composable
internal fun ProductsScreen(
    portfolio: PortfolioStore, insights: ProductInsights, inbox: AttentionInbox, repositories: RepositoryState, github: GitHubApi,
    onOpen: (Product) -> Unit, onCreate: () -> Unit,
) {
    val sorted = portfolio.products.sortedWith(compareByDescending<Product> { it.focused }
        .thenBy { prioritySort(it.priority) }.thenBy { it.name.lowercase() })
    // Each card's week line; checked one product at a time, at most every ten minutes per product.
    LaunchedEffect(sorted.map { it.id to it.repositoryIds }, repositories.included) {
        for (product in sorted) insights.refresh(product, product.repositoryIds.mapNotNull { repositories.find(it) }
            .filter { it in repositories.included }, github::load)
    }
    Box(Modifier.fillMaxSize()) {
        LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(start = ScreenGutter, end = ScreenGutter, bottom = 96.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)) {
            item { ScreenTitle("Products", "Group repositories, set priorities and track next steps") }
            portfolio.error?.let { item { Notice("Portfolio unavailable", it, NoticeKind.Error) } }
            if (portfolio.products.isEmpty() && portfolio.error == null) item {
                Notice("No products yet", "A product groups related repositories with its stage, priority and next step.")
            }
            items(sorted, key = { it.id }) { product ->
                val failing = productFailing(product, inbox, repositories).size
                ProductCard(product, week = insights.weeks[product.id]?.let { weekLine(it, failing) ?: "This week: quiet" },
                    weekAlert = failing > 0) { onOpen(product) }
            }
        }
        if (portfolio.error == null) ExtendedFloatingActionButton(onClick = onCreate,
            icon = { Icon(Icons.Default.Add, contentDescription = null) }, text = { Text("New product") },
            modifier = Modifier.align(androidx.compose.ui.Alignment.BottomEnd).padding(16.dp))
    }
}

@Composable
internal fun ProductScreen(
    portfolio: PortfolioStore, repositories: RepositoryState, inbox: AttentionInbox, delegations: DelegationTracker,
    assistant: OnDeviceAssistant, github: GitHubApi, insights: ProductInsights,
    productId: String, focusItem: String? = null, onBack: () -> Unit, onEdit: () -> Unit, onOpenRepo: (Repo, String) -> Unit,
    onOpenWork: (String) -> Unit,
) {
    val product = portfolio.find(productId)
    var confirmDelete by remember { mutableStateOf(false) }
    var handover by remember { mutableStateOf<HandoverStart?>(null) }
    var menu by remember { mutableStateOf(false) }
    if (product == null) {
        Column(Modifier.fillMaxSize()) {
            DetailTopBar("Product not found", onBack)
            Notice("Product not found", "It may have been deleted.", NoticeKind.Warning, Modifier.padding(horizontal = ScreenGutter))
        }
        return
    }
    val available = product.repositoryIds.mapNotNull { id -> repositories.included.firstOrNull { it.id == id } }
    val missing = product.repositoryIds.size - available.size
    val readiness = rememberReadiness(github, available)
    handover?.let { start ->
        ProductHandover(github, inbox, repositories, delegations, assistant, product, available, start, onClose = { handover = null },
            onTracked = { d ->
                // Read the product again: it may have changed while the brief was being prepared.
                val mission = start.mission ?: return@ProductHandover
                portfolio.find(product.id)?.let { current ->
                    portfolio.save(current.copy(work = current.work.map {
                        if (it.id == mission.id) it.withDelegation(d.id, d.repository, d.createdAt) else it }))
                }
            })
    }
    if (confirmDelete) AlertDialog(onDismissRequest = { confirmDelete = false },
        title = { Text("Delete ${product.name}?") },
        text = { Text("This removes the local product, notes, and milestones. GitHub repositories are unchanged.") },
        confirmButton = { TextButton(onClick = {
            confirmDelete = false
            if (portfolio.delete(product.id)) onBack()
        }) { Text("Delete product") } },
        dismissButton = { TextButton(onClick = { confirmDelete = false }) { Text("Cancel") } })
    LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(bottom = 28.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        item {
            DetailTopBar(product.name, onBack, eyebrow = "Product", actions = {
                TextButton(onClick = onEdit, enabled = portfolio.error == null) { Text("Edit") }
                Box {
                    IconButton(onClick = { menu = true }) { Icon(Icons.Default.MoreVert, contentDescription = "More product actions") }
                    DropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
                        DropdownMenuItem(text = { Text("Delete product…") }, enabled = portfolio.error == null,
                            onClick = { menu = false; confirmDelete = true })
                    }
                }
            })
        }
        item {
            Column(Modifier.padding(horizontal = ScreenGutter), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    if (product.focused) Tag("Focused", emphasized = true)
                    Tag(product.stage)
                    Tag("${product.priority} priority")
                }
                if (product.description.isNotBlank()) Text(product.description, style = MaterialTheme.typography.bodyMedium)
            }
        }
        portfolio.error?.let { item { Notice("Portfolio unavailable", it, NoticeKind.Error, Modifier.padding(horizontal = ScreenGutter)) } }
        // What waits on you first, then the plan and the work; summaries of activity and release last, collapsed.
        item { Box(Modifier.padding(horizontal = ScreenGutter)) { NeedsYouCard(product, delegations, onOpenWork) } }
        item { Box(Modifier.padding(horizontal = ScreenGutter)) { ProductPlanCard(product) { handover = HandoverStart() } } }
        item { Box(Modifier.padding(horizontal = ScreenGutter)) { ProductWork(portfolio, github, delegations, product, available,
                focusItem) { handover = it } } }
        item { SectionHeader("Activity and release", Modifier.padding(horizontal = ScreenGutter)) }
        item { Box(Modifier.padding(horizontal = ScreenGutter)) {
            ProductThisWeek(github, insights, inbox, delegations, repositories, product, available, onOpenRepo)
        } }
        item { Box(Modifier.padding(horizontal = ScreenGutter)) {
            // Requirements are checked against the repositories whose readiness is loaded.
            val feedComplete = !inbox.feedLoading && !inbox.feedIncomplete
            val results = assessRelease(product, available.take(ReadinessRepoLimit), readiness, if (feedComplete) inbox.feedItems else null,
                delegations::find, delegations.statuses)
            ProductRelease(product, available, readiness, results, editable = portfolio.error == null,
                onSave = { checks -> portfolio.find(product.id)?.let { portfolio.save(it.copy(releaseChecks = checks)) } },
                onOpenRepo = onOpenRepo, onOpenWork = onOpenWork)
        } }
        item { Box(Modifier.padding(horizontal = ScreenGutter)) { ProductRecordCard(product, available, delegations, onOpenWork) } }
        item { SectionHeader("Repositories", Modifier.padding(horizontal = ScreenGutter)) }
        if (available.isEmpty()) item { Notice("No visible repositories linked", "Edit the product to link repositories.",
            modifier = Modifier.padding(horizontal = ScreenGutter)) }
        if (missing > 0) item { Notice("$missing linked repositories are hidden or unavailable", null, NoticeKind.Warning,
            Modifier.padding(horizontal = ScreenGutter)) }
        items(available, key = { it.id }) { repo ->
            Box(Modifier.padding(horizontal = ScreenGutter)) {
                NavRow(repo.name, repo.owner) { onOpenRepo(repo, "overview") }
            }
        }
    }
}

@Composable
internal fun ProductCard(product: Product, modifier: Modifier = Modifier, week: String? = null, weekAlert: Boolean = false, onClick: () -> Unit) {
    val open = product.work.count { !it.done }
    VardeCard(modifier, onClick = onClick) {
        Text(product.name, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            if (product.focused) Tag("Focused", emphasized = true)
            Tag(product.stage)
            Tag("${product.priority} priority")
        }
        if (product.next.isNotBlank()) Text(product.next, style = MaterialTheme.typography.bodyMedium, maxLines = 2, overflow = TextOverflow.Ellipsis)
        Text(listOfNotNull(
            if (open > 0) "$open open work items" else null,
            plural(product.repositoryIds.size, "linked repository", "linked repositories"),
        ).joinToString(" · "), color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.bodySmall)
        week?.let { Text(it, color = if (weekAlert) VardeTheme.colors.danger else MaterialTheme.colorScheme.onSurfaceVariant,
            style = MaterialTheme.typography.bodySmall) }
    }
}
