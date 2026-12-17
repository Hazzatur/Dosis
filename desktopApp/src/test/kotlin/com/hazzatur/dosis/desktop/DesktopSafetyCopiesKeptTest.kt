package com.hazzatur.dosis.desktop

import java.nio.file.Path
import kotlin.test.Test
import kotlin.test.assertEquals

/** Settings says how many safety copies are kept: on desktop that is the pruning limit [DesktopSafetyCopies.KEEP]. */
class DesktopSafetyCopiesKeptTest {
    @Test fun keptIsThePruningLimit() {
        val copies = DesktopSafetyCopies(Path.of("unused"), snapshot = { "" })
        assertEquals(DesktopSafetyCopies.KEEP, copies.kept)
        assertEquals(5, copies.kept)
    }
}
