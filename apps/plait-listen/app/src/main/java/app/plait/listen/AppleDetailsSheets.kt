package app.plait.listen

import android.net.Uri
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import app.plait.design.*
import java.util.Locale
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

internal data class DetailsTarget(
    val entity: AppleEntity,
    val heading: String,
    val query: String,
    val sources: List<DetailsSource>,
    val before: List<TrackMetadata>,
    val cover: Uri?,
    val allowFileSave: Boolean = true,
) {
    companion object {
        fun song(track: Track) = DetailsTarget(
            AppleEntity.Song, track.title, searchTerms(track.artist, track.title),
            listOf(track.detailsSource), listOf(track.metadata), track.coverUri,
        )

        fun album(album: Album) = DetailsTarget(
            AppleEntity.Album, album.title, searchTerms(album.artist, album.title),
            album.tracks.map(Track::detailsSource), album.tracks.map(Track::metadata), album.artUri,
        )

        fun book(book: Audiobook) = DetailsTarget(
            AppleEntity.Book, book.title, searchTerms(book.title, book.author),
            listOf(book.detailsSource), listOf(book.metadata), book.artUri, allowFileSave = book.parts.size == 1,
        )

        private fun searchTerms(vararg parts: String?) =
            parts.filterNotNull().filter(String::isNotBlank).joinToString(" ")
    }
}

@Composable
internal fun FindDetailsSheets(
    target: DetailsTarget,
    files: List<MediaFingerprint>,
    dismiss: () -> Unit,
    applied: (Int, List<AudioSaveTarget>) -> Unit,
) {
    val context = LocalContext.current
    val apple = remember(context, target) { AppleClient(context) }
    val scope = rememberCoroutineScope()
    var attempts by remember { mutableIntStateOf(0) }
    var results by remember { mutableStateOf<List<AppleCandidate>?>(null) }
    var chosen by remember { mutableStateOf<AppleCandidate?>(null) }
    var error by remember { mutableStateOf<String?>(null) }
    LaunchedEffect(target, attempts) {
        results = null
        error = null
        try {
            results = apple.search(target.entity, target.query)
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            error = "Couldn’t search Apple for details."
        }
    }

    val candidate = chosen
    if (candidate == null) {
        PlaitSheet(dismiss, title = "Find details") {
            val found = results
            when {
                error != null -> {
                    Text(error.orEmpty(), style = MaterialTheme.typography.bodyMedium)
                    PlaitTonalButton(onClick = { attempts++ }) { Text("Retry") }
                }
                found == null -> Row(Modifier.fillMaxWidth().padding(12.dp), horizontalArrangement = Arrangement.Center) {
                    PlaitSpinner()
                }
                found.isEmpty() -> Text("No matching details found", style = MaterialTheme.typography.bodyMedium)
                else -> LazyColumn(Modifier.fillMaxWidth().heightIn(max = 520.dp)) {
                    itemsIndexed(found) { index, result ->
                        PlaitGroupedRow(index, found.lastIndex) {
                            ListRow(
                                result.metadata.title ?: result.metadata.album.orEmpty(),
                                subtitle = listOfNotNull(result.metadata.artist ?: result.metadata.albumArtist,
                                    result.metadata.album?.takeUnless { target.entity == AppleEntity.Album }).joinToString(" · ").ifBlank { null },
                                meta = listOfNotNull(result.metadata.year?.toString(), result.duration?.let(::elapsedTime))
                                    .joinToString(" · ").ifBlank { null },
                                lead = { AppleCover(result.image) },
                                onClick = { chosen = result },
                            )
                        }
                    }
                }
            }
        }
    } else {
        var rich by remember(candidate) { mutableStateOf<AppleCandidate?>(null) }
        var saving by remember { mutableStateOf(false) }
        var applyError by remember { mutableStateOf<String?>(null) }
        LaunchedEffect(candidate) {
            var details: AppleCandidate = candidate
            try {
                candidate.id?.let { apple.lookup(target.entity, it) }?.let { lookup ->
                    details = candidate.copy(metadata = candidate.metadata.merged(lookup.metadata), image = lookup.image ?: candidate.image,
                        collectionId = lookup.collectionId ?: candidate.collectionId)
                }
                if (target.entity == AppleEntity.Song) details = apple.withAlbumDetails(details)
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                // A failed lookup still leaves the search result available for manual review.
            }
            rich = details
        }

        val review = rich
        if (review == null) {
            PlaitScrollSheet({ chosen = null }, title = "Review details") {
                Text("Loading details…")
                PlaitSpinner(Modifier.size(24.dp))
            }
        } else {
            val proposal = review.metadata
            val eligible = remember(target, review) {
                DetailField.entries.filter { field ->
                    if (field == DetailField.Artwork) review.image != null
                    else proposal.value(field) != null && target.before.any { !it.sameDetail(proposal, field) }
                }.toSet()
            }
            var selected by remember(target, review) { mutableStateOf(eligible) }
            var saveToFile by remember(target, review) { mutableStateOf(false) }
            val eligibleFiles = remember(target) {
                target.sources.filter { source ->
                    target.allowFileSave && AudioSaveTarget(source.file, TrackMetadata()).canSave &&
                        (target.entity != AppleEntity.Book ||
                            runCatching { requireBookConsent(context, requireNotNull(source.file.path)) }.isSuccess)
                }.mapTo(hashSetOf()) { it.file.id }
            }
            val fileCount = eligibleFiles.size
            PlaitScrollSheet({ if (!saving) chosen = null }, title = "Review details") {
                Text(target.heading, style = MaterialTheme.typography.bodyLarge)
                SettingsGroup(sidePadding = 0.dp) {
                    DetailField.entries.forEach { field ->
                        row {
                            val canApply = field in eligible && !saving
                            Column(
                                Modifier.fillMaxWidth().clickable(enabled = canApply) {
                                    selected = if (field in selected) selected - field else selected + field
                                }.padding(horizontal = 14.dp, vertical = 8.dp),
                            ) {
                                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                                    Text(field.label, Modifier.weight(1f), style = MaterialTheme.typography.bodyLarge)
                                    PlaitSwitch(field in selected, if (canApply) ({ checked ->
                                        selected = if (checked) selected + field else selected - field
                                    }) else null)
                                }
                                if (field == DetailField.Artwork) {
                                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(20.dp)) {
                                        Column {
                                            Text("Current", style = MaterialTheme.typography.labelMedium)
                                            CoverArt(target.cover, size = 56.dp)
                                        }
                                        Column {
                                            Text("Apple", style = MaterialTheme.typography.labelMedium)
                                            AppleCover(review.image, size = 56.dp)
                                        }
                                    }
                                } else {
                                    val before = target.before.map { it.reviewLabel(field) }.distinct()
                                    Text("Current · ${if (before.size > 1) "Varies" else before.firstOrNull() ?: "Missing"}",
                                        style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                    Text("Apple · ${proposal.reviewLabel(field)}", style = MaterialTheme.typography.bodyMedium)
                                }
                            }
                        }
                    }
                }
                if (fileCount > 0) SettingsGroup(sidePadding = 0.dp) {
                    row {
                        SwitchRow("Also save to file", saveToFile, { if (!saving) saveToFile = it },
                            subtitle = if (fileCount < target.sources.size) "Supported audio files only" else null)
                    }
                }
                applyError?.let { message -> NoticeCard(Tone.Danger) { Text(message, Modifier.padding(14.dp)) } }
                PlaitFilledButton(
                    enabled = selected.isNotEmpty() && !saving, modifier = Modifier.fillMaxWidth(),
                    onClick = {
                        saving = true
                        applyError = null
                        val fields = selected
                        val writeFiles = saveToFile
                        scope.launch {
                            try {
                                val image = if (DetailField.Artwork in fields) {
                                    PodcastArtwork.apple(context, review.image)?.absolutePath
                                        ?: throw java.io.IOException("Artwork unavailable")
                                } else null
                                val patch = proposal.copy(art = image).selected(fields)
                                val changed = withContext(Dispatchers.IO) {
                                    DetailsStore(ListenDatabase.get(context)).apply(target.sources, files, patch)
                                }
                                val fileTargets = if (writeFiles) target.sources.zip(target.before).mapNotNull { (source, before) ->
                                    AudioSaveTarget(source.file, before.merged(patch)).takeIf { source.file.id in eligibleFiles }
                                } else emptyList()
                                applied(changed, fileTargets)
                            } catch (e: CancellationException) {
                                throw e
                            } catch (_: Exception) {
                                applyError = "Couldn’t apply details. Try again or clear the artwork switch."
                            } finally {
                                saving = false
                            }
                        }
                    },
                ) { Text(if (saving) "Applying…" else "Apply") }
            }
        }
    }
}

