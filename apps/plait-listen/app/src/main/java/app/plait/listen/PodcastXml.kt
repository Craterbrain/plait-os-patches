package app.plait.listen

import java.io.IOException
import java.net.URI
import java.time.Instant
import java.time.OffsetDateTime
import java.time.ZonedDateTime
import java.time.format.DateTimeFormatter
import java.util.Locale
import org.xmlpull.v1.XmlPullParser

internal data class FeedEpisode(
    val key: String,
    val title: String,
    val audioUrl: String,
    val notes: String,
    val published: Long?,
    val duration: Long?,
    val number: Int?,
    val season: Int?,
    val explicit: Boolean?,
    val image: String?,
    val chaptersUrl: String? = null,
)

internal data class PodcastFeed(
    val title: String,
    val author: String?,
    val image: String?,
    val episodes: List<FeedEpisode>,
)

internal data class OpmlSubscription(val url: String, val title: String?)

internal fun httpUrl(value: String?, base: String? = null): String? {
    val text = value?.trim()?.takeIf { it.length in 1..8192 } ?: return null
    return try {
        val reference = URI(text.replace(" ", "%20"))
        val url = (if (base == null) reference else URI(base).resolve(reference)).normalize()
        if (url.scheme?.lowercase(Locale.ROOT) !in setOf("http", "https") || url.host.isNullOrEmpty() ||
            url.userInfo != null || url.port !in -1..65535
        ) null else url.toASCIIString().substringBefore('#')
    } catch (_: IllegalArgumentException) {
        null
    } catch (_: java.net.URISyntaxException) {
        null
    }
}

internal fun readPodcastFeed(parser: XmlPullParser, source: String, youtube: Boolean = false): PodcastFeed {
    parser.toRoot()
    val rootBase = parser.base(source)
    return when {
        parser.name == "rss" -> {
            var feed: PodcastFeed? = null
            parser.elements { if (name == "channel") feed = readChannel(base(rootBase), atom = false) }
            feed ?: throw IOException("RSS feed has no channel")
        }
        parser.name == "feed" && parser.namespace in setOf("", ATOM) -> parser.readChannel(rootBase, atom = true, youtube = youtube)
        else -> throw IOException("Unsupported podcast feed")
    }
}

private fun XmlPullParser.readChannel(base: String, atom: Boolean, youtube: Boolean = false): PodcastFeed {
    var title: String? = null
    var author: String? = null
    var image: String? = null
    val episodes = linkedMapOf<String, FeedEpisode>()
    elements {
        val elementBase = base(base)
        val isItunes = namespace == ITUNES
        when {
            name == "title" && !isItunes -> title = content().clean()
            name == "author" && isItunes -> author = content().clean() ?: author
            name == "author" && atom -> elements { if (name == "name") author = content().clean() ?: author }
            name == "creator" && namespace == DC -> author = content().clean() ?: author
            name == "image" && isItunes -> image = httpUrl(getAttributeValue(null, "href"), elementBase) ?: image
            name in setOf("logo", "icon") && atom -> image = image ?: httpUrl(content(), elementBase)
            name == "image" && !atom -> elements {
                if (name == "url") image = image ?: httpUrl(content(), base(elementBase))
            }
            name == (if (atom) "entry" else "item") -> if (episodes.size < MAX_EPISODES) {
                val episode = readEpisode(elementBase, atom, youtube)
                if (episode != null) episodes.putIfAbsent(episode.key, episode)
            }
        }
    }
    return PodcastFeed(title ?: "Untitled podcast", author, image, episodes.values.toList())
}

private fun XmlPullParser.readEpisode(base: String, atom: Boolean, youtube: Boolean): FeedEpisode? {
    var guid: String? = null
    var title: String? = null
    var audio: String? = null
    var description: String? = null
    var fullNotes: String? = null
    var published: Long? = null
    var updated: Long? = null
    var duration: Long? = null
    var number: Int? = null
    var season: Int? = null
    var explicit: Boolean? = null
    var image: String? = null
    var chaptersUrl: String? = null
    elements {
        val elementBase = base(base)
        when {
            namespace == "https://podcastindex.org/namespace/1.0" && name == "chapters" &&
                getAttributeValue(null, "type")?.substringBefore(';')?.trim().equals(PODCAST_CHAPTERS_MIME, ignoreCase = true) ->
                if (chaptersUrl == null) chaptersUrl = httpUrl(getAttributeValue(null, "url"), elementBase)
            youtube && atom && namespace == "http://www.youtube.com/xml/schemas/2015" && name == "videoId" -> {
                content().trim().takeIf(youtubeVideoPattern::matches)?.let { audio = "https://www.youtube.com/watch?v=$it" }
            }
            namespace == ITUNES -> when (name) {
                "duration" -> duration = parsePodcastDuration(content())
                "episode" -> number = content().trim().toIntOrNull()?.takeIf { it > 0 }
                "season" -> season = content().trim().toIntOrNull()?.takeIf { it > 0 }
                "explicit" -> explicit = when (content().trim().lowercase(Locale.ROOT)) {
                    "yes", "true", "explicit" -> true
                    "no", "false", "clean" -> false
                    else -> null
                }
                "image" -> image = httpUrl(getAttributeValue(null, "href"), elementBase)
                "summary" -> description = description ?: content()
            }
            name == "title" -> title = content().clean()
            name == (if (atom) "id" else "guid") -> guid = content().clean()
            name == "description" || atom && name == "summary" -> description = content(html = true, linkBase = elementBase)
            name == "encoded" && namespace == RSS_CONTENT || atom && name == "content" ->
                fullNotes = content(html = true, linkBase = elementBase)
            name == "pubDate" || name == "published" || namespace == DC && name == "date" -> published = feedDate(content())
            name == "updated" -> updated = feedDate(content())
            name == "enclosure" && !atom || name == "link" && atom && getAttributeValue(null, "rel") == "enclosure" -> {
                val type = getAttributeValue(null, "type")?.lowercase(Locale.ROOT)
                if (audio == null && (type.isNullOrBlank() || type.startsWith("audio/") || type == "application/octet-stream")) {
                    audio = httpUrl(getAttributeValue(null, if (atom) "href" else "url"), elementBase)
                }
            }
        }
    }
    val url = audio ?: return null
    return FeedEpisode(
        guid?.let { "guid:$it" } ?: "url:$url",
        title ?: "Untitled episode", url, (fullNotes?.takeIf(String::isNotBlank) ?: description).orEmpty(),
        published ?: updated, duration, number, season, explicit, image, chaptersUrl,
    )
}

