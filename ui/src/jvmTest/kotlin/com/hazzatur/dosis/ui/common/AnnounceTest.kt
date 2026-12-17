package com.hazzatur.dosis.ui.common

import androidx.compose.foundation.layout.Column
import androidx.compose.material3.Text
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.v2.runComposeUiTest
import com.hazzatur.dosis.data.AppSettings
import com.hazzatur.dosis.testing.FakeSafetyCopies
import com.hazzatur.dosis.ui.meds.ErrorText
import com.hazzatur.dosis.ui.theme.DosisTheme
import kotlin.test.Test
import kotlin.test.assertEquals

/** The announce seam: a polite live region (no imperative announce), used by the shared ErrorText. */
@OptIn(ExperimentalTestApi::class)
class AnnounceTest {
    private val polite = SemanticsMatcher.expectValue(SemanticsProperties.LiveRegion, LiveRegionMode.Polite)

    @Test fun announceChangesIsAPoliteLiveRegion() = runComposeUiTest {
        setContent {
            DosisTheme(AppSettings()) {
                Column {
                    Text("Saved", Modifier.announceChanges())
                    Text("Quiet")
                }
            }
        }
        onNodeWithText("Saved").assert(polite)
        onNodeWithText("Quiet").assert(!SemanticsMatcher.keyIsDefined(SemanticsProperties.LiveRegion))
    }

    @Test fun errorTextIsAnnouncedAndMarkedAsAnError() = runComposeUiTest {
        setContent { DosisTheme(AppSettings()) { ErrorText("Pick the last day") } }
        onNodeWithText("Pick the last day")
            .assert(polite)
            .assert(SemanticsMatcher.expectValue(SemanticsProperties.Error, "Pick the last day"))
    }

    @Test fun safetyCopiesKeepFiveByDefault() {
        assertEquals(5, FakeSafetyCopies().kept)
    }
}
