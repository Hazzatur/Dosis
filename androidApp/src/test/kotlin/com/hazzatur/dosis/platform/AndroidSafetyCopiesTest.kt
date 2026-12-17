package com.hazzatur.dosis.platform

import com.hazzatur.dosis.data.AutoBackup
import java.io.File
import org.junit.Test
import kotlin.test.assertEquals

/** Settings says how many safety copies are kept: on Android that is AutoBackup's pruning limit. */
class AndroidSafetyCopiesTest {
    @Test fun keptIsAutoBackupKeep() {
        val copies = AndroidSafetyCopies(AutoBackup(dirOf = { File("unused") }, snapshot = { "" }, warn = {}))
        assertEquals(AutoBackup.KEEP, copies.kept)
    }
}
