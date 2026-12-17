package com.hazzatur.dosis.sync

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import com.hazzatur.dosis.platform.LocalServices
import com.hazzatur.dosis.platform.LocalSettingsSlots
import com.hazzatur.dosis.platform.SecretWindowEffects
import com.hazzatur.dosis.platform.SyncUi
import com.hazzatur.dosis.platform.SyncUiState
import com.hazzatur.dosis.platform.SyncUiStatus
import com.hazzatur.dosis.platform.secretDialogProperties
import com.hazzatur.dosis.shared.sync.SyncUrl
import com.hazzatur.dosis.ui.res.Res
import com.hazzatur.dosis.ui.res.show_code_body
import com.hazzatur.dosis.ui.res.show_code_button
import com.hazzatur.dosis.ui.res.show_code_closed
import com.hazzatur.dosis.ui.res.show_code_computer
import com.hazzatur.dosis.ui.res.show_code_confirm
import com.hazzatur.dosis.ui.res.show_code_footer
import com.hazzatur.dosis.ui.res.show_code_hide
import com.hazzatur.dosis.ui.res.show_code_how
import com.hazzatur.dosis.ui.res.show_code_qr_desc
import com.hazzatur.dosis.ui.res.show_code_text_a11y
import com.hazzatur.dosis.ui.res.show_code_title
import com.hazzatur.dosis.ui.res.show_code_unavailable
import com.hazzatur.dosis.ui.res.sync_cancel
import com.hazzatur.dosis.ui.res.sync_token_label
import com.hazzatur.dosis.ui.res.sync_url_label
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import org.jetbrains.compose.resources.stringResource

/**
 * v0.8 Settings → Sync, connected card: "Show connect code", so another device can scan it or type it.
 *
 * The code is THIS device's own token (the server can't make one per device): full access to the household's data,
 * with no separate revoke. So (plan-final §1 item 2, redteam H4, advice-platform 10–17, advice-ux 14–18):
 *  - the button shows only while connected and the token works (not AUTH_FAILED);
 *  - a confirm dialog with the warning comes first (plus the screenshot line on desktop and web);
 *  - then the platform's owner check ([com.hazzatur.dosis.platform.SettingsSlots.rememberConfirmOwner]: Android asks for
 *    the screen lock whenever the phone has one), registered HERE, outside both dialogs;
 *  - only then is the code read ([SyncUi.connectCode]); it lives in plain `remember` state of the visible dialog (never
 *    saveable state, never logged) and is dropped when the dialog closes;
 *  - the code dialog is FLAG_SECURE on Android with full brightness ([secretDialogProperties], [SecretWindowEffects]);
 *  - the QR is black on white, drawn from the encoder's matrix ([ConnectQrImage]); its description names the host only;
 *  - the token is shown as its own labelled value in monospace groups of 4 WITHOUT space characters (separate texts),
 *    hidden from screen readers and accessibility services; no copy button, no selection;
 *  - it closes by itself after 2 minutes and when the app goes to the background (ON_STOP), both armed only while the
 *    code is on screen (the screen-lock prompt itself stops the activity), then says why it closed.
 */
@Composable
fun ShowConnectCodeEntry() {
    val services = LocalServices.current
    val sync = services.sync ?: return
    ShowConnectCode(sync, isComputer = !services.platform.isAndroid)
}

/** How long the code stays on screen. No countdown is shown (screen readers would announce it every second). */
internal const val SHOW_CODE_TIMEOUT_MS: Long = 2 * 60_000L

/** What the code dialog shows; built only after the owner check, dropped on close. */
internal class ShownCode(val code: String, val url: String, val token: String, val host: String, val modules: Array<BooleanArray>) {
    override fun toString(): String = "ShownCode" // never the code
}

/** Pure rules (unit-tested). */
internal object ShowCodeRules {
    /** The button shows only while connected with a working token. */
    fun available(status: SyncUiStatus): Boolean = status.configured && status.state != SyncUiState.AUTH_FAILED

    /** The parts of [code] (`dosis1:<url>#<token>`), or null when it can't be shown (missing, malformed, too long). */
    fun prepare(code: String?): ShownCode? {
        if (code == null || !ConnectQr.scannable(code)) return null
        val (url, token) = SyncUrl.parseConnectString(code) ?: return null
        if (ConnectQr.connectString(url, token) != code) return null
        val modules = ConnectQr.modules(code) ?: return null
        val host = runCatching { SyncUrl.hostOf(url) }.getOrNull()?.takeIf { it.isNotEmpty() } ?: return null
        return ShownCode(code, url, token, host, modules)
    }

    /** The token in groups of 4 for display; joined they are exactly the token (no space is ever added to the text). */
    fun groups(token: String): List<String> = token.chunked(GROUP)

    const val GROUP = 4
}

private sealed interface Stage {
    data object Idle : Stage
    data object Confirm : Stage
    data object Checking : Stage
    class Shown(val code: ShownCode) : Stage
}

