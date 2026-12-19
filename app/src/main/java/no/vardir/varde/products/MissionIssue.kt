package no.vardir.varde.products

import org.json.JSONArray
import org.json.JSONObject
import no.vardir.varde.github.jsonText
import no.vardir.varde.github.pathPart

/*
 * A mission can be backed by a GitHub issue (docs/ISSUES.md). The issue holds what an agent reads: the title, objective,
 * acceptance criteria as checkboxes, constraints and open questions, under fixed headings. The mission keeps the rest.
 * Varde only rewrites the sections it owns; anything else in the issue body is kept as it is.
 */

/** An issue named by a work item's link. */
internal data class IssueRef(val owner: String, val name: String, val number: Int) {
    val fullName get() = "$owner/$name"
    val apiPath get() = "repos/${pathPart(owner)}/${pathPart(name)}/issues/$number"
    val url get() = "https://github.com/$owner/$name/issues/$number"
}

private val IssueUrl = Regex("""https://github\.com/([A-Za-z0-9-]{1,39})/([A-Za-z0-9._-]{1,100})/issues/([0-9]{1,9})/?""")

/** The issue a link points to; null for pull requests, other hosts and anything else. */
internal fun issueRef(url: String): IssueRef? = IssueUrl.matchEntire(url.trim())?.destructured?.let { (owner, name, number) ->
    IssueRef(owner, name, number.toInt())
}

/**
 * Reads what the person typed to name an issue: a full issue URL, `owner/name#12`, or `#12` and `12` in [defaultRepo]
 * ("owner/name"). Returns null when it names no issue.
 */
internal fun parseIssueInput(input: String, defaultRepo: String?): IssueRef? {
    val text = input.trim()
    issueRef(text)?.let { return it }
    Regex("""([A-Za-z0-9-]{1,39})/([A-Za-z0-9._-]{1,100})#([0-9]{1,9})""").matchEntire(text)?.destructured?.let { (o, n, num) ->
        return IssueRef(o, n, num.toInt())
    }
    val number = Regex("""#?([0-9]{1,9})""").matchEntire(text)?.groupValues?.get(1)?.toInt() ?: return null
    val (owner, name) = defaultRepo?.split('/')?.takeIf { it.size == 2 } ?: return null
    return IssueRef(owner, name, number).takeIf { number > 0 }
}

/** The sections Varde writes, in this order. */
internal enum class IssueField(val heading: String) {
    Objective("Objective"), Acceptance("Acceptance criteria"), Constraints("Constraints"), Questions("Open questions");

    fun of(item: WorkItem): String = when (this) {
        Objective -> item.details; Acceptance -> item.acceptance; Constraints -> item.constraints; Questions -> item.questions
    }
    fun into(item: WorkItem, value: String): WorkItem = when (this) {
        Objective -> item.copy(details = value); Acceptance -> item.copy(acceptance = value)
        Constraints -> item.copy(constraints = value); Questions -> item.copy(questions = value)
    }

    companion object {
        fun forHeading(text: String): IssueField? =
            entries.firstOrNull { it.heading.equals(text.trim().trimEnd(':').trim(), ignoreCase = true) }
    }
}

/** One part of an issue body: text before the first heading ([heading] null), or a `##`/`###` heading and what follows. */
internal data class BodyPart(val heading: String?, val headingLine: String, val text: String)

/** Splits a Markdown body at level 2 and 3 headings, ignoring anything that looks like a heading inside a code fence. */
internal fun splitIssueBody(body: String): List<BodyPart> {
    val parts = mutableListOf<BodyPart>()
    var heading: String? = null
    var headingLine = ""
    val text = StringBuilder()
    var fence: String? = null
    fun flush() {
        if (heading != null || text.isNotBlank()) parts += BodyPart(heading, headingLine, text.toString().trim('\n'))
        text.clear()
    }
    body.replace("\r\n", "\n").lines().forEach { line ->
        val trimmed = line.trimStart()
        val marker = Regex("^(`{3,}|~{3,})").find(trimmed)?.value
        if (marker != null) fence = when {
            fence == null -> marker
            marker.first() == fence.first() && marker.length >= fence.length -> null
            else -> fence
        }
        val match = if (fence == null && marker == null) Regex("^#{2,3}\\s+(.+?)\\s*#*\\s*$").find(line) else null
        if (match != null) { flush(); heading = match.groupValues[1]; headingLine = line }
        else text.append(line).append('\n')
    }
    flush()
    return parts
}

