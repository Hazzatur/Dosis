package com.hazzatur.dosis.ui.settings

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.platform.UriHandler
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.isTraversalGroup
import androidx.compose.ui.semantics.paneTitle
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.hazzatur.dosis.platform.LocalServices
import com.hazzatur.dosis.platform.PlatformBackHandler
import com.hazzatur.dosis.ui.icons.DosisIcons
import com.hazzatur.dosis.ui.res.Res
import com.hazzatur.dosis.ui.res.ed_close
import com.hazzatur.dosis.ui.res.licenses_app_body
import com.hazzatur.dosis.ui.res.licenses_hide_text
import com.hazzatur.dosis.ui.res.licenses_show_text
import com.hazzatur.dosis.ui.res.licenses_source
import com.hazzatur.dosis.ui.res.licenses_text_error
import com.hazzatur.dosis.ui.res.licenses_third_party
import com.hazzatur.dosis.ui.res.licenses_title
import com.hazzatur.dosis.ui.res.licenses_version
import kotlinx.coroutines.CancellationException
import org.jetbrains.compose.resources.stringResource

// Owner: LIC (v0.8). Settings → About → Open-source licenses. Its own root (SettingsScreen swaps it in for the Settings
// column, so this LazyColumn is never inside a verticalScroll). One text section per license, not per library.

/**
 * Splits a license text into paragraphs that reflow at any font size: blank lines separate paragraphs, the hard
 * wraps inside one (76-column license files) become spaces.
 */
fun licenseParagraphs(text: String): List<String> =
    text.replace("\r\n", "\n").split(Regex("\n[ \t]*\n+"))
        .map { p -> p.lines().joinToString(" ") { it.trim() }.trim() }
        .filter { it.isNotEmpty() }

/** The exact source of this build when its version is a plain release number (GPL-3 §6), else the repository. */
fun licensesSourceUrl(version: String): String =
    if (Regex("""\d+\.\d+\.\d+""").matches(version)) "${Licenses.SOURCE_URL}/tree/v$version" else Licenses.SOURCE_URL

private sealed interface LoadedText {
    data class Ok(val paragraphs: List<String>) : LoadedText
    data object Failed : LoadedText
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun LicensesScreen(contentPadding: PaddingValues, onClose: () -> Unit) {
    val services = LocalServices.current
    val platform = services.platform
    val libraries = remember(platform.name) { Licenses.forPlatform(platform.name) }
    val sections = remember(libraries) { Licenses.sectionsFor(libraries) }
    val noticeOwners = remember(libraries) { libraries.filter { it.notice != null } }
    val title = stringResource(Res.string.licenses_title)
    val uriHandler = LocalUriHandler.current
    // Open sections by LicenseId name; saved so a rotation keeps them open.
    val openState = rememberSaveable { mutableStateOf("") }
    val open = openState.value.split(',').filter { it.isNotEmpty() }.toSet()
    // Reads the state when called (never a set captured by an older composition).
    val toggle: (LicenseId) -> Unit = remember(openState) {
        { id ->
            val now = openState.value.split(',').filter { it.isNotEmpty() }.toSet()
            openState.value = (if (id.name in now) now - id.name else now + id.name).joinToString(",")
        }
    }
    val texts = remember { mutableStateMapOf<String, LoadedText>() }
    val wanted = buildList {
        LicenseId.entries.filter { it.name in open }.forEach { id -> id.file?.let { add(it) } }
        if (LicenseId.APACHE_2.name in open) noticeOwners.forEach { add("notices/" + it.notice) }
    }
    LaunchedEffect(wanted) {
        for (file in wanted) {
            if (texts[file] is LoadedText.Ok) continue
            texts[file] = try {
                LoadedText.Ok(licenseParagraphs(Res.readBytes(Licenses.resourcePath(file)).decodeToString()))
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                LoadedText.Failed
            }
        }
    }
    PlatformBackHandler(onBack = onClose)

    Column(
        Modifier.fillMaxSize()
            .semantics { paneTitle = title }
            .padding(top = contentPadding.calculateTopPadding(), bottom = contentPadding.calculateBottomPadding()),
    ) {
        TopAppBar(
            windowInsets = WindowInsets(0, 0, 0, 0),
            navigationIcon = { IconButton(onClick = onClose) { Icon(DosisIcons.Filled.Close, stringResource(Res.string.ed_close)) } },
            title = { Text(title, Modifier.semantics { heading() }) },
        )
        LazyColumn(
            Modifier.fillMaxSize(),
            contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 8.dp, bottom = 24.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            item(key = "dosis") {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("Dosis", style = MaterialTheme.typography.titleMedium, modifier = Modifier.semantics { heading() })
                    if (platform.version.isNotBlank()) {
                        Text(stringResource(Res.string.licenses_version, platform.version), style = MaterialTheme.typography.bodyMedium)
                    }
                    Text(stringResource(Res.string.licenses_app_body), style = MaterialTheme.typography.bodyMedium)
                    val source = licensesSourceUrl(platform.version)
                    Column(
                        Modifier.fillMaxWidth().heightIn(min = 48.dp)
                            .clickable { uriHandler.openSafely(source) }
                            .padding(vertical = 4.dp),
                    ) {
                        Text(stringResource(Res.string.licenses_source), style = MaterialTheme.typography.labelLarge)
                        Text(
                            source.removePrefix("https://"), style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.primary,
                        )
                    }
                }
            }
            licenseSection(LicenseId.GPL_3, open, texts, emptyList(), toggle)

            item(key = "third-party") {
                Column {
                    HorizontalDivider(Modifier.padding(vertical = 8.dp))
                    Text(stringResource(Res.string.licenses_third_party), style = MaterialTheme.typography.bodyMedium)
                }
            }
            items(libraries, key = { "lib-" + it.name }) { lib -> LibraryRow(lib, uriHandler) }

            sections.forEach { id ->
                item(key = "divider-${id.name}") { HorizontalDivider(Modifier.padding(vertical = 8.dp)) }
                licenseSection(id, open, texts, if (id == LicenseId.APACHE_2) noticeOwners else emptyList(), toggle)
            }
        }
    }
}

