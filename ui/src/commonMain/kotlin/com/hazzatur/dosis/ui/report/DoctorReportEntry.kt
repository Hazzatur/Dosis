package com.hazzatur.dosis.ui.report

import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import com.hazzatur.dosis.ui.res.Res
import com.hazzatur.dosis.ui.res.report_entry
import org.jetbrains.compose.resources.stringResource

/** Settings → Data → "Share with doctor": opens the full-screen report dialog. */
@Composable
fun DoctorReportEntry() {
    var open by remember { mutableStateOf(false) }
    OutlinedButton(onClick = { open = true }, modifier = Modifier.fillMaxWidth()) {
        Text(stringResource(Res.string.report_entry))
    }
    if (open) ReportDialog(onDismiss = { open = false })
}
