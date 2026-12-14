package app.plait.listen

import android.content.ContentResolver
import android.net.Uri
import android.util.Xml
import java.io.IOException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

internal suspend fun loadOpml(resolver: ContentResolver, uri: Uri): List<OpmlSubscription> =
    withContext(Dispatchers.IO) {
        val bytes = resolver.openInputStream(uri)?.use { it.readPodcastBytes() } ?: throw IOException("Could not open OPML")
        readOpml(podcastXml(bytes))
    }

internal suspend fun exportOpml(resolver: ContentResolver, uri: Uri, shows: List<PodcastShow>) =
    withContext(Dispatchers.IO) {
        val stream = resolver.openOutputStream(uri, "wt") ?: throw IOException("Could not write OPML")
        stream.use {
            val xml = Xml.newSerializer()
            xml.setOutput(it, "UTF-8")
            xml.startDocument("UTF-8", true)
            xml.startTag(null, "opml").attribute(null, "version", "2.0")
            xml.startTag(null, "head").startTag(null, "title").text("Plait Listen subscriptions")
                .endTag(null, "title").endTag(null, "head")
            xml.startTag(null, "body")
            for (show in shows) {
                xml.startTag(null, "outline").attribute(null, "type", "rss").attribute(null, "text", show.title)
                    .attribute(null, "title", show.title).attribute(null, "xmlUrl", show.feedUrl).endTag(null, "outline")
            }
            xml.endTag(null, "body").endTag(null, "opml")
            xml.endDocument()
        }
    }
