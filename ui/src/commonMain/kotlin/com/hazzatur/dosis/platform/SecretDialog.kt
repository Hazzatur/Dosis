package com.hazzatur.dosis.platform

import androidx.compose.runtime.Composable
import androidx.compose.ui.window.DialogProperties

/**
 * Window properties for a dialog that shows a secret (v0.8 Show connect code). Android: FLAG_SECURE
 * (`SecureFlagPolicy.SecureOn`, like the QR scanner): screenshots, screen recording and the recents thumbnail stay
 * black. Desktop and web: plain properties; the dialog's own warning line is the mitigation there.
 */
expect fun secretDialogProperties(): DialogProperties

/**
 * Call inside a secret dialog's content. Android, while composed: full screen brightness and screen kept on (for the
 * other phone's camera), no recents screenshot (API 33+, restored to MainActivity's rule on dispose) and the window
 * marked accessibility-data-sensitive (API 34+). Desktop and web: nothing.
 */
@Composable
expect fun SecretWindowEffects()
