package com.hazzatur.dosis.ui.common

import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics

/**
 * The one way the UI announces a change to screen readers: a polite live region on the node that shows it.
 *
 * Semantics, not an imperative call: Android deprecates `View.announceForAccessibility` (API 37 stubs) in favour of
 * live regions / pane titles / state descriptions, and Compose desktop and web have no imperative equivalent.
 *
 * Rules:
 * - Put it on the node whose text changes ("Saving…" → "Saved"). Prefer an **always-composed** node (an empty Text
 *   while idle): a live region reports *changes* to an existing node most reliably.
 * - An identical repeat (the same text again) is not a change: clear the text for one frame, then set it.
 * - Polite only: it waits for the current speech to finish. Never use it for alarms; those ring.
 *
 * Platforms: Android TalkBack reads it; desktop maps it through the Java accessibility bridge (Linux Orca needs
 * java-atk-wrapper: untested); web: no announcements yet unless Compose for web emits `aria-live` for it.
 */
fun Modifier.announceChanges(): Modifier = semantics { liveRegion = LiveRegionMode.Polite }
