package com.hazzatur.dosis.ui.common

import android.content.Context
import java.util.Date

// FROZEN alarm-path API (AlarmActivity, AlarmService, DosisWidget call it): keep the FQN, signature and body
// exactly as v0.4. Pinned by androidApp/src/test/.../ReminderApiSurfaceTest.kt.

/** Follows the system 12/24-hour setting. */
fun formatTime(context: Context, epochMs: Long): String =
    android.text.format.DateFormat.getTimeFormat(context).format(Date(epochMs))

internal actual fun defaultLanguage(): String = java.util.Locale.getDefault().language