/** One acceptance criterion per line, as a Markdown task list; boxes already ticked in [ticked] stay ticked. */
internal fun checklist(acceptance: String, ticked: Set<String> = emptySet()): String =
    criteria(acceptance).joinToString("\n") { "- [${if (normalized(it) in ticked) "x" else " "}] $it" }

/** The criteria in a field, one per non-blank line, without list markers or checkboxes. */
internal fun criteria(text: String): List<String> = text.lines().map { line ->
    line.trim().replace(Regex("""^([-*+]|[0-9]{1,3}[.)])\s+"""), "").replace(Regex("""^\[[ xX]]\s*"""), "").trim()
}.filter { it.isNotBlank() }

/** Criteria ticked in an issue's acceptance section, normalized for comparison. */
internal fun tickedCriteria(section: String): Set<String> = section.lines()
    .mapNotNull { Regex("""^\s*([-*+]|[0-9]{1,3}[.)])\s+\[[xX]]\s+(.+)$""").find(it)?.groupValues?.get(2) }
    .map(::normalized).toSet()

private fun normalized(text: String) = text.trim().replace(Regex("\\s+"), " ").lowercase()

private fun sectionText(field: IssueField, item: WorkItem, ticked: Set<String>): String =
    if (field == IssueField.Acceptance) checklist(item.acceptance, ticked) else field.of(item).trim()

/** A new issue's body for [item]: its fields under fixed headings, empty ones left out. */
internal fun missionIssueBody(item: WorkItem): String = IssueField.entries.mapNotNull { field ->
    sectionText(field, item, emptySet()).takeIf { it.isNotBlank() }?.let { "## ${field.heading}\n\n$it" }
}.joinToString("\n\n")

/**
 * [current] with Varde's sections replaced by [item]'s fields. Other text keeps its place; a field missing from the issue
 * is added after the last of Varde's sections (or at the end); a field cleared in the mission removes its section.
 * Criteria ticked on GitHub stay ticked when their text is unchanged.
 */
internal fun updatedIssueBody(current: String, item: WorkItem): String {
    val parts = splitIssueBody(current)
    val ticked = parts.filter { IssueField.forHeading(it.heading.orEmpty()) == IssueField.Acceptance }.flatMap { tickedCriteria(it.text) }.toSet()
    val present = parts.mapNotNull { p -> p.heading?.let(IssueField::forHeading) }.toSet()
    val missing = IssueField.entries.filter { it !in present }
    val lastOwned = parts.indexOfLast { p -> p.heading?.let(IssueField::forHeading) != null }
    val written = mutableSetOf<IssueField>()
    val out = mutableListOf<String>()
    fun owned(field: IssueField) { if (written.add(field)) sectionText(field, item, ticked).takeIf { it.isNotBlank() }?.let {
        out += "## ${field.heading}\n\n$it" } }
    parts.forEachIndexed { index, part ->
        val field = part.heading?.let(IssueField::forHeading)
        if (field != null) owned(field)
        else out += (if (part.heading == null) part.text else part.headingLine + if (part.text.isBlank()) "" else "\n\n" + part.text).trim()
        if (index == lastOwned) missing.forEach(::owned)
    }
    if (lastOwned < 0) missing.forEach(::owned)
    return out.filter { it.isNotBlank() }.joinToString("\n\n")
}

/** The mission fields an issue body holds, by heading. A body with none of the headings yields nothing. */
internal fun issueFields(body: String): Map<IssueField, String> = splitIssueBody(body).mapNotNull { part ->
    part.heading?.let(IssueField::forHeading)?.let { field ->
        field to if (field == IssueField.Acceptance) criteria(part.text).joinToString("\n") else part.text.trim()
    }
}.toMap()

/** A pull request that mentions the issue, from its timeline. */
internal data class LinkedPull(val repository: String, val number: Int, val title: String, val state: String, val merged: Boolean, val url: String)

/** What Varde shows about a mission's issue. [synced] identifies its title and body, as [issueSyncKey] computes it. */
internal data class IssueSnapshot(
    val ref: IssueRef, val title: String, val body: String, val state: String, val stateReason: String,
    val labels: List<String>, val assignees: List<String>, val updatedAt: String, val pulls: List<LinkedPull> = emptyList(),
) {
    val synced get() = issueSyncKey(title, body)
}

