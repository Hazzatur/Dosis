package com.hazzatur.dosis.web

import kotlinx.coroutines.await
import kotlinx.coroutines.delay
import kotlinx.coroutines.withTimeoutOrNull
import org.w3c.dom.Worker
import kotlin.js.Promise

// Single tab (Web Lock), the SQLite worker (opfs-sahpool), and plain OPFS files (safety copies).

/** The Web Lock that owns the database. opfs-sahpool allows one connection per origin: one tab at a time. */
object DbLock {
    const val NAME = "dosis-db"

    /** "acquired", "busy" or "unsupported". [onLost] runs when another tab took the lock over ("Use here"). */
    suspend fun acquire(steal: Boolean, onLost: () -> Unit): String = jsRequestLock(NAME, steal, onLost).await<JsString>().toString()

    /** Lets another tab take over (page frozen / hidden for good). Idempotent. */
    fun release() = jsReleaseLock()
}

private fun jsRequestLock(name: String, steal: Boolean, onLost: () -> Unit): Promise<JsString> = js(
    """new Promise((resolve) => {
        if (!navigator.locks || !navigator.locks.request) { resolve('unsupported'); return; }
        const opts = steal ? {steal: true} : {ifAvailable: true};
        navigator.locks.request(name, opts, (lock) => {
            if (!lock) { resolve('busy'); return undefined; }
            resolve('acquired');
            return new Promise((release) => { globalThis.__dosisReleaseLock = () => { globalThis.__dosisReleaseLock = null; release(); }; });
        }).catch((e) => { if (e && e.name === 'AbortError') onLost(); else resolve('unsupported'); });
    })"""
)

private fun jsReleaseLock(): Unit = js("(() => { const r = globalThis.__dosisReleaseLock; if (r) r(); })()")

/** Our SQLite worker (webApp/sqlite-worker). Webpack bundles it (and sqlite3.wasm) next to dosis.js. */
private fun jsNewSqliteWorker(): Worker = js("new Worker(new URL('dosis-sqlite-worker/worker.js', import.meta.url), {type: 'module'})")

/** Sends a control message on its own MessageChannel (the driver owns the worker's onmessage); resolves to the error or null. */
private fun jsWorkerControl(worker: Worker, type: String): Promise<JsString?> = js(
    """new Promise((resolve) => {
        const ch = new MessageChannel();
        ch.port1.onmessage = (e) => { ch.port1.close(); resolve(e.data && e.data.error ? String(e.data.error) : null); };
        worker.addEventListener('error', () => resolve('WORKER_ERROR'), {once: true});
        worker.postMessage({type: type, port: ch.port2}, [ch.port2]);
    })"""
)

object SqliteWorker {
    sealed interface Start {
        data class Ready(val worker: Worker) : Start
        /** A short code ("OPFS_SAHPOOL_UNAVAILABLE: NoModificationAllowedError", "WORKER_TIMEOUT", …). */
        data class Failed(val code: String) : Start
    }

    /**
     * Starts the worker and waits until its VFS is installed. Access handles still held by a tab that is giving the
     * lock up ("Use here") make the install fail for a moment: retried for ~[retryForMs].
     */
    suspend fun start(retryForMs: Long = 8_000): Start {
        val until = nowMs() + retryForMs
        var last = "WORKER_TIMEOUT"
        while (true) {
            val worker = runCatching { jsNewSqliteWorker() }.getOrElse { return Start.Failed("WORKER_CREATE_FAILED") }
            val error = control(worker, "dosis-ready", 15_000)
            if (error == null) return Start.Ready(worker)
            last = error
            worker.terminate()
            if (!last.contains("NoModificationAllowedError") || nowMs() > until) return Start.Failed(last)
            delay(400)
        }
    }

    /** Closes every connection and releases the OPFS access handles (another tab may take over). Null = done. */
    suspend fun pause(worker: Worker): String? = control(worker, "dosis-pause", 3_000)