private fun TrackMetadata.reviewLabel(field: DetailField): String =
    if (field == DetailField.Explicit) when (itunesAdvisory) {
        0 -> "Not explicit"
        1 -> "Explicit"
        2 -> "Clean"
        else -> detailLabel(null)
    } else detailLabel(value(field))

private fun detailLabel(value: Any?): String = when (value) {
    null -> "—"
    true -> "Yes"
    false -> "No"
    else -> value.toString()
}

@Composable
private fun AppleCover(url: String?, size: androidx.compose.ui.unit.Dp = 40.dp) {
    val context = LocalContext.current
    val image by produceState<Uri?>(null, url) {
        value = PodcastArtwork.apple(context, url)?.let(Uri::fromFile)
    }
    CoverArt(image, size = size)
}

@Composable
internal fun AppleCountrySheet(country: String, close: () -> Unit, save: (String) -> Unit) {
    var input by remember { mutableStateOf(country) }
    val valid = input in countries
    PlaitScrollSheet(close, title = "Apple storefront") {
        Text("Enter a two-letter country code, such as US or GB.", style = MaterialTheme.typography.bodyMedium)
        PlaitTextField(input, { text -> input = text.filter(Char::isLetter).take(2).uppercase(Locale.ROOT) }, "Country code")
        PlaitFilledButton(enabled = valid, onClick = { save(input) }, modifier = Modifier.fillMaxWidth()) { Text("Save") }
    }
}

private val countries = Locale.getISOCountries().toSet()
