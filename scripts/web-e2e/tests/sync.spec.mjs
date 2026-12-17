// Same-origin sync (run by sync-e2e.sh): two browser profiles of one user connect to the Dosis server behind Caddy.
// What a phone would see is played by profile B: a dose taken on A stops B ringing (ringing-pull loop).
import fs from 'node:fs';
import { expect, guardContext, assertClean, tap, tab, button, text, open, importFixture } from './lib.mjs';
import { test as base } from 'playwright/test';

const BASE = process.env.DOSIS_SYNC_BASE;
const TOKENS = [process.env.DOSIS_TOKEN_A, process.env.DOSIS_TOKEN_B];
const test = base;

/** The fixture, but with the first doses 3 minutes from now (real time: the server's clock is real). */
function prescription(file, firstAt) {
    const rx = JSON.parse(fs.readFileSync(new URL('../fixtures/synthetic-prescription.json', import.meta.url), 'utf8'));
    for (const m of rx.medications) m.schedule.rule.anchor = new Date(firstAt).toISOString().replace('.000', '');
    fs.writeFileSync(file, JSON.stringify(rx));
    return file;
}

async function connect(page, token) {
    await tab(page, 'Settings');
    await tap(page, button(page, 'Connect…'));
    await page.waitForTimeout(800); // dialog enter animation
    for (const [field, value] of [['Server address', BASE.replace(/\/$/, '')], ['Token', token]]) {
        await tap(page, page.getByRole('textbox', { name: field }));
        await page.waitForTimeout(300); // focus moves to Compose's hidden input
        await page.keyboard.type(value);
    }
    await page.waitForTimeout(300);
    await tap(page, button(page, 'Next'));
    await expect(text(page, 'Merge data with the server?')).toBeAttached({ timeout: 30_000 });
    // v0.7: a device that already has medicines names their person first (plan §4.7, DECIDED 7).
    const name = page.getByRole('textbox', { name: 'Name' });
    if (await name.count()) {
        await tap(page, name);
        await page.waitForTimeout(300);
        await page.keyboard.type('Persona Uno');
        await page.waitForTimeout(300);
    }
    // A dialog button: no tab bar under it (v0.8's Short label field made the dialog reach the bottom 90 px).
    await tap(page, button(page, 'Save copy and connect'), { bottomBar: 0 });
    await expect(text(page, 'Connected and synced.')).toBeAttached({ timeout: 60_000 });
    await tap(page, button(page, 'Close'));
    await expect(text(page, 'Connected and synced.')).toHaveCount(0);
    await page.waitForTimeout(500);
}

test.skip(!BASE || !TOKENS[0] || !TOKENS[1], 'needs sync-e2e.sh');

test('two browsers, one server: data syncs; Take all on A stops B ringing', async ({ browser }, info) => {
    const origin = new URL(BASE).origin;
    const foreign = [];
    const lines = [];
    const now = Date.now();
    const firstAt = Math.ceil(now / 60_000) * 60_000 + 3 * 60_000;
    const rx = prescription(info.outputPath('rx.json'), firstAt);
    const pages = [];
    for (let i = 0; i < 2; i++) {
        const ctx = await browser.newContext();
        await ctx.grantPermissions(['notifications']);
        await guardContext(ctx, origin, foreign, lines);
        const page = await ctx.newPage();
        await page.clock.install({ time: now });
        pages.push(page);
    }
    const [a, b] = pages;

    await open(a);
    await importFixture(a, 'Import prescription', 'Prescription imported', rx);
    await connect(a, TOKENS[0]);
    // The merge wrote a safety copy first (OPFS).
    expect(await a.evaluate(async () => {
        const dir = await (await navigator.storage.getDirectory()).getDirectoryHandle('safety-copies');
        const names = [];
        for await (const n of dir.keys()) names.push(n);
        return names.map((n) => n.replace(/^\d+-/, ''));
    })).toEqual(['pre-sync.json']);

    await open(b);
    await connect(b, TOKENS[1]);
    await tab(b, 'Today');
    await expect(text(b, 'Testamol').first()).toBeAttached({ timeout: 30_000 });

    // Both ring at the first dose.
    for (const p of pages) {
        await p.clock.fastForward(firstAt + 20_000 - now);
        await p.clock.runFor(2_000);
    }
    for (const p of pages) await expect(text(p, '· 2 medicines').first()).toBeAttached({ timeout: 30_000 });

    // A takes them: pushed at once; B's ringing-pull loop (every 20 s while ringing) picks it up and stops.
    await tap(a, button(a, 'Take all').first());
    await expect(text(a, '· 2 medicines')).toHaveCount(0, { timeout: 15_000 });
    await expect.poll(async () => {
        await b.clock.runFor(21_000);
        return text(b, '· 2 medicines').count();
    }, { timeout: 60_000, intervals: [2_000] }).toBe(0);
    await expect.poll(async () => b.evaluate(async () => {
        const reg = await navigator.serviceWorker.getRegistration();
        return reg ? (await reg.getNotifications()).length : 0;
    }), { timeout: 15_000 }).toBe(0);

    assertClean(foreign, lines, TOKENS);
});
