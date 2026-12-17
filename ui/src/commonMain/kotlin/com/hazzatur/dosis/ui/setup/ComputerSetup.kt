package com.hazzatur.dosis.ui.setup

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.hazzatur.dosis.platform.LocalServices
import com.hazzatur.dosis.sync.SyncSection
import com.hazzatur.dosis.ui.common.DosisCard
import com.hazzatur.dosis.ui.res.Res
import com.hazzatur.dosis.ui.res.desk_done
import com.hazzatur.dosis.ui.res.desk_honesty
import com.hazzatur.dosis.ui.res.desk_no
import com.hazzatur.dosis.ui.res.desk_no_lock
import com.hazzatur.dosis.ui.res.desk_own_list
import com.hazzatur.dosis.ui.res.desk_phone_question
import com.hazzatur.dosis.ui.res.desk_phone_yes_help
import com.hazzatur.dosis.ui.res.desk_setup_title
import com.hazzatur.dosis.ui.res.desk_start_at_login
import com.hazzatur.dosis.ui.res.desk_start_at_login_help
import com.hazzatur.dosis.ui.res.desk_test_in_10s
import com.hazzatur.dosis.ui.res.desk_test_scheduled
import com.hazzatur.dosis.ui.res.desk_yes
import kotlinx.coroutines.launch
import org.jetbrains.compose.resources.StringResource
import org.jetbrains.compose.resources.stringResource

/**
 * First-run sheet on a computer (desktop; web may reuse it with its own [honesty]), and Settings → "Run setup again".
 * Android keeps its own setup wizard (system screens). In order:
 *  - how reminders work here ([honesty], e.g. "only while it's on, awake, and you're logged in");
 *  - "Do you also use Dosis on a phone?" → yes: connect to the same server (the shared SyncSection, when this build
 *    has sync); no: "this computer keeps its own list";
 *  - there is no app lock on this computer;
 *  - a test reminder ([ReminderHost.showTest][com.hazzatur.dosis.platform.ReminderHost.showTest]: in 10 s on desktop);
 *  - "Start at login" ([startAtLogin] null = not offered, e.g. web or a build that can't be started by a path).
 * [onDone] marks setup as done (the host stores `onboarded`).
 */
@Composable
fun ComputerSetup(
    onDone: () -> Unit,
    honesty: StringResource = Res.string.desk_honesty,
    startAtLogin: Boolean? = null,
    onStartAtLogin: (Boolean) -> Unit = {},
) {
    val services = LocalServices.current
    val scope = rememberCoroutineScope()
    var usesPhone by rememberSaveable { mutableStateOf<Boolean?>(null) }
    var testScheduled by remember { mutableStateOf(false) }

    Surface(Modifier.fillMaxSize()) {
        Column(
            Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(24.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Column(Modifier.widthIn(max = 640.dp).fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(16.dp)) {
                Text(
                    stringResource(Res.string.desk_setup_title),
                    style = MaterialTheme.typography.headlineSmall,
                    modifier = Modifier.semantics { heading() },
                )
                DosisCard { Text(stringResource(honesty), style = MaterialTheme.typography.bodyLarge) }

                DosisCard {
                    Text(stringResource(Res.string.desk_phone_question), style = MaterialTheme.typography.titleMedium)
                    val choices = listOf(true to Res.string.desk_yes, false to Res.string.desk_no)
                    SingleChoiceSegmentedButtonRow(Modifier.fillMaxWidth().padding(top = 8.dp)) {
                        choices.forEachIndexed { i, (value, label) ->
                            SegmentedButton(
                                selected = usesPhone == value,
                                onClick = { usesPhone = value },
                                shape = SegmentedButtonDefaults.itemShape(i, choices.size),
                            ) { Text(stringResource(label)) }
                        }
                    }
                    when (usesPhone) {
                        true -> {
                            Text(
                                stringResource(Res.string.desk_phone_yes_help),
                                style = MaterialTheme.typography.bodyMedium,
                                modifier = Modifier.padding(top = 8.dp),
                            )
                            if (services.sync != null) {
                                Spacer(Modifier.size(8.dp))
                                SyncSection()
                            } else {
                                OwnList()
                            }
                        }
                        false -> OwnList()
                        null -> {}
                    }
                }

                DosisCard { Text(stringResource(Res.string.desk_no_lock), style = MaterialTheme.typography.bodyMedium) }

                DosisCard {
                    OutlinedButton(
                        onClick = {
                            testScheduled = true
                            scope.launch { services.reminders.showTest() }
                        },
                    ) { Text(stringResource(Res.string.desk_test_in_10s)) }
                    if (testScheduled) {
                        Text(
                            stringResource(Res.string.desk_test_scheduled),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.padding(top = 4.dp),
                        )
                    }
                    if (startAtLogin != null) {
                        Row(
                            Modifier.fillMaxWidth().padding(top = 12.dp)
                                .toggleable(value = startAtLogin, role = Role.Switch, onValueChange = onStartAtLogin),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Column(Modifier.weight(1f)) {
                                Text(stringResource(Res.string.desk_start_at_login), style = MaterialTheme.typography.bodyLarge)
                                Text(
                                    stringResource(Res.string.desk_start_at_login_help),
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                            Switch(checked = startAtLogin, onCheckedChange = null)
                        }
                    }
                }

                Button(onClick = onDone, modifier = Modifier.align(Alignment.End)) { Text(stringResource(Res.string.desk_done)) }
            }
        }
    }
}

@Composable
private fun OwnList() {
    Text(
        stringResource(Res.string.desk_own_list),
        style = MaterialTheme.typography.bodyMedium,
        modifier = Modifier.padding(top = 8.dp),
    )
}
