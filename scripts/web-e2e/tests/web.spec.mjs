// Gate G3 (web) checks that need no server: see docs/web.md. Synthetic data only ("Testamol", "Placebina").
import fs from 'node:fs';
import { test, expect, tap, tab, button, text, open, importFixture, NAMES, CSP, BEFORE_FIRST_DOSE } from './lib.mjs';

test('index.html: CSP meta exactly as planned, no inline script', async ({ page }) => {
    const html = await (await page.request.get('/index.html')).text();
    expect(html).toContain(`content="${CSP}"`);
    expect(html).not.toMatch(/<script(?![^>]*\bsrc=)[^>]*>/);
    await page.goto('/');
    const meta = await page.locator('meta[http-equiv="Content-Security-Policy"]').getAttribute('content');
    expect(meta).toBe(CSP);
});

test('import → Today shows the slots; reload keeps them', async ({ page }) => {
    await page.clock.install({ time: BEFORE_FIRST_DOSE });
    await open(page);
    await importFixture(page);
    for (const n of NAMES) await expect(text(page, n).first()).toBeAttached();
    await page.reload();
    // Acknowledged once: no card again; the data came back from OPFS.
    await expect(text(page, 'Testamol').first()).toBeAttached({ timeout: 20_000 });
    await expect(button(page, 'I understand')).toHaveCount(0);
});

test('second tab: locked screen, then "Use here" moves Dosis', async ({ page, context }) => {
    await open(page);
    const second = await context.newPage();
    await second.goto('/');
    await expect(text(second, 'Dosis is already open in another tab.')).toBeAttached({ timeout: 20_000 });
    await tap(second, button(second, 'Use here'));
    await expect(second.getByRole('tab', { name: 'Today' })).toBeAttached({ timeout: 30_000 });
    await expect(text(page, 'Dosis is already open in another tab.')).toBeAttached({ timeout: 20_000 });
});

test('reminder: clock fast-forward → in-page alarm + system notification; Take all logs it', async ({ page, context }) => {
    await context.grantPermissions(['notifications']);
    await page.clock.install({ time: BEFORE_FIRST_DOSE });
    await open(page);
    await importFixture(page);
    await page.mouse.click(5, 300); // a click unlocks the sound, as a user would
    await expect(text(page, 'Sound is off until you click')).toHaveCount(0);
    await page.clock.fastForward('10:30');
    await page.clock.runFor(2_000);
    await expect(text(page, '9:00 AM · 2 medicines').first()).toBeAttached({ timeout: 20_000 });
    await expect.poll(async () => page.evaluate(async () => {
        const reg = await navigator.serviceWorker.getRegistration();
        return reg ? (await reg.getNotifications()).map((n) => n.title + ' | ' + n.body) : [];
    }), { timeout: 15_000 }).toEqual(['Person 1 · 9:00 AM · 2 medicines | Open Dosis to see which ones and log them.']);
    await tap(page, button(page, 'Take all').first());
    await expect(text(page, '9:00 AM · 2 medicines')).toHaveCount(0, { timeout: 15_000 });
    await expect(text(page, 'Taken').first()).toBeAttached({ timeout: 15_000 });
    await expect.poll(async () => page.evaluate(async () => {
        const reg = await navigator.serviceWorker.getRegistration();
        return reg ? (await reg.getNotifications()).length : 0;
    }), { timeout: 15_000 }).toBe(0);
});

test('catch-up: a dose missed while the computer slept rings with the catch-up copy', async ({ page, context }) => {
    await context.grantPermissions(['notifications']);
    await page.clock.install({ time: BEFORE_FIRST_DOSE });
    await open(page);
    await importFixture(page);
    // Timers don't run while "asleep": jump 40 minutes at once (09:30, the 09:00 slot never rang).
    await page.clock.fastForward('40:00');
    await page.clock.runFor(2_000);
    const copy = 'Due at 9:00 AM while this computer was asleep. Check your phone first: it may already be logged there. Never take a dose again to catch up.';
    await expect(text(page, copy).first()).toBeAttached({ timeout: 20_000 });
    await expect.poll(async () => page.evaluate(async () => {
        const reg = await navigator.serviceWorker.getRegistration();
        return reg ? (await reg.getNotifications()).map((n) => n.body) : [];
    }), { timeout: 15_000 }).toEqual([copy]);
});

