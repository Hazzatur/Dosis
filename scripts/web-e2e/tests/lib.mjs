// Shared helpers of the web e2e tests. Synthetic data only ("Testamol", "Placebina").
import { test as base, expect } from 'playwright/test';
import path from 'node:path';
import { fileURLToPath } from 'node:url';

export { expect };

const here = path.dirname(fileURLToPath(import.meta.url));
export const FIXTURE = path.join(here, '..', 'fixtures', 'synthetic-prescription.json');
/** v0.7: a synthetic two-person household (dosis.backup v2): Uno (default person) + Dos, all doses at 9:00 AM. */
export const HOUSEHOLD = path.join(here, '..', 'fixtures', 'synthetic-household.backup.json');
export const NAMES = ['Testamol', 'Placebina'];
/** Also never in the browser console: the household fixture's medicine and person names. */
export const HOUSEHOLD_NAMES = ['Vitaminex', 'Persona Uno', 'Persona Dos'];
export const CSP = "default-src 'self'; script-src 'self' 'wasm-unsafe-eval'; worker-src 'self'; connect-src 'self'; " +
    "img-src 'self' data: blob:; style-src 'self' 'unsafe-inline'; object-src 'none'; base-uri 'none'";
// 08:50 in Mexico City; the fixture's first doses are at 09:00 (15:00 UTC).
export const BEFORE_FIRST_DOSE = new Date('2026-12-15T14:50:00Z');

/** Aborts and records every request that is not same-origin; keeps every console line of the context's pages. */
export async function guardContext(context, origin, foreign, consoleLines) {
    await context.route('**/*', (route) => {
        const url = route.request().url();
        if (url.startsWith(origin + '/') || url.startsWith('blob:') || url.startsWith('data:')) return route.continue();
        foreign.push(url);
        return route.abort();
    });
    context.on('page', (p) => {
        p.on('console', (m) => consoleLines.push(m.text()));
        p.on('pageerror', (e) => consoleLines.push('pageerror ' + e.message));
    });
}

/** No foreign request, and no console line with a medicine name (or any of [secrets]). */
export function assertClean(foreign, consoleLines, secrets = []) {
    expect(foreign, 'non-same-origin requests').toEqual([]);
    const leaks = consoleLines.filter((l) => [...NAMES, ...HOUSEHOLD_NAMES, ...secrets].some((n) => l.includes(n)));
    expect(leaks.length, 'console lines with medicine names or secrets').toBe(0);
}

/**
 * Every test: EVERY request that is not same-origin is aborted and fails the test; every console message is kept and
 * must not contain a medicine name.
 */
export const test = base.extend({
    guard: [async ({ context, baseURL }, use) => {
        const foreign = [];
        const consoleLines = [];
        await guardContext(context, new URL(baseURL).origin, foreign, consoleLines);
        await use({ foreign, consoleLines });
        assertClean(foreign, consoleLines);
    }, { auto: true }],
});

/** Clicks a Compose a11y node at its centre (locator.click() can't reach the canvas). Scrolls it into view first. */
export async function tap(page, locator, { bottomBar = 90 } = {}) {
    await expect(locator).toBeAttached({ timeout: 20_000 });
    const vp = page.viewportSize();
    for (let i = 0; i < 30; i++) {
        const b = await locator.boundingBox();
        // Content must clear the bottom tab bar; the tabs themselves live there.
        if (b && b.y >= 0 && b.y + b.height <= vp.height - bottomBar) {
            await page.mouse.click(b.x + b.width / 2, b.y + b.height / 2);
            return;
        }
        // Scroll the element towards the middle, then let Compose update its a11y tree before measuring again.
        await page.mouse.move(vp.width / 2, vp.height / 2);
        await page.mouse.wheel(0, b ? Math.max(-400, Math.min(400, b.y - vp.height / 3)) : 300);
        await page.waitForTimeout(400);
    }
    throw new Error('not reachable: ' + locator);
}

export const tab = (page, name) => tap(page, page.getByRole('tab', { name }), { bottomBar: 0 });
export const button = (page, name) => page.getByRole('button', { name, exact: true });
export const text = (page, t) => page.getByText(t, { exact: false });

export async function open(page, { acknowledge = true } = {}) {
    await page.goto('/');
    if (acknowledge) {
        const ok = button(page, /^(I understand|Entendido)$/);
        await tap(page, ok);
        await expect(ok).toHaveCount(0);
    }
}

export async function importFixture(page, label = 'Import prescription', done = 'Prescription imported', file = FIXTURE) {
    const chooser = page.waitForEvent('filechooser');
    await tap(page, button(page, label).first());
    await (await chooser).setFiles(file);
    await expect(text(page, done)).toBeVisible({ timeout: 20_000 });
}

/** Settings → "Restore from backup…" → Merge, then back to Today. */
export async function restoreBackup(page, file) {
    await tab(page, 'Settings');
    const chooser = page.waitForEvent('filechooser');
    await tap(page, button(page, 'Restore from backup…'));
    await (await chooser).setFiles(file);
    await tap(page, button(page, 'Merge'));
    await expect(text(page, 'Reminders recalculated.').first()).toBeAttached({ timeout: 20_000 });
    await tab(page, 'Today');
}

/** The service worker's visible notifications as "title | body", sorted. */
export async function notifications(page) {
    return page.evaluate(async () => {
        const reg = await navigator.serviceWorker.getRegistration();
        return reg ? (await reg.getNotifications()).map((n) => n.title + ' | ' + n.body).sort() : [];
    });
}

/** One key of the web settings store (localStorage "dosis.settings", typed values), or undefined. */
export async function setting(page, key) {
    return page.evaluate((k) => {
        const raw = localStorage.getItem('dosis.settings');
        const v = raw ? JSON.parse(raw)[k] : undefined;
        return v ? v[1] : undefined;
    }, key);
}