/** Reads GitHub's issue response; null when it is a pull request or not an issue at all. */
internal fun parseIssueSnapshot(ref: IssueRef, raw: String): IssueSnapshot? {
    val o = runCatching { JSONObject(raw) }.getOrNull() ?: return null
    if (o.has("pull_request") || o.optInt("number") != ref.number) return null
    fun names(key: String, field: String) = (o.optJSONArray(key) ?: JSONArray()).let { a ->
        (0 until a.length()).mapNotNull { a.optJSONObject(it)?.let { x -> jsonText(x, field).takeIf(String::isNotBlank) } }
    }
    return IssueSnapshot(ref, jsonText(o, "title"), jsonText(o, "body"), jsonText(o, "state"), jsonText(o, "state_reason"),
        names("labels", "name"), names("assignees", "login"), jsonText(o, "updated_at"))
}

/** Pull requests that cross-referenced the issue, newest mention last, each once. */
internal fun parseLinkedPulls(raw: String): List<LinkedPull> {
    val events = runCatching { JSONArray(raw) }.getOrNull() ?: return emptyList()
    return (0 until events.length()).mapNotNull { i ->
        val e = events.optJSONObject(i) ?: return@mapNotNull null
        if (jsonText(e, "event") != "cross-referenced") return@mapNotNull null
        val issue = e.optJSONObject("source")?.optJSONObject("issue") ?: return@mapNotNull null
        val pull = issue.optJSONObject("pull_request") ?: return@mapNotNull null
        val repo = issue.optJSONObject("repository")?.let { jsonText(it, "full_name") }.orEmpty()
        LinkedPull(repo, issue.optInt("number"), jsonText(issue, "title"), jsonText(issue, "state"),
            jsonText(pull, "merged_at").isNotBlank(), jsonText(issue, "html_url"))
    }.filter { it.number > 0 }.associateBy { it.repository to it.number }.values.toList()
}

/** Identifies an issue's title and body as Varde last read or wrote them, so a later edit on GitHub can be noticed. */
internal fun issueSyncKey(title: String, body: String): String {
    val digest = java.security.MessageDigest.getInstance("SHA-256")
        .digest((title.trim() + "\u0000" + body.replace("\r\n", "\n").trim()).toByteArray())
    return digest.take(12).joinToString("") { "%02x".format(it) }
}

/**
 * What differs between the mission and its issue: "Title" and the headings of fields that say different things. When the
 * issue body has none of Varde's headings but the mission has fields, the result is "Sections" alone after the title.
 */
internal fun issueDifferences(item: WorkItem, issue: IssueSnapshot): List<String> {
    val fields = issueFields(issue.body)
    val title = listOfNotNull("Title".takeIf { item.title.trim() != issue.title.trim() })
    if (fields.isEmpty()) return title + listOfNotNull("Sections".takeIf { IssueField.entries.any { f -> f.of(item).isNotBlank() } })
    return title + IssueField.entries.filter { field ->
        val mine = field.of(item)
        val theirs = fields[field].orEmpty()
        if (field == IssueField.Acceptance) criteria(mine).map(::normalized) != criteria(theirs).map(::normalized)
        else normalized(mine) != normalized(theirs)
    }.map { it.heading }
}

/** Whether the issue changed on GitHub since Varde last read or wrote it. Unknown (never synced) counts as changed. */
internal fun changedOnGitHub(item: WorkItem, issue: IssueSnapshot): Boolean = item.issueSynced != issue.synced

/**
 * Takes the issue's text into the mission: the title, and each field the issue has a section for. When the body has none
 * of Varde's headings, it becomes the objective. With [onlyBlank], fields the mission already has are kept.
 */
internal fun WorkItem.adoptIssue(issue: IssueSnapshot, onlyBlank: Boolean): WorkItem {
    val fields = issueFields(issue.body).ifEmpty { if (issue.body.isBlank()) emptyMap() else mapOf(IssueField.Objective to issue.body.trim()) }
    var next = copy(url = issue.ref.url, issueSynced = issue.synced)
    if (!onlyBlank || next.title.isBlank()) next = next.copy(title = issue.title.trim().take(200))
    fields.forEach { (field, value) -> if (!onlyBlank || field.of(next).isBlank()) next = field.into(next, value) }
    return next
}