    /** Closes everything and deletes the database files. Null = done. */
    suspend fun wipe(worker: Worker): String? = control(worker, "dosis-wipe", 10_000)

    private suspend fun control(worker: Worker, type: String, timeoutMs: Long): String? {
        val r = withTimeoutOrNull(timeoutMs) { jsWorkerControl(worker, type).await<JsString?>()?.toString() ?: "" }
        return when (r) {
            null -> "WORKER_TIMEOUT"
            "" -> null
            else -> r
        }
    }
}

/** Plain files in the origin's private file system (safety copies). Main-thread API: getFile / createWritable. */
object Opfs {
    suspend fun write(dir: String, name: String, text: String) { jsOpfsWrite(dir, name, text).await<JsAny?>() }
    suspend fun read(dir: String, name: String): String = jsOpfsRead(dir, name).await<JsString>().toString()
    suspend fun list(dir: String): List<String> = jsOpfsList(dir).await<JsArray<JsString>>().toList().map { it.toString() }
    suspend fun remove(dir: String, name: String) { jsOpfsRemove(dir, name).await<JsAny?>() }

    /** Removes every entry of the origin's private file system. Resolves to the number of entries that failed. */
    suspend fun clearAll(): Int = jsOpfsClearAll().await<JsNumber>().toInt()
}

private fun jsOpfsWrite(dir: String, name: String, text: String): Promise<JsAny?> = js(
    """(async () => {
        const root = await navigator.storage.getDirectory();
        const d = await root.getDirectoryHandle(dir, {create: true});
        const f = await d.getFileHandle(name, {create: true});
        const w = await f.createWritable();
        await w.write(text);
        await w.close();
        return null;
    })()"""
)

private fun jsOpfsRead(dir: String, name: String): Promise<JsString> = js(
    """(async () => {
        const root = await navigator.storage.getDirectory();
        const d = await root.getDirectoryHandle(dir);
        const f = await d.getFileHandle(name);
        return await (await f.getFile()).text();
    })()"""
)

private fun jsOpfsList(dir: String): Promise<JsArray<JsString>> = js(
    """(async () => {
        const out = [];
        try {
            const root = await navigator.storage.getDirectory();
            const d = await root.getDirectoryHandle(dir);
            for await (const [name, h] of d.entries()) if (h.kind === 'file') out.push(name);
        } catch (e) { /* no such directory yet */ }
        return out;
    })()"""
)

private fun jsOpfsRemove(dir: String, name: String): Promise<JsAny?> = js(
    """(async () => {
        const root = await navigator.storage.getDirectory();
        const d = await root.getDirectoryHandle(dir);
        await d.removeEntry(name);
        return null;
    })()"""
)

private fun jsOpfsClearAll(): Promise<JsNumber> = js(
    """(async () => {
        let failed = 0;
        try {
            const root = await navigator.storage.getDirectory();
            const names = [];
            for await (const name of root.keys()) names.push(name);
            for (const name of names) { try { await root.removeEntry(name, {recursive: true}); } catch (e) { failed++; } }
        } catch (e) { /* no OPFS */ }
        return failed;
    })()"""
)

/** Deletes every IndexedDB database of this origin (Dosis keeps none today; a future version or a library might). */
fun clearIndexedDb(): Promise<JsAny?> = js(
    """(async () => {
        try {
            if (!indexedDB.databases) return null;
            for (const db of await indexedDB.databases()) if (db.name) indexedDB.deleteDatabase(db.name);
        } catch (e) { /* nothing to delete */ }
        return null;
    })()"""
)

fun clearWebStorage(): Unit = js("(() => { try { localStorage.clear(); } catch (e) {} try { sessionStorage.clear(); } catch (e) {} })()")

fun unregisterServiceWorkers(): Promise<JsAny?> = js(
    """(async () => {
        try {
            if (!navigator.serviceWorker) return null;
            for (const r of await navigator.serviceWorker.getRegistrations()) await r.unregister();
        } catch (e) { /* none */ }
        return null;
    })()"""
)
