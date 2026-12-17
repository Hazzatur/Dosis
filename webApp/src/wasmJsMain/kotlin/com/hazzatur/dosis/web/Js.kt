package com.hazzatur.dosis.web

import kotlin.js.Promise

// Small browser helpers. JS snippets never build HTML from strings (textContent only) and never log anything but codes.

/** Logs a short machine code (never names, doses, notes, vitals or tokens). */
fun logCode(code: String): Unit = js("console.warn('dosis: ' + code)")

/** [logCode] for a caught exception: its class name only (messages can quote data). */
fun logError(code: String, e: Throwable) = logCode(code + " " + (e::class.simpleName ?: "Error"))

fun nowMs(): Double = js("Date.now()")

fun localStorageGet(key: String): String? = js("(() => { try { return localStorage.getItem(key); } catch (e) { return null; } })()")

fun localStorageSet(key: String, value: String): Boolean =
    js("(() => { try { localStorage.setItem(key, value); return true; } catch (e) { return false; } })()")

fun localStorageRemove(key: String): Unit = js("(() => { try { localStorage.removeItem(key); } catch (e) {} })()")

fun sessionStorageGet(key: String): String? = js("(() => { try { return sessionStorage.getItem(key); } catch (e) { return null; } })()")

fun sessionStorageSet(key: String, value: String?): Unit =
    js("(() => { try { if (value == null) sessionStorage.removeItem(key); else sessionStorage.setItem(key, value); } catch (e) {} })()")

fun reloadPage(): Unit = js("location.reload()")

/** Phones and tablets: the web version can't ring reliably there (the app can). */
fun isMobileBrowser(): Boolean = js(
    """(() => {
        try {
            if (navigator.userAgentData && typeof navigator.userAgentData.mobile === 'boolean' && navigator.userAgentData.mobile) return true;
            const ua = navigator.userAgent || '';
            if (/Android|iPhone|iPad|iPod|Mobile|Silk|Kindle/i.test(ua)) return true;
            // iPadOS reports itself as a Mac.
            return navigator.platform === 'MacIntel' && navigator.maxTouchPoints > 1;
        } catch (e) { return false; }
    })()"""
)

/** Hides the plain-HTML loading/unsupported text once Compose owns the page. */
fun hideStaticPage(): Unit = js("(() => { const e = document.getElementById('static'); if (e) e.hidden = true; })()")

fun onDocumentEvent(type: String, handler: () -> Unit): Unit =
    js("document.addEventListener(type, () => handler(), {capture: true})")

fun onWindowEvent(type: String, handler: (Boolean) -> Unit): Unit =
    js("window.addEventListener(type, (e) => handler(!!(e && e.persisted)), {capture: true})")

fun isDocumentVisible(): Boolean = js("document.visibilityState === 'visible'")

// ---- storage ----

/** Asks the browser not to evict our storage. Resolves true when granted. */
fun storagePersist(): Promise<JsBoolean> =
    js("(navigator.storage && navigator.storage.persist) ? navigator.storage.persist().catch(() => false) : Promise.resolve(false)")

fun storagePersisted(): Promise<JsBoolean> =
    js("(navigator.storage && navigator.storage.persisted) ? navigator.storage.persisted().catch(() => false) : Promise.resolve(false)")

fun hasOpfs(): Boolean = js("!!(navigator.storage && navigator.storage.getDirectory)")

fun hasWebLocks(): Boolean = js("!!(navigator.locks && navigator.locks.request)")

// ---- notifications ----

/** "granted", "denied", "default" or "unsupported". */
fun notificationPermission(): String = js("(typeof Notification === 'undefined') ? 'unsupported' : Notification.permission")

fun requestNotificationPermission(): Promise<JsString> =
    js("(typeof Notification === 'undefined') ? Promise.resolve('unsupported') : Promise.resolve(Notification.requestPermission()).catch(() => 'denied')")
