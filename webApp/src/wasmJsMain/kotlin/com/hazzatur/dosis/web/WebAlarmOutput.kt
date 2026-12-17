package com.hazzatur.dosis.web

import kotlinx.coroutines.await
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlin.js.Promise

/**
 * What a ringing slot does outside the page's own card: the beep (Web Audio, only after the first click: browsers
 * block sound until then, hence the "Sound is off until you click" indicator) and the system notification (only
 * when the user allowed it; posted through the service worker registration, because `new Notification` throws on
 * Chrome for Android; no action buttons on the web). Every call is fire-and-forget and never throws.
 */
object WebAlarmOutput {
    private val _soundUnlocked = MutableStateFlow(false)

    /** False until the user clicks or presses a key in the page (autoplay policy). */
    val soundUnlocked: StateFlow<Boolean> = _soundUnlocked

    /** Called on the first gesture; the engine re-starts the beep then if something is ringing. */
    var onUnlocked: () -> Unit = {}

    /** The longest one alert beeps (same cap as the desktop and Android loops). */
    const val SOUND_MAX_MS = 3 * 60_000

    fun install() {
        runCatching {
            jsAudioInstall {
                _soundUnlocked.value = true
                runCatching { onUnlocked() }
            }
            _soundUnlocked.value = jsAudioRunning()
        }.onFailure { logError("audio_install_failed", it) }
        runCatching { jsRegisterServiceWorker() }.onFailure { logError("sw_register_failed", it) }
    }

    fun startSound() {
        runCatching { jsAudioStart(SOUND_MAX_MS) }.onFailure { logError("audio_start_failed", it) }
    }

    fun stopSound() {
        runCatching { jsAudioStop() }
    }

    /** Shows (or replaces, same [tag]) a system notification when allowed. Names never go in by default. */
    suspend fun notify(tag: String, title: String, body: String) {
        if (notificationPermission() != "granted") return
        runCatching { jsShowNotification(tag, title, body).await<JsString>().toString() }
            .onSuccess { if (it != "ok") logCode("notify_$it") }
            .onFailure { logError("notify_failed", it) }
    }

    fun closeNotification(tag: String) {
        runCatching { jsCloseNotification(tag) }
    }
}

private fun jsAudioInstall(onUnlocked: () -> Unit): Unit = js(
    """(() => {
        const A = globalThis.__dosisAudio = globalThis.__dosisAudio || {ctx: null, timer: null, until: 0};
        const unlock = () => {
            try {
                const AC = globalThis.AudioContext || globalThis.webkitAudioContext;
                if (!AC) return;
                if (!A.ctx) A.ctx = new AC();
                const ctx = A.ctx;
                const p = ctx.resume ? ctx.resume() : null;
                const done = () => {
                    if (ctx.state === 'running' && !A.unlocked) {
                        A.unlocked = true;
                        document.removeEventListener('pointerdown', unlock, true);
                        document.removeEventListener('keydown', unlock, true);
                        onUnlocked();
                    }
                };
                if (p && p.then) p.then(done, () => {}); else done();
            } catch (e) { /* stays locked */ }
        };
        document.addEventListener('pointerdown', unlock, true);
        document.addEventListener('keydown', unlock, true);
    })()"""
)

private fun jsAudioRunning(): Boolean = js("!!(globalThis.__dosisAudio && globalThis.__dosisAudio.ctx && globalThis.__dosisAudio.ctx.state === 'running')")

/** Beeps three times every 2 s until [maxMs] or [jsAudioStop]. Returns false while the context is locked. */
private fun jsAudioStart(maxMs: Int): Boolean = js(
    """(() => {
        const A = globalThis.__dosisAudio;
        if (!A || !A.ctx || A.ctx.state !== 'running') return false;
        const ctx = A.ctx;
        if (A.timer) clearInterval(A.timer);
        A.until = Date.now() + maxMs;
        const burst = () => {
            if (Date.now() > A.until) { clearInterval(A.timer); A.timer = null; return; }
            const t0 = ctx.currentTime;
            for (let i = 0; i < 3; i++) {
                const o = ctx.createOscillator();
                const g = ctx.createGain();
                o.type = 'sine';
                o.frequency.value = 880;
                g.gain.setValueAtTime(0.0001, t0 + i * 0.3);
                g.gain.exponentialRampToValueAtTime(0.4, t0 + i * 0.3 + 0.02);
                g.gain.exponentialRampToValueAtTime(0.0001, t0 + i * 0.3 + 0.2);
                o.connect(g).connect(ctx.destination);
                o.start(t0 + i * 0.3);
                o.stop(t0 + i * 0.3 + 0.22);
            }
        };
        burst();
        A.timer = setInterval(burst, 2000);
        return true;
    })()"""
)

private fun jsAudioStop(): Unit = js("(() => { const A = globalThis.__dosisAudio; if (A && A.timer) { clearInterval(A.timer); A.timer = null; } })()")

/** Our service worker only shows notifications and focuses the tab on click: no fetch handler, no cache. */
private fun jsRegisterServiceWorker(): Unit = js(
    "(() => { if (navigator.serviceWorker && location.protocol !== 'file:') navigator.serviceWorker.register('sw.js', {scope: './'}).catch(() => console.warn('dosis: sw_register_failed')); })()"
)

private fun jsShowNotification(tag: String, title: String, body: String): Promise<JsString> = js(
    """(async () => {
        const opts = {tag: tag, body: body, renotify: true, requireInteraction: true};
        try {
            if (navigator.serviceWorker) {
                const reg = await Promise.race([
                    navigator.serviceWorker.ready,
                    new Promise((r) => setTimeout(() => r(null), 3000)),
                ]);
                if (reg && reg.showNotification) { await reg.showNotification(title, opts); return 'ok'; }
            }
        } catch (e) { /* fall through */ }
        try { new Notification(title, opts); return 'ok'; } catch (e) { return 'unavailable'; }
    })()"""
)

private fun jsCloseNotification(tag: String): Unit = js(
    """(async () => {
        try {
            if (!navigator.serviceWorker) return;
            const reg = await navigator.serviceWorker.getRegistration();
            if (!reg) return;
            for (const n of await reg.getNotifications({tag: tag})) n.close();
        } catch (e) { /* nothing to close */ }
    })()"""
)
