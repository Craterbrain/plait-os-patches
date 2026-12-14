package app.plait.listen

import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import app.plait.design.*
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch

@Composable
internal fun BookPage(
    book: Audiobook, modifier: Modifier,
    chapter: (Chapter) -> Unit, bookmarks: List<Chapter> = emptyList(), download: Int? = null,
) {
    LazyColumn(modifier, contentPadding = PaddingValues(start = 12.dp, top = 12.dp, end = 12.dp, bottom = 12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        item {
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                CoverArt(book.artUri, size = 84.dp, fallbackIcon = PlaitIcon.Book, embeddedAudio = true)
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Text(book.title, style = MaterialTheme.typography.titleLarge)
                    book.author?.let { Text(it, style = MaterialTheme.typography.bodyMedium) }
                    if (book.serverKey != null) Text(book.source, style = MaterialTheme.typography.bodySmall)
                    book.series?.let { Text(it, style = MaterialTheme.typography.bodyMedium) }
                    book.narrator?.let { Text("Narrated by $it", style = MaterialTheme.typography.bodyMedium) }
                }
            }
        }
        if (download != null) item { StateChip("Downloading · $download%", Tone.Neutral) }
        if (bookmarks.isNotEmpty()) item { SectionLabel("Bookmarks") }
        chapterRows(bookmarks, partDurations = book.parts.map { it.duration }, seek = chapter)
        if (book.chapters.isNotEmpty()) item { SectionLabel("Chapters") }
        chapterRows(book.chapters, partDurations = book.parts.map { it.duration }, seek = chapter)
    }
}

@Composable
internal fun BookCoverSheet(
    book: Audiobook, dismiss: () -> Unit, saveToFile: ((String) -> Unit)?,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val client = remember(context) { AppleClient(context) }
    var ebooks by remember { mutableStateOf(false) }
    var found by remember { mutableStateOf<List<AppleCandidate>?>(null) }
    var searchError by remember { mutableStateOf(false) }
    var busy by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    fun act(action: suspend () -> Unit) {
        if (busy) return
        busy = true
        error = null
        scope.launch {
            try {
                action()
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                error = "Couldn’t use that cover"
            } finally {
                busy = false
            }
        }
    }
    fun choose(uri: Uri, embedded: Boolean) = act {
        val file = BookCoverStore.image(context, uri, embedded)
        BookCoverStore.select(context, book.id, file.absolutePath, apple = false)
    }
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.PickVisualMedia()) { uri ->
        if (uri != null) choose(uri, false)
    }
    LaunchedEffect(book.id, ebooks) {
        val terms = listOfNotNull(book.title, book.author).joinToString(" ")
        found = null
        searchError = false
        try {
            found = client.search(if (ebooks) AppleEntity.Ebook else AppleEntity.Book, terms)
                .filter { it.image != null }.distinctBy { it.image }
            if (!ebooks && found.isNullOrEmpty()) ebooks = true
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            searchError = true
        }
    }
    PlaitScrollSheet(dismiss, title = "Find cover") {
        SettingsGroup(sidePadding = 0.dp) {
            row {
                SettingsRow("Choose image", icon = PlaitIcon.Folder, onClick = if (busy) null else ({
                    picker.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly))
                }))
            }
            book.embeddedArt?.let { uri -> row {
                SettingsRow("Use embedded cover", onClick = if (busy) null else ({ choose(uri, true) }))
            } }
            book.folderArt?.let { uri -> row {
                SettingsRow("Use folder image", onClick = if (busy) null else ({ choose(uri, false) }))
            } }
            if (book.coverSelection.custom != null || book.coverSelection.apple != null) row {
                SettingsRow("Remove custom cover", onClick = if (busy) null else ({ BookCoverStore.remove(context, book.id) }),
                    chevron = false)
            }
            if (saveToFile != null && book.artUri != null) row {
                SettingsRow("Save to file", icon = PlaitIcon.Edit, onClick = if (busy) null else ({
                    act {
                        val path = book.selectedCoverPath ?: BookCoverStore.image(context,
                            requireNotNull(book.artUri), embedded = book.artUri == book.embeddedArt).absolutePath
                        saveToFile(path)
                    }
                }))
            }
        }
        if (!ebooks) PlaitActionChip("Search ebooks", { ebooks = true })
        error?.let { message -> NoticeCard(Tone.Danger) { Text(message, Modifier.padding(12.dp)) } }
        if (busy || found == null && !searchError) PlaitSpinner(Modifier.size(24.dp))
        if (searchError) Text("Couldn’t search Apple for covers")
        val results = found
        if (results?.isEmpty() == true) Text("No covers found")
        results.orEmpty().chunked(2).forEach { row ->
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                row.forEach { candidate ->
                    val cover by produceState<Uri?>(null, candidate.image) {
                        value = PodcastArtwork.apple(context, candidate.image)?.let(Uri::fromFile)
                    }
                    Column(Modifier.weight(1f).clickable(enabled = !busy && cover != null) {
                        act {
                            val cached = PodcastArtwork.apple(context, candidate.image) ?: throw java.io.IOException("Cover unavailable")
                            BookCoverStore.select(context, book.id, cached.absolutePath, apple = true)
                        }
                    }) {
                        CoverArt(cover, Modifier.fillMaxWidth().aspectRatio(1f), size = null, px = 600, fallbackIcon = PlaitIcon.Book)
                        Text(candidate.metadata.title.orEmpty(), maxLines = 2, overflow = TextOverflow.Ellipsis,
                            style = MaterialTheme.typography.titleSmall)
                        candidate.metadata.artist?.let {
                            Text(it, maxLines = 1, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.bodyMedium)
                        }
                    }
                }
                if (row.size == 1) Spacer(Modifier.weight(1f))
            }
        }
    }
}
