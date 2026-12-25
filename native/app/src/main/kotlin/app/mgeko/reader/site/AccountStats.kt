package app.mgeko.reader.site

import org.jsoup.nodes.Document

// Only pair explicitly labelled numbers. Never display arbitrary profile text, form fields or scripts.
internal fun accountStats(doc: Document): Map<String, String> {
    val result = linkedMapOf<String, String>()
    val labels = setOf(
        "xp", "experience", "level", "rank", "points", "comments", "replies", "likes", "likes received",
        "reviews", "bookmarks", "ratings", "chapters read", "series read", "manga read", "reading streak",
        "days active", "reading time", "total xp", "total comments", "total bookmarks", "total chapters read",
    )
    val number = Regex("""#?\d[\d,. ]*(?:[kmb]|xp|days?|hours?|minutes?|h|m)?""", RegexOption.IGNORE_CASE)
    fun add(label: String, value: String) {
        val key = label.trim().removeSuffix(":").lowercase()
        if (key in labels && value.length <= 24 && number.matches(value)) {
            result[if (key.endsWith("xp")) key.uppercase() else key.replaceFirstChar { it.uppercase() }] = value
        }
    }
    for (row in doc.select(".stat, .stat-card, .stat-item, .profile-stat, .stats > *, .profile-stats > *, [data-stat], tr, dt")) {
        if (row.tagName() == "dt") {
            val next = row.nextElementSibling()
            if (next?.tagName() == "dd") add(txt(row), txt(next))
            continue
        }
        val label = txt(row.selectFirst(".label, .stat-label, small, th")).ifBlank { row.attr("data-stat").replace('_', ' ') }
        val value = txt(row.selectFirst(".value, .stat-value, strong, b, td")).ifBlank { txt(row) }
        add(label, value)
        if (row.childrenSize() == 2) {
            add(txt(row.child(0)), txt(row.child(1)))
            add(txt(row.child(1)), txt(row.child(0)))
        }
    }
    return result
}
