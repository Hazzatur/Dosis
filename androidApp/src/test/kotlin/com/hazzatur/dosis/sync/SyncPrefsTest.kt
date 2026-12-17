package com.hazzatur.dosis.sync

import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancelAndJoin
import org.junit.After
import org.junit.Test
import java.io.File
import java.nio.file.Files
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/**
 * v0.7 flags in the sync DataStore (D's request R2, plan §4.4/§4.6): the one-time full re-pull flag is persisted, starts
 * false and is forgotten with the rest on disconnect / clone; a new connection forgets what the old server did with
 * people. Each "process" is its own DataStore instance over the same file (one at a time, as on the phone).
 */
class SyncPrefsTest {
    private val dir: File = Files.createTempDirectory("dosis-syncprefs").toFile()
    private val file = File(dir, "sync.preferences_pb")
    private var scope: CoroutineScope? = null

    @After fun cleanup() {
        runBlocking { scope?.coroutineContext?.get(Job)?.cancelAndJoin() }
        dir.deleteRecursively()
    }

    /**
     * A fresh "process": the previous DataStore is closed first (two live instances on one file are forbidden). Its
     * scope is joined, not just cancelled: on a slow machine (CI) it could still be active when the next one opens.
     */
    private suspend fun open(): SyncPrefs {
        scope?.coroutineContext?.get(Job)?.cancelAndJoin()
        val s = CoroutineScope(SupervisorJob() + Dispatchers.IO).also { scope = it }
        return SyncPrefs(PreferenceDataStoreFactory.create(scope = s, produceFile = { file }))
    }

    @Test fun fullPullFlagStartsFalseAndSurvivesARestart() = runBlocking {
        val a = open()
        assertFalse(a.fullPullV7Done(), "fresh install and upgraded v0.6 phone: not done")
        assertFalse(a.snapshot().fullPullV7Done)
        a.setFullPullV7Done(true)
        assertTrue(a.fullPullV7Done())
        val b = open()
        assertTrue(b.fullPullV7Done(), "persisted")
        assertTrue(b.snapshot().fullPullV7Done)
    }

    @Test fun disconnectAndCloneForgetTheFlag() = runBlocking {
        val a = open()
        a.saveConnection("https://sync.example.test", "enc", "server:k", "0.7.0")
        a.setFullPullV7Done(true)
        a.disconnect()
        assertFalse(open().fullPullV7Done(), "a reconnect pulls everything once again")
        val b = open()
        b.saveConnection("https://sync.example.test", "enc", "server:k", "0.7.0")
        b.setFullPullV7Done(true)
        b.wipeAll()
        assertFalse(open().fullPullV7Done())
    }

    @Test fun peopleFlagsArePerConnection() = runBlocking {
        val a = open()
        a.saveConnection("https://sync.example.test", "enc", "server:k", "0.6.0")
        assertFalse(a.snapshot().peopleAccepted || a.snapshot().peopleRefused)
        a.recordPeopleTables(accepted = false, refused = true)
        assertTrue(open().snapshot().peopleRefused)
        val b = open()
        b.recordPeopleTables(accepted = true, refused = false)
        b.setServerVersion("0.7.0")
        val s = open().snapshot()
        assertTrue(s.peopleAccepted)
        assertFalse(s.peopleRefused)
        assertEquals("0.7.0", s.serverVersion)
        // Another server (or a new token): learned anew.
        val c = open()
        c.saveConnection("https://other.example.test", "enc2", "server:k2", "0.6.0")
        assertFalse(c.snapshot().peopleAccepted || c.snapshot().peopleRefused)
    }

    @Test fun addPersonRuleAsTheControllerAppliesIt() {
        // The add-person rule of plan §4.6 as the Android controller applies it (pure, shared with desktop/web).
        assertEquals(PeopleSupport.SUPPORTED, PeopleServerRules.decide(true, personAccepted = true, freshVersion = null, storedVersion = "0.6.0"))
        assertEquals(PeopleSupport.OLD_SERVER, PeopleServerRules.decide(true, false, "0.6.0", null))
        assertEquals(PeopleSupport.UNREACHABLE, PeopleServerRules.decide(true, false, null, "0.6.0"))
        assertEquals(PeopleSupport.NO_SYNC, PeopleServerRules.decide(false, false, null, null))
    }
}
