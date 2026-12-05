package app.mgeko.reader.site

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.put
import org.jsoup.Jsoup
import org.jsoup.nodes.Element
import org.jsoup.nodes.TextNode
import java.net.URLEncoder

data class Comment(
    val id: Long,
    val author: String,
    /** Plain text with line breaks; formatting is dropped. */
    val text: String,
    /** https images embedded in the comment. */
    val images: List<String>,
    val truncated: Boolean,
    val thumb: String,
    val added: String,
    val likes: Int,
    val dislikes: Int,
    val spoiler: Boolean,
    val canDelete: Boolean,
    val canEdit: Boolean,
    val role: String,
    val replyTo: String?,
    val replyCount: Int,
    val nextReplyPage: Int?,
    val replies: List<Comment>,
    /** The comment this one answers; replies come flat from the site, in one list under their thread. */
    val parent: Long? = null,
)

@Serializable
data class RawComment(
    val id: Long = 0,
    val author: String = "",
    val data: String = "",
    @SerialName("data_truncated") val truncated: Boolean = false,
    val thumb: String = "",
    val added: String = "",
    val likes: Int = 0,
    val dislikes: Int = 0,
    val spoiler: Boolean = false,
    @SerialName("can_delete") val canDelete: Boolean = false,
    @SerialName("can_edit") val canEdit: Boolean = false,
    val role: String = "",
    @SerialName("reply_to_author") val replyTo: String? = null,
    @SerialName("reply_count") val replyCount: Int = 0,
    @SerialName("next_reply_page") val nextReplyPage: Int? = null,
    val replies: List<RawComment> = emptyList(),
    val parent: Long? = null,
    val redacted: Boolean = false,
)

/** Comment HTML as plain text (paragraphs and `<br>` become line breaks) plus its https images. */
fun commentBody(html: String): Pair<String, List<String>> {
    val images = ArrayList<String>()
    val out = StringBuilder()
    fun walk(e: Element) {
        for (n in e.childNodes()) when (n) {
            is TextNode -> out.append(n.text())
            is Element -> when (n.tagName()) {
                "br" -> out.append('\n')
                "img" -> {
                    val src = n.attr("src").let { if (it.startsWith("/")) IMG_HOST + it else it }
                    if (src.startsWith("https://")) images += src
                }
                "script", "style" -> Unit
                "p", "div", "li", "blockquote" -> { if (out.isNotEmpty() && !out.endsWith('\n')) out.append('\n'); walk(n); out.append('\n') }
                else -> walk(n)
            }
        }
    }
    walk(Jsoup.parseBodyFragment(html).body())
    return out.toString().replace(Regex("\n{3,}"), "\n\n").trim() to images
}

fun RawComment.toComment(): Comment {
    val (text, images) = if (redacted) "Removed by a moderator" to emptyList() else commentBody(data)
    return Comment(
        id, author.ifEmpty { "Anonymous" }, text, images, truncated,
        if (thumb.isEmpty() || thumb.startsWith("http")) thumb else IMG_HOST + thumb,
        added, likes, dislikes, spoiler, canDelete, canEdit, if (role == "MEMBER") "" else role, replyTo, replyCount, nextReplyPage, replies.map { it.toComment() }, parent,
    )
}

data class CommentsPage(val items: List<Comment>, val page: Int, val lastPage: Int)

@Serializable
data class Reactions(val counts: Map<String, Int> = emptyMap(), val selected: String? = null)

/** State expected after switching to `kind` (the site sometimes answers with a stale state). */
fun Reactions.after(kind: String?): Reactions {
    val c = counts.toMutableMap()
    selected?.let { c[it] = maxOf(0, (c[it] ?: 1) - 1) }
    kind?.let { c[it] = (c[it] ?: 0) + 1 }
    return Reactions(c, kind)
}

data class Notif(val id: Long, val text: String, val created: String, val location: String, val read: Boolean)

/** A notification sentence split for display: who, what they did, and on which series or chapter. */
data class NotifParts(val actor: String, val action: String, val liked: Boolean, val title: String?, val chapter: String?)

private val NOTIF_ACTION = Regex("^(.+?) (replied to your comment|liked your comment|mentioned you|disliked your comment)(?: (?:on|in) (.*))?$")

