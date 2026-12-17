package com.hazzatur.dosis.platform

import androidx.compose.runtime.Composable

/**
 * System back (gesture or button). Android: androidx.activity.compose.BackHandler, same semantics as v0.4 (the
 * editor's "discard changes?" dialog depends on it). Desktop/web: navigationevent (D / W), a no-op until then.
 * Not the common androidx.compose.ui.backhandler.BackHandler, which is deprecated in CMP 1.13.
 */
@Composable
expect fun PlatformBackHandler(enabled: Boolean = true, onBack: () -> Unit)