test.describe('es-MX', () => {
    test.use({ locale: 'es-MX' });
    test('Spanish copy and plurals', async ({ page }) => {
        await page.clock.install({ time: BEFORE_FIRST_DOSE });
        await page.goto('/');
        await expect(text(page, 'Antes de empezar')).toBeAttached({ timeout: 20_000 });
        await expect(text(page, 'El sonido está apagado hasta que hagas clic en cualquier parte de Dosis')).toBeAttached();
        await tap(page, button(page, 'Entendido'));
        await expect(button(page, 'Entendido')).toHaveCount(0);
        await importFixture(page, 'Importar receta', 'Receta importada');
        await page.clock.fastForward('10:30');
        await page.clock.runFor(2_000);
        await expect(text(page, '· 2 medicinas').first()).toBeAttached({ timeout: 20_000 });
        await expect(button(page, 'Tomé todas').first()).toBeAttached();
    });
});

test('export downloads a valid backup JSON', async ({ page }) => {
    await page.clock.install({ time: BEFORE_FIRST_DOSE });
    await open(page);
    await importFixture(page);
    await tab(page, 'Settings');
    const download = page.waitForEvent('download');
    await tap(page, button(page, 'Export backup (JSON)'));
    const d = await download;
    expect(d.suggestedFilename()).toMatch(/^dosis-backup-2026-12-15\.json$/);
    const backup = JSON.parse(fs.readFileSync(await d.path(), 'utf8'));
    expect(backup.format).toBe('dosis.backup');
    expect(backup.medications.map((m) => m.name).sort()).toEqual(['Placebina', 'Testamol']);
    expect(backup.doses.length).toBe(18);
});

test('delete Dosis data from this browser empties everything', async ({ page }) => {
    await open(page);
    await importFixture(page);
    await tab(page, 'Settings');
    await tap(page, button(page, 'Delete Dosis data from this browser'));
    await expect(text(page, 'This deletes your medicines, history and server connection from this browser only.')).toBeAttached();
    await tap(page, button(page, 'Delete from this browser'));
    // The page reloads as a first run: the card again, no medicines.
    await expect(button(page, 'I understand')).toBeAttached({ timeout: 30_000 });
    await expect(text(page, 'No medicines yet')).toBeAttached();
    const left = await page.evaluate(async () => {
        const keys = Object.keys(localStorage);
        const root = await navigator.storage.getDirectory();
        const opfs = [];
        for await (const name of root.keys()) opfs.push(name);
        const idb = indexedDB.databases ? (await indexedDB.databases()).map((d) => d.name) : [];
        return { keys, opfs, idb };
    });
    // Only what the fresh start recreated: an empty database (sahpool dir) and settings without user data.
    expect(left.idb).toEqual([]);
    expect(left.opfs.filter((n) => n !== '.dosis')).toEqual([]);
    expect(left.keys.filter((k) => k.startsWith('dosis.web.'))).toEqual([]);
});

test('unsupported browser: plain HTML page', async ({ page }) => {
    await page.addInitScript(() => { delete globalThis.WebAssembly; });
    await page.goto('/');
    await expect(page.locator('#unsupported')).toBeVisible();
    await expect(page.locator('#unsupported')).toContainText("This browser can't run Dosis.");
    await expect(page.locator('#unsupported')).toContainText('Este navegador no puede ejecutar Dosis.');
});

test.describe('phone', () => {
    test.use({
        viewport: { width: 390, height: 844 }, isMobile: true, hasTouch: true,
        userAgent: 'Mozilla/5.0 (iPhone; CPU iPhone OS 18_0 like Mac OS X) AppleWebKit/605.1.15 (KHTML, like Gecko) Version/18.0 Mobile/15E148 Safari/604.1',
    });
    test('mobile browser → "use the app"', async ({ page }) => {
        await page.goto('/');
        await expect(text(page, 'On a phone, use the Dosis app: this web version can\'t ring reliably.')).toBeAttached({ timeout: 20_000 });
    });
});