private enum class Notice { CLOSED, UNAVAILABLE }

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun ShowConnectCode(sync: SyncUi, isComputer: Boolean, timeoutMs: Long = SHOW_CODE_TIMEOUT_MS) {
    val status by sync.status.collectAsState()
    // Registered unconditionally and outside the dialogs, so the result survives the activity stop the prompt causes.
    val confirmOwner = LocalSettingsSlots.current.rememberConfirmOwner()
    val scope = rememberCoroutineScope()
    var stage by remember { mutableStateOf<Stage>(Stage.Idle) }
    var notice by remember { mutableStateOf<Notice?>(null) }
    val available = ShowCodeRules.available(status)

    LaunchedEffect(available) {
        if (!available) stage = Stage.Idle
    }
    if (!available) return

    OutlinedButton(
        onClick = {
            notice = null
            stage = Stage.Confirm
        },
        enabled = stage == Stage.Idle,
    ) { Text(stringResource(Res.string.show_code_button)) }
    when (notice) {
        Notice.CLOSED -> NoticeLine(stringResource(Res.string.show_code_closed), error = false)
        Notice.UNAVAILABLE -> NoticeLine(stringResource(Res.string.show_code_unavailable), error = true)
        null -> {}
    }

    when (val s = stage) {
        Stage.Idle, Stage.Checking -> {}
        Stage.Confirm -> ConfirmDialog(
            isComputer = isComputer,
            onConfirm = {
                stage = Stage.Checking
                scope.launch {
                    val shown = try {
                        if (confirmOwner?.invoke() == false) {
                            stage = Stage.Idle
                            return@launch
                        }
                        ShowCodeRules.prepare(sync.connectCode())
                    } catch (e: CancellationException) {
                        throw e
                    } catch (_: Throwable) {
                        null
                    }
                    if (shown == null) {
                        notice = Notice.UNAVAILABLE
                        stage = Stage.Idle
                    } else {
                        stage = Stage.Shown(shown)
                    }
                }
            },
            onDismiss = { stage = Stage.Idle },
        )
        is Stage.Shown -> {
            val autoClose = {
                if (stage is Stage.Shown) {
                    stage = Stage.Idle
                    notice = Notice.CLOSED
                }
            }
            // Armed only now that the code is on screen (redteam H4: the screen-lock prompt stops the activity too).
            LaunchedEffect(s) {
                delay(timeoutMs)
                autoClose()
            }
            LifecycleEventEffect(Lifecycle.Event.ON_STOP) { autoClose() }
            CodeDialog(s.code, onHide = { stage = Stage.Idle })
        }
    }
}

@Composable
private fun NoticeLine(text: String, error: Boolean) {
    Text(
        text,
        style = MaterialTheme.typography.bodySmall,
        color = if (error) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = Modifier.fillMaxWidth().padding(top = 4.dp).semantics { liveRegion = LiveRegionMode.Polite },
    )
}

@Composable
private fun ConfirmDialog(isComputer: Boolean, onConfirm: () -> Unit, onDismiss: () -> Unit) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(Res.string.show_code_title), modifier = Modifier.semantics { heading() }) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(stringResource(Res.string.show_code_body))
                if (isComputer) Text(stringResource(Res.string.show_code_computer), color = MaterialTheme.colorScheme.error)
            }
        },
        confirmButton = { TextButton(onClick = onConfirm) { Text(stringResource(Res.string.show_code_confirm)) } },
        dismissButton = { TextButton(onClick = onDismiss) { Text(stringResource(Res.string.sync_cancel)) } },
    )
}

/** Order (advice-ux 14): title, QR, how-to, address, token, footer, "Hide code". Scrolls at large font sizes. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun CodeDialog(code: ShownCode, onHide: () -> Unit) {
    AlertDialog(
        onDismissRequest = onHide,
        properties = secretDialogProperties(),
        title = { Text(stringResource(Res.string.show_code_button), modifier = Modifier.semantics { heading() }) },
        text = {
            SecretWindowEffects()
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                ConnectQrImage(
                    code.modules,
                    stringResource(Res.string.show_code_qr_desc, code.host),
                    Modifier.align(Alignment.CenterHorizontally),
                )
                Text(stringResource(Res.string.show_code_how), style = MaterialTheme.typography.bodyMedium)
                Label(stringResource(Res.string.sync_url_label))
                Text(code.url, fontFamily = FontFamily.Monospace, style = MaterialTheme.typography.bodyLarge)
                Label(stringResource(Res.string.sync_token_label))
                val a11y = stringResource(Res.string.show_code_text_a11y)
                // Groups of 4 as separate texts: the gaps are layout, not characters. The token never reaches the
                // accessibility tree (TalkBack, accessibility services, the web's a11y DOM): one fixed description.
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                    modifier = Modifier.fillMaxWidth().clearAndSetSemantics { contentDescription = a11y },
                ) {
                    ShowCodeRules.groups(code.token).forEach { g ->
                        Text(g, fontFamily = FontFamily.Monospace, style = MaterialTheme.typography.titleMedium)
                    }
                }
                Text(
                    stringResource(Res.string.show_code_footer),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        },
        confirmButton = { TextButton(onClick = onHide) { Text(stringResource(Res.string.show_code_hide)) } },
    )
}

@Composable
private fun Label(text: String) {
    Text(text, style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.onSurfaceVariant)
}
