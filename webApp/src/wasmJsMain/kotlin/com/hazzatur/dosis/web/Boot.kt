package com.hazzatur.dosis.web

import com.hazzatur.dosis.data.SettingsStore
import com.hazzatur.dosis.shared.db.webDatabaseBuilder
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.await
import kotlinx.coroutines.launch
import org.w3c.dom.Worker

/** What the page shows. Only [Ready] has a database. */
sealed interface BootState {
    data object Starting : BootState
    /** Phones and tablets: "use the app". */
    data object Mobile : BootState
    /** Another tab owns the data (or took it over with "Use here"). */
    data object Locked : BootState
    /** No usable private storage (OPFS) here: private window, old browser, settings. [code] for support. */
    data class CantSave(val code: String) : BootState
    /** The database was written by a newer Dosis than this page (cached old page): reload. */
    data object NeedsReload : BootState
    data class Ready(val services: WebServices) : BootState
}

/**
 * Startup, in this order: mobile check → Web Lock (single tab) → SQLite worker on OPFS → Room (never destructive)
 * → services → reminder engine. Page lifecycle: when another tab takes over, or the page is frozen / put in the
 * back-forward cache, this tab stops, releases the database handles and the lock; it reloads when shown again.
 */
object Boot {
    private val _state = MutableStateFlow<BootState>(BootState.Starting)
    val state: StateFlow<BootState> = _state

    private const val USE_HERE = "dosis.useHere"
    private var services: WebServices? = null
    private var worker: Worker? = null
    private var released = false
    private lateinit var scope: CoroutineScope

    fun start(scope: CoroutineScope) {
        this.scope = scope
        scope.launch {
            try {
                _state.value = boot()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Throwable) {
                logError("boot_failed", e)
                _state.value = BootState.CantSave("BOOT_FAILED")
            }
        }
    }

    private suspend fun boot(): BootState {
        if (isMobileBrowser()) return BootState.Mobile
        if (!hasOpfs()) return BootState.CantSave("NO_OPFS")
        if (!hasWebLocks()) return BootState.CantSave("NO_WEB_LOCKS")

        val steal = sessionStorageGet(USE_HERE) == "1"
        sessionStorageSet(USE_HERE, null)
        when (DbLock.acquire(steal, onLost = ::lockLost)) {
            "acquired" -> Unit
            "busy" -> return BootState.Locked
            else -> return BootState.CantSave("NO_WEB_LOCKS")
        }

        val w = when (val s = SqliteWorker.start(retryForMs = if (steal) 10_000 else 3_000)) {
            is SqliteWorker.Start.Ready -> s.worker
            is SqliteWorker.Start.Failed -> {
                logCode("db_worker ${s.code}")
                DbLock.release()
                return BootState.CantSave(s.code)
            }
        }
        worker = w

        val db = webDatabaseBuilder(w).build()
        try {
            db.medications().all() // opens the database and runs migrations now, not in a screen
        } catch (e: CancellationException) {
            throw e
        } catch (e: Throwable) {
            logError("db_open_failed", e)
            runCatching { db.close() }
            SqliteWorker.pause(w)
            w.terminate()
            DbLock.release()
            return if (isDowngrade(e)) BootState.NeedsReload else BootState.CantSave("DB_OPEN_FAILED")
        }

        val settings = SettingsStore(WebSettingsDataStore)
        val deviceId = WebSync.resolveDeviceId(settings, db)
        val s = WebServices(db, w, settings, deviceId, scope)
        services = s
        installLifecycle()
        s.start()
        return BootState.Ready(s)
    }

    /** Room: "A migration from 3 to 2 was required but not found" when the file is newer than this code. */
    private fun isDowngrade(e: Throwable): Boolean {
        val m = Regex("""migration from (\d+) to (\d+)""").find(e.message ?: return false) ?: return false
        return m.groupValues[1].toInt() > m.groupValues[2].toInt()
    }

    /** "Use here" (from the locked screen): take the lock over on the next load. */
    fun useHere() {
        sessionStorageSet(USE_HERE, "1")
        reloadPage()
    }

    /** Another tab stole the lock: stop everything and free the database for it. */
    private fun lockLost() {
        logCode("lock_lost")
        stopAndRelease(showLocked = true)
    }

    private fun stopAndRelease(showLocked: Boolean) {
        if (released) return
        released = true
        services?.engine?.stop()
        val w = worker
        val db = services?.db
        if (showLocked) _state.value = BootState.Locked
        scope.launch {
            runCatching { db?.close() }
            if (w != null) {
                SqliteWorker.pause(w)
                w.terminate()
            }
            DbLock.release()
        }
    }

    private fun installLifecycle() {
        // Frozen or kept in the back-forward cache: give the data up (another tab may "Use here"); reload on return.
        onDocumentEvent("freeze") { stopAndRelease(showLocked = false) }
        onDocumentEvent("resume") { if (released && _state.value !is BootState.Locked) reloadPage() }
        onWindowEvent("pagehide") { persisted -> if (persisted) stopAndRelease(showLocked = false) }
        onWindowEvent("pageshow") { persisted -> if (persisted && released && _state.value !is BootState.Locked) reloadPage() }
    }

    /** "Delete Dosis data from this browser". True when everything was removed. The page must reload afterwards. */
    suspend fun deleteEverything(): Boolean {
        val s = services ?: return false
        released = true
        s.engine.stop()
        runCatching { s.db.close() }
        val wipe = SqliteWorker.wipe(s.worker)
        if (wipe != null) logCode("delete $wipe")
        s.worker.terminate()
        val failed = Opfs.clearAll()
        runCatching { clearIndexedDb().await<JsAny?>() }
        runCatching { unregisterServiceWorkers().await<JsAny?>() }
        clearWebStorage()
        DbLock.release()
        return wipe == null && failed == 0
    }
}
