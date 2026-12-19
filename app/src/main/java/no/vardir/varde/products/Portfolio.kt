package no.vardir.varde.products

import org.json.JSONArray
import org.json.JSONObject
import no.vardir.varde.inbox.AttentionItem
import no.vardir.varde.repository.title

/**
 * A product's unit of work. A Task is a mission: besides its objective ([details]) it can carry acceptance criteria,
 * constraints, open questions, a target repository, the delegations made for it and a dated history. A Decision holds
 * a question that needs human judgment ([details]), the [options] considered, and once decided, the [decision] taken;
 * the rationale is kept in [log]. See Missions.kt.
 */
internal data class WorkItem(
    val id: String,
    val title: String,
    val kind: String = "Task",
    val details: String = "",
    val url: String = "",
    val done: Boolean = false,
    val repoId: Long? = null,
    val acceptance: String = "",
    val constraints: String = "",
    val questions: String = "",
    val delegationIds: List<String> = emptyList(),
    val options: String = "",
    val decision: String = "",
    val log: List<WorkNote> = emptyList(),
    val createdAt: String = "",
    /** For a mission backed by the issue in [url]: its title and body as Varde last read or wrote them (see issueSyncKey). */
    val issueSynced: String = "",
)

internal val WorkKinds = listOf("Task", "Decision", "Idea", "Milestone")

internal data class Product(
    val id: String,
    val name: String,
    val description: String = "",
    val stage: String = "Exploring",
    val priority: String = "Normal",
    val next: String = "",
    val milestones: String = "",
    val ideas: String = "",
    val repositoryIds: List<Long> = emptyList(),
    val focused: Boolean = false,
    val work: List<WorkItem> = emptyList(),
    /** The requirements its release readiness checks; null means [DefaultReleaseChecks]. */
    val releaseChecks: Set<ReleaseCheck>? = null,
)

internal fun encodeProducts(products: List<Product>): String {
    val array = JSONArray()
    products.forEach { p ->
        val ids = JSONArray()
        p.repositoryIds.distinct().forEach { ids.put(it) }
        val work = JSONArray()
        p.work.forEach { w -> work.put(encodeWorkItem(w)) }
        array.put(JSONObject().put("work", work).put("id", p.id).put("name", p.name).put("description", p.description)
            .put("stage", p.stage).put("priority", p.priority).put("next", p.next)
            .put("milestones", p.milestones).put("ideas", p.ideas).put("repositories", ids).put("focused", p.focused)
            .put("releaseChecks", p.releaseChecks?.let { checks -> JSONArray().apply { checks.forEach { put(it.name) } } } ?: JSONObject.NULL))
    }
    return JSONObject().put("version", 4).put("products", array).toString()
}

internal fun decodeProducts(raw: String): List<Product> {
    val root = JSONObject(raw)
    require(root.getInt("version") in 1..4) { "Unsupported portfolio version" }
    val array = root.getJSONArray("products")
    val products = (0 until array.length()).map { index ->
        val p = array.getJSONObject(index)
        val ids = p.optJSONArray("repositories") ?: JSONArray()
        val work = p.optJSONArray("work") ?: JSONArray()
        val items = (0 until work.length()).map { i -> decodeWorkItem(work.getJSONObject(i)) }
        require(items.all { it.id.isNotBlank() && it.title.isNotBlank() && it.kind in WorkKinds } &&
            items.map { it.id }.distinct().size == items.size) { "Invalid work items" }
        Product(
            id = p.getString("id"), name = p.getString("name"),
            description = p.optString("description", ""), stage = p.optString("stage", "Exploring"),
            priority = p.optString("priority", "Normal"), next = p.optString("next", ""),
            milestones = p.optString("milestones", ""), ideas = p.optString("ideas", ""),
            repositoryIds = (0 until ids.length()).map { ids.getLong(it) }.distinct(),
            focused = p.optBoolean("focused", false), work = items,
            // Names this version doesn't know (from a newer Varde) are skipped rather than failing the whole portfolio.
            releaseChecks = p.optJSONArray("releaseChecks")?.let { a ->
                (0 until a.length()).mapNotNull { i -> ReleaseCheck.entries.firstOrNull { it.name == a.optString(i) } }.toSet() },
        )
    }
    require(products.all { it.id.isNotBlank() && it.name.isNotBlank() } &&
        products.map { it.id }.distinct().size == products.size) { "Invalid portfolio data" }
    return products
}

internal fun moveRepository(ids: List<Long>, index: Int, delta: Int): List<Long> {
    val target = index + delta
    if (index !in ids.indices || target !in ids.indices) return ids
    return ids.toMutableList().also { it[index] = ids[target]; it[target] = ids[index] }
}

internal fun productAttention(product: Product, items: List<AttentionItem>, excluded: Set<Long>): List<AttentionItem> =
    items.filter { it.repositoryId in product.repositoryIds && it.repositoryId !in excluded }