/** "bob replied to your comment on Chapter: Some Title - Chapter 28-eng-li" -> bob / replied... / Some Title / Chapter 28. */
fun notifParts(text: String): NotifParts {
    val m = NOTIF_ACTION.find(text.trim()) ?: return NotifParts("", text.trim(), false, null, null)
    val (actor, action, rest) = m.destructured
    val target = rest.removePrefix("Chapter:").removePrefix("Manga:").trim()
    val at = target.lastIndexOf(" - Chapter ")
    val title = (if (at > 0) target.substring(0, at) else target).trim().ifEmpty { null }
    val chapter = if (at > 0) target.substring(at + 3).replace(Regex("-eng-li$|-[a-z]{2,3}-li$"), "").trim() else null
    return NotifParts(actor, action, action.startsWith("liked"), title, chapter)
}

/** "1 month, 4 weeks ago" -> "1 month ago": the largest unit is enough in a list. */
fun shortAge(created: String): String {
    val first = created.substringBefore(",").trim()
    return if (first.isEmpty() || first.endsWith("ago") || first == created.trim()) first else "$first ago"
}

val REACTIONS = listOf("like" to "👍", "angry" to "😠", "funny" to "😂")

/** Comments, chapter reactions and account notifications of the site. `location` is a series comment key or a chapter id. */
class Comments(private val http: Http) {
    @Serializable private data class ListResponse(val comments: List<RawComment> = emptyList(), @SerialName("current_page") val page: Int = 1, @SerialName("last_page") val lastPage: Int = 1)
    @Serializable private data class RepliesResponse(val replies: List<RawComment> = emptyList(), @SerialName("current_page") val page: Int = 1, @SerialName("last_page") val lastPage: Int = 1)
    @Serializable private data class FullResponse(val comment: RawComment)
    @Serializable private data class RawNotif(
        val id: Long = 0,
        @SerialName("notification_text") val text: String = "",
        @SerialName("notification_created") val created: String = "",
        @SerialName("notification_location") val location: String = "",
        @SerialName("is_read") val read: Boolean = false,
    )
    @Serializable private data class NotifResponse(val notifications: List<RawNotif> = emptyList(), @SerialName("has_next") val hasNext: Boolean = false)

    private fun q(vararg p: Pair<String, String>) = p.joinToString("&") { (k, v) -> k + "=" + URLEncoder.encode(v, "UTF-8") }

    suspend fun list(location: String, page: Int = 1, sort: String = "top"): CommentsPage {
        val d = SiteJson.decodeFromString<ListResponse>(http.getText("/cmt/get/comments/?" + q("mode" to "preview", "inline_replies" to "1", "page" to "$page", "slug" to location, "sort" to sort), fresh = true))
        return CommentsPage(d.comments.map { it.toComment() }, d.page, d.lastPage)
    }

    /** Replies of a thread and the next page to ask for, if any. */
    suspend fun replies(location: String, rootId: Long, page: Int): Pair<List<Comment>, Int?> {
        val d = SiteJson.decodeFromString<RepliesResponse>(http.getText("/cmt/get/comments/?" + q("mode" to "replies", "slug" to location, "root_id" to "$rootId", "page" to "$page"), fresh = true))
        return d.replies.map { it.toComment() } to (if (d.page < d.lastPage) d.page + 1 else null)
    }

    suspend fun full(location: String, id: Long): Comment =
        SiteJson.decodeFromString<FullResponse>(http.getText("/cmt/get/comments/?" + q("mode" to "full", "slug" to location, "comment_id" to "$id"), fresh = true)).comment.toComment()

    private suspend fun post(path: String, form: Map<String, String>): JsonObject {
        val (status, text) = http.postForm(path, form)
        val d = runCatching { SiteJson.parseToJsonElement(text).jsonObject }.getOrNull() ?: throw IllegalStateException(if (status >= 400) "Server error ($status)" else "Unexpected response from mgeko.")
        fun s(k: String) = (d[k] as? JsonPrimitive)?.takeIf { it !is JsonNull }?.content
        ERRORS[s("code") ?: s("status")]?.let { throw IllegalStateException(it) }
        if (s("status") in setOf("error", "banned", "muted")) throw IllegalStateException(s("message") ?: "Action refused by mgeko.")
        return d
    }

