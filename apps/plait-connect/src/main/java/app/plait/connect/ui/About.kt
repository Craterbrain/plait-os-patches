/*
 * SPDX-FileCopyrightText: 2026 PlaitOS contributors
 * SPDX-License-Identifier: GPL-2.0-only OR GPL-3.0-only OR LicenseRef-KDE-Accepted-GPL
 */
package app.plait.connect.ui

import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import app.plait.design.*
import org.kde.kdeconnect_tp.R
import android.content.ClipData
import android.content.ClipboardManager
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.fromHtml
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.kde.kdeconnect.ui.about.AboutData

@Composable
internal fun AboutConnect(
    data: AboutData,
    licenses: () -> Unit,
    community: () -> Unit,
    acknowledgements: () -> Unit,
) {
    val context = LocalContext.current
    var copied by remember { mutableStateOf(false) }
    Column(Modifier.fillMaxWidth().padding(vertical = 16.dp), horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(8.dp)) {
        TonalTile(PlaitIcon.Devices, size = 80.dp)
        Text("Connect", style = MaterialTheme.typography.headlineMedium)
        Text(stringResource(R.string.connect_works_with))
        PlaitTextButton(if (copied) "Version copied" else stringResource(R.string.version, data.versionName), {
            context.getSystemService(ClipboardManager::class.java)?.setPrimaryClip(ClipData.newPlainText("Version", data.versionName))
            copied = true
        })
        if (copied) LaunchedEffect(Unit) { delay(2500); copied = false }
    }
    Text(stringResource(R.string.connect_copyright))
    Text(stringResource(R.string.connect_not_affiliated), color = MaterialTheme.colorScheme.onSurfaceVariant)
    SettingsGroup(sidePadding = 0.dp) {
        row { SettingsRow(stringResource(R.string.connect_acknowledgements), icon = PlaitIcon.Favorite,
            subtitle = stringResource(R.string.connect_acknowledgements_summary), onClick = acknowledgements) }
        row { SettingsRow(stringResource(R.string.licenses), icon = PlaitIcon.Code,
            subtitle = "GPL 2, GPL 3, KDE accepted licences and dependencies", onClick = licenses) }
        row { SettingsRow(stringResource(R.string.about_kde), icon = PlaitIcon.Info, onClick = community) }
    }
}

/** Thanks to the people behind KDE Connect for Android: its links, and everyone who made it. */
@Composable
internal fun Acknowledgements(data: AboutData, open: (String) -> Unit) {
    Text(stringResource(R.string.connect_acknowledgements_thanks))
    SectionLabel("KDE Connect for Android")
    SettingsGroup(sidePadding = 0.dp, inset = 16.dp) {
        for ((id, url) in listOf(R.string.website to data.websiteURL, R.string.source_code to data.sourceCodeURL,
            R.string.donate to data.donateURL)) {
            if (url != null) row { SettingsRow(stringResource(id), onClick = { open(url) }) }
        }
    }
    SectionLabel(stringResource(R.string.authors))
    SettingsGroup(sidePadding = 0.dp, inset = 16.dp) {
        for (person in data.authors) row {
            val link = person.webAddress ?: person.emailAddress?.let { "mailto:$it" }
            SettingsRow(person.name, subtitle = person.task?.let { stringResource(it) },
                onClick = link?.let { { open(it) } })
        }
    }
    data.authorsFooterText?.let { Text(stringResource(it)) }
}

@Composable
internal fun KdeCommunity() {
    Column(Modifier.verticalScroll(rememberScrollState()).padding(20.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp)) {
        // KDE's "Report Bugs or Wishes" section is left out: it sends reports to KDE's tracker, and
        // Connect's bugs are not KDE Connect's to receive
        for (id in listOf(R.string.about_kde_about, R.string.about_kde_join_kde, R.string.about_kde_support_kde)) {
            Text(AnnotatedString.fromHtml(stringResource(id)), style = MaterialTheme.typography.bodyLarge)
        }
    }
}

@Composable
internal fun ColumnScope.LicenseText() {
    val resources = LocalContext.current.resources
    val chunks by produceState<List<String>>(emptyList()) {
        value = withContext(Dispatchers.IO) {
            resources.openRawResource(R.raw.license).bufferedReader().use { reader ->
                licenseParagraphs(reader.readText())
            }
        }
    }
    val scroll = rememberLazyListState()
    val scope = rememberCoroutineScope()
    SelectionContainer(Modifier.weight(1f)) {
        LazyColumn(Modifier.fillMaxSize(), state = scroll, contentPadding = PaddingValues(16.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp)) {
            items(chunks) { paragraph ->
                Text(paragraph, style = MaterialTheme.typography.bodyMedium)
            }
        }
    }
    if (chunks.isNotEmpty()) ToolRow {
        PlaitTextButton("Top", { scope.launch { scroll.scrollToItem(0) } })
        PlaitTextButton("End", { scope.launch { scroll.scrollToItem(chunks.lastIndex, 10000) } })
    }
}


// Keep the packaged report intact. Reflow print-width prose for a phone and
// retain paragraph boundaries, headings and structured notice fields.
internal fun licenseParagraphs(text: String): List<String> =
    text.replace("\r\n", "\n").split(Regex("\n[ \t]*\n+"))
        .map { block -> block.lineSequence().map { it.trim() }.joinToString(" ").trim() }
        .filter { it.isNotEmpty() && !it.all { char -> char == '-' || char == '*' } }