internal fun parsePodcastDuration(value: String): Long? {
    val parts = value.trim().split(':')
    if (parts.size !in 1..3) return null
    var seconds = 0.0
    for ((index, part) in parts.withIndex()) {
        val amount = part.toDoubleOrNull() ?: return null
        if (!amount.isFinite() || amount < 0 || index < parts.lastIndex && amount % 1 != 0.0 ||
            index > 0 && amount >= 60
        ) return null
        seconds = seconds * 60 + amount
    }
    return (seconds * 1_000).takeIf { it <= Long.MAX_VALUE.toDouble() }?.toLong()
}

private fun feedDate(value: String): Long? {
    val text = value.trim()
    val formats = listOf(
        { Instant.parse(text) },
        { OffsetDateTime.parse(text).toInstant() },
        { ZonedDateTime.parse(text, DateTimeFormatter.RFC_1123_DATE_TIME).toInstant() },
    )
    return formats.firstNotNullOfOrNull { parse -> runCatching { parse().toEpochMilli() }.getOrNull() }
}

internal fun readOpml(parser: XmlPullParser): List<OpmlSubscription> {
    parser.toRoot()
    if (!parser.name.equals("opml", ignoreCase = true)) throw IOException("Expected an OPML file")
    val subscriptions = linkedMapOf<String, OpmlSubscription>()
    while (parser.next() != XmlPullParser.END_DOCUMENT) {
        if (parser.eventType != XmlPullParser.START_TAG || !parser.name.equals("outline", ignoreCase = true)) continue
        val url = httpUrl(parser.getAttributeValue(null, "xmlUrl")) ?: continue
        val title = parser.getAttributeValue(null, "title") ?: parser.getAttributeValue(null, "text")
        subscriptions.putIfAbsent(url, OpmlSubscription(url, title))
        if (subscriptions.size >= MAX_EPISODES) break
    }
    return subscriptions.values.toList()
}

private fun XmlPullParser.toRoot() {
    while (eventType != XmlPullParser.START_TAG) {
        if (next() == XmlPullParser.END_DOCUMENT) throw IOException("Empty XML document")
    }
}

/** Calls the handler on each direct child, skipping any fields the handler leaves unread. */
private inline fun XmlPullParser.elements(read: XmlPullParser.() -> Unit) {
    val parent = depth
    while (true) {
        when (next()) {
            XmlPullParser.END_DOCUMENT -> throw IOException("Incomplete XML document")
            XmlPullParser.END_TAG -> if (depth == parent) return
            XmlPullParser.START_TAG -> if (depth == parent + 1) read()
        }
    }
}

private fun XmlPullParser.content(html: Boolean = false, linkBase: String? = null): String {
    val start = depth
    val output = StringBuilder()
    while (true) {
        when (next()) {
            XmlPullParser.END_DOCUMENT -> throw IOException("Incomplete XML text")
            XmlPullParser.TEXT -> if (output.length < MAX_TEXT) output.append(text.take(MAX_TEXT - output.length))
            XmlPullParser.START_TAG -> if (html && output.length < MAX_TEXT) {
                if (name in INLINE_TAGS) output.append('<').append(name).append('>')
                if (name == "a") {
                    val href = httpUrl(getAttributeValue(null, "href"), linkBase)
                    if (href != null) output.append("<a href=\"").append(escapeXml(href)).append("\">")
                }
            }
            XmlPullParser.END_TAG -> {
                if (depth == start) return output.toString()
                if (html && output.length < MAX_TEXT && (name in INLINE_TAGS || name == "a")) {
                    output.append("</").append(name).append('>')
                }
            }
        }
    }
}

private fun XmlPullParser.base(parent: String) = httpUrl(getAttributeValue(XML_NS, "base"), parent) ?: parent
private fun String.clean() = trim().takeIf(String::isNotEmpty)

internal fun escapeXml(value: String) = value.replace("&", "&amp;").replace("<", "&lt;")
    .replace(">", "&gt;").replace("\"", "&quot;").replace("'", "&apos;")

private const val ATOM = "http://www.w3.org/2005/Atom"
private const val ITUNES = "http://www.itunes.com/dtds/podcast-1.0.dtd"
private const val DC = "http://purl.org/dc/elements/1.1/"
private const val RSS_CONTENT = "http://purl.org/rss/1.0/modules/content/"
private const val XML_NS = "http://www.w3.org/XML/1998/namespace"
private const val MAX_TEXT = 128_000
private const val MAX_EPISODES = 5_000
private val INLINE_TAGS = setOf("p", "div", "br", "ul", "ol", "li", "blockquote")