    suspend fun add(location: String, text: String, spoiler: Boolean, replyTo: Long? = null): Comment? {
        val form = buildMap { put("comment", text); put("location", location); put("spoiler", spoiler.toString()); replyTo?.let { put("reply_id", it.toString()) } }
        val d = post(if (replyTo != null) "/cmt/new/reply/" else "/cmt/new/comment/", form)
        return if (d.containsKey("id")) runCatching { SiteJson.decodeFromJsonElement(RawComment.serializer(), d).toComment() }.getOrNull() else null
    }

    /** Returns likes, dislikes and whether the vote is now set. */
    suspend fun vote(id: Long, up: Boolean): Triple<Int, Int, Boolean> {
        val d = post(if (up) "/cmt/add/comment/like/" else "/cmt/add/comment/dislike/", mapOf("comment_id" to "$id"))
        fun n(k: String) = (d[k] as? JsonPrimitive)?.content?.toIntOrNull() ?: 0
        return Triple(n("likes"), n("dislikes"), (d["status"] as? JsonPrimitive)?.content == "added")
    }

    suspend fun delete(id: Long) {
        post("/cmt/delete/comment/", mapOf("comment_id" to "$id"))
    }

    suspend fun edit(id: Long, text: String) {
        val d = post("/cmt/edit/comment/", mapOf("comment_id" to "$id", "comment_data" to text))
        if ((d["status"] as? JsonPrimitive)?.content != "success") throw IllegalStateException("Could not edit the comment.")
    }

    suspend fun reactions(chapterNum: Long): Reactions = SiteJson.decodeFromString(http.getText("/cmt/chapters/$chapterNum/reactions/", fresh = true))

    suspend fun react(chapterNum: Long, kind: String?) {
        val (status, _) = http.postJson("/cmt/chapters/$chapterNum/reactions/", buildJsonObject { put("reaction", kind) }.toString())
        if (status == 401 || status == 403) throw IllegalStateException("Sign in to react.")
        if (status >= 400) throw IllegalStateException("Server error ($status)")
    }

    suspend fun notifications(page: Int = 1): Pair<List<Notif>, Boolean> {
        val d = SiteJson.decodeFromString<NotifResponse>(http.getText("/cmt/get/notifications/?page=$page", fresh = true))
        return d.notifications.map { Notif(it.id, Jsoup.parse(it.text).text(), it.created, it.location, it.read) } to d.hasNext
    }

    suspend fun readNotification(id: Long) = http.postJson("/cmt/notifications/read/", buildJsonObject { put("id", id) }.toString())
    suspend fun deleteNotification(id: Long) = http.postJson("/cmt/notifications/delete/", buildJsonObject { put("id", id) }.toString())
    suspend fun readAllNotifications() = http.postJson("/cmt/notifications/read/all/", "{}")

    private companion object {
        val ERRORS = mapOf(
            "not_logged_in" to "Sign in to do that.",
            "account_too_new" to "Your mgeko account must be more than 7 days old to comment or vote.",
            "links_not_allowed" to "Links are not allowed in comments.",
            "cooldown" to "Please wait a few seconds before commenting again.",
            "duplicate" to "You already posted this comment.",
            "spam_limit" to "Too many comments, try again later.",
        )
    }
}

/** The replies of a thread in reading order, each under the comment it answers, with its nesting level (1 = answers the thread). */
fun threadOrder(root: Comment): List<Pair<Comment, Int>> {
    val ids = root.replies.mapTo(HashSet()) { it.id }
    val under = root.replies.groupBy { r -> r.parent?.takeIf { it in ids && it != r.id } ?: root.id }
    val out = ArrayList<Pair<Comment, Int>>(root.replies.size)
    val seen = HashSet<Long>()
    fun walk(id: Long, depth: Int) {
        for (r in under[id].orEmpty()) if (seen.add(r.id)) {
            out += r to depth
            walk(r.id, depth + 1)
        }
    }
    walk(root.id, 1)
    // A loop in the site's data would leave replies out: they go at the end.
    for (r in root.replies) if (seen.add(r.id)) out += r to 1
    return out
}
