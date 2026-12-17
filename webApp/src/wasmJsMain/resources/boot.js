// Dosis web loader (no inline scripts: the CSP forbids them). Checks what Dosis needs before loading the app;
// otherwise the plain-HTML "can't run here" text stays. Never logs anything but codes.
(function () {
    'use strict';
    function show(code) {
        var s = document.getElementById('static');
        if (!s || s.hidden) return;
        document.getElementById('loading').hidden = true;
        document.getElementById('unsupported').hidden = false;
        console.warn('dosis: unsupported ' + code);
    }
    function wasmGc() {
        try {
            // A module with one struct type (GC proposal), as in wasm-feature-detect.
            return typeof WebAssembly === 'object' &&
                WebAssembly.validate(new Uint8Array([0, 97, 115, 109, 1, 0, 0, 0, 1, 5, 1, 95, 1, 120, 0]));
        } catch (e) { return false; }
    }
    var missing = !wasmGc() ? 'wasm-gc'
        : !(window.Worker) ? 'worker'
        : !(window.Promise && window.fetch) ? 'fetch'
        : null;
    if (missing) { show(missing); return; }
    // Anything failing before the app draws (e.g. an engine without a Wasm feature Kotlin needs).
    window.addEventListener('error', function () { show('load-error'); });
    window.addEventListener('unhandledrejection', function () { show('load-rejection'); });
    var s = document.createElement('script');
    s.src = 'dosis.js';
    s.onerror = function () { show('script'); };
    document.head.appendChild(s);
})();
