package com.hazzatur.dosis.platform

import androidx.compose.runtime.Composable

// Owner: R. No PDF writer on desktop yet (needs an embedded font subset): the report offers text and CSV.

@Composable
actual fun rememberPdfOut(): PdfOut = NoPdfOut
