package com.hazzatur.dosis.widget

import androidx.compose.ui.semantics.Role
import androidx.compose.foundation.selection.toggleable
import android.appwidget.AppWidgetManager
import android.content.ComponentName
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.hazzatur.dosis.R
import com.hazzatur.dosis.graph
import com.hazzatur.dosis.ui.common.DosisCard
import com.hazzatur.dosis.ui.common.SectionTitle
import kotlinx.coroutines.launch

/**
 * Settings: the home-screen widget. Names are hidden on it by default; the Take button (v0.6) is off by default and
 * never shows while the app lock is on.
 */
@Composable
fun WidgetSettings() {
    val context = LocalContext.current
    val g = context.graph
    val scope = rememberCoroutineScope()
    val s = g.settings.flow.collectAsState(initial = null).value ?: return
    val canPin = remember {
        runCatching { AppWidgetManager.getInstance(context).isRequestPinAppWidgetSupported }.getOrDefault(false)
    }

    SectionTitle(stringResource(R.string.widget_settings_title))
    DosisCard {
        Text(
            stringResource(R.string.widget_settings_desc),
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        val setShow: (Boolean) -> Unit = { show ->
            scope.launch {
                g.settings.setWidgetHideNames(!show)
                g.widgets.refresh()
            }
        }
        Row(
            Modifier.fillMaxWidth().toggleable(value = !s.widgetHideNames, role = Role.Switch, onValueChange = setShow).padding(top = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(stringResource(R.string.widget_show_names), style = MaterialTheme.typography.bodyLarge, modifier = Modifier.weight(1f))
            Switch(checked = !s.widgetHideNames, onCheckedChange = null)
        }
        Text(
            stringResource(if (s.appLockEnabled && !s.widgetHideNames) R.string.widget_names_hidden_lock else R.string.widget_show_names_hint),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        val setTake: (Boolean) -> Unit = { on ->
            scope.launch {
                g.settings.setWidgetTakeButton(on)
                g.widgets.refresh()
            }
        }
        Row(
            Modifier.fillMaxWidth().toggleable(value = s.widgetTakeButton, role = Role.Switch, onValueChange = setTake).padding(top = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(stringResource(R.string.widget_take_switch), style = MaterialTheme.typography.bodyLarge, modifier = Modifier.weight(1f))
            Switch(checked = s.widgetTakeButton, onCheckedChange = null)
        }
        Text(
            stringResource(
                when {
                    s.appLockEnabled && s.widgetTakeButton -> R.string.widget_take_hint_lock
                    s.widgetTakeButton -> R.string.widget_take_hint_on
                    else -> R.string.widget_take_hint_off
                },
            ),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        if (canPin) {
            OutlinedButton(
                onClick = {
                    runCatching {
                        AppWidgetManager.getInstance(context)
                            .requestPinAppWidget(ComponentName(context, DosisWidgetReceiver::class.java), null, null)
                    }
                },
                modifier = Modifier.padding(top = 8.dp),
            ) { Text(stringResource(R.string.widget_add)) }
        }
    }
}