/** Heading, one show/hide toggle, and (when open) the text as paragraphs plus the NOTICE files of [notices]. */
private fun LazyListScope.licenseSection(
    id: LicenseId,
    open: Set<String>,
    texts: Map<String, LoadedText>,
    notices: List<LibraryLicense>,
    onToggle: (LicenseId) -> Unit,
) {
    val file = id.file ?: return
    val isOpen = id.name in open
    item(key = "head-${id.name}") {
        // A traversal group: the heading and its toggle are read together.
        Column(Modifier.semantics { isTraversalGroup = true }) {
            Text(
                id.title, style = MaterialTheme.typography.titleSmall,
                modifier = Modifier.padding(top = 8.dp).semantics { heading() },
            )
            Row(
                Modifier.fillMaxWidth().heightIn(min = 48.dp)
                    .toggleable(value = isOpen, role = Role.Button, onValueChange = { onToggle(id) }),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    stringResource(if (isOpen) Res.string.licenses_hide_text else Res.string.licenses_show_text),
                    style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.primary,
                )
            }
        }
    }
    if (!isOpen) return
    paragraphs("text-${id.name}", texts[file], id.url)
    notices.forEach { lib ->
        item(key = "notice-head-${lib.name}") {
            Text("${lib.name}: NOTICE", style = MaterialTheme.typography.titleSmall, modifier = Modifier.padding(top = 8.dp))
        }
        paragraphs("notice-${lib.name}", texts["notices/" + lib.notice], lib.url)
    }
}

private fun LazyListScope.paragraphs(key: String, loaded: LoadedText?, url: String) {
    when (loaded) {
        null -> {}
        LoadedText.Failed -> item(key = "$key-error") {
            Text(
                stringResource(Res.string.licenses_text_error, url), style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.error,
            )
        }
        is LoadedText.Ok -> itemsIndexed(loaded.paragraphs, key = { i, _ -> "$key-$i" }) { _, p ->
            SelectionContainer {
                Text(p, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.padding(vertical = 4.dp))
            }
        }
    }
}

@Composable
private fun LibraryRow(lib: LibraryLicense, uriHandler: UriHandler) {
    Column(
        Modifier.fillMaxWidth().heightIn(min = 48.dp)
            .clickable { uriHandler.openSafely(lib.url) }
            .semantics(mergeDescendants = true) {}
            .padding(vertical = 8.dp),
    ) {
        Text(lib.name, style = MaterialTheme.typography.titleSmall)
        Text(lib.licenseText, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        lib.copyright.forEach { Text(it, style = MaterialTheme.typography.bodySmall) }
        Text(
            lib.url.removePrefix("https://"), style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.primary,
        )
    }
}

/** Opening a link must never crash the app (no browser, a blocked popup). */
private fun UriHandler.openSafely(url: String) {
    runCatching { openUri(url) }
}
