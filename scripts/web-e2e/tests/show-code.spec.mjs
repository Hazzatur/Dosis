// v0.8 Show connect code on the web (run by sync-e2e.sh, playwright.sync.config.mjs). Profile A, connected, shows its
// code: confirm first (with the computer line), then the QR (described by host only), the address and the token as two
// labelled values; the token never reaches the DOM or the accessibility tree; it closes by itself after 2 minutes
// (page.clock, redteam L2) and says so. Profile B then connects by TYPING A's token the way it is shown, in groups of 4
// with spaces: spaces don't matter (ConnectInput.resolve). Throw-away tokens from sync-e2e.sh only.
import { expect, guardContext, assertClean, tap, tab, button, text, open } from './lib.mjs';
import { test } from 'playwright/test';

const BASE = process.env.DOSIS_SYNC_BASE;
const TOKEN = process.env.DOSIS_TOKEN_A;
const HOST = BASE ? new URL(BASE).hostname : '';
const QR = `QR connect code for ${HOST}`;
const TOKEN_A11Y = 'Token, hidden from screen readers';

test.skip(!BASE || !TOKEN, 'needs sync-e2e.sh');

/** Settings → Connect… with [token] typed into the token field (the server address typed too). */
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
    await tap(page, button(page, /^(Save copy and connect|Connect)$/));
    await expect(text(page, 'Connected and synced.')).toBeAttached({ timeout: 60_000 });
    await tap(page, button(page, 'Close'));
    await expect(text(page, 'Connected and synced.')).toHaveCount(0);
    await page.waitForTimeout(500);
}

/** Everything a page exposes as markup or accessibility text (the token must be in neither). */
async function exposed(page) {
    const html = await page.content();
    const aria = await page.locator('body').ariaSnapshot().catch(() => '');
    return html + '\n' + aria;
}

test('show connect code: confirm, QR by host only, token never in the DOM, 2-minute close; typed with spaces connects', async ({ browser }) => {
    const origin = new URL(BASE).origin;
    const foreign = [];
    const lines = [];
    const contexts = [];
    const pages = [];
    for (let i = 0; i < 2; i++) {
        const ctx = await browser.newContext();
        await guardContext(ctx, origin, foreign, lines);
        const page = await ctx.newPage();
        await page.clock.install({ time: Date.now() });
        contexts.push(ctx);
        pages.push(page);
    }
    const [a, b] = pages;

    await open(a);
    await connect(a, TOKEN);
    await tab(a, 'Settings');

    // Confirm first: the warning and the computer line; no code anywhere yet.
    await tap(a, button(a, 'Show connect code'));
    await expect(text(a, 'Show your connect code?')).toBeAttached();
    await expect(text(a, 'On a computer, screenshots, screen sharing and remote-desktop apps can capture it.')).toBeAttached();
    await expect(a.getByLabel(QR, { exact: true })).toHaveCount(0);
    expect(await exposed(a)).not.toContain(TOKEN);
    await tap(a, button(a, 'Show code'));

    // The code dialog: QR described by host, address and token as two labelled values, footer, Hide.
    await expect(a.getByLabel(QR, { exact: true })).toBeAttached({ timeout: 15_000 });
    await expect(a.getByLabel(TOKEN_A11Y, { exact: true })).toBeAttached();
    await expect(a.getByText('Server address', { exact: true })).toBeAttached();
    await expect(a.getByText('Token', { exact: true })).toBeAttached();
    await expect(text(a, BASE.replace(/\/$/, '')).first()).toBeAttached();
    await expect(text(a, 'Closes by itself after 2 minutes or when you leave Dosis.')).toBeAttached();
    const shown = await exposed(a);
    expect(shown).not.toContain(TOKEN);
    expect(shown).not.toContain(TOKEN.slice(8, 20));
    await tap(a, button(a, 'Hide code'), { bottomBar: 0 }); // the dialog's own button bar, over the tabs
    await expect(a.getByLabel(QR, { exact: true })).toHaveCount(0);
    await expect(text(a, 'The code was hidden.')).toHaveCount(0);

    // Shown again, then 2 minutes pass: hidden by itself, and the card says why.
    await tap(a, button(a, 'Show connect code'));
    await tap(a, button(a, 'Show code'));
    await expect(a.getByLabel(QR, { exact: true })).toBeAttached({ timeout: 15_000 });
    await a.clock.runFor(60_000);
    await expect(a.getByLabel(QR, { exact: true })).toBeAttached();
    await a.clock.runFor(61_000);
    await expect(a.getByLabel(QR, { exact: true })).toHaveCount(0, { timeout: 10_000 });
    await expect(text(a, 'The code was hidden. Show it again if you still need it.')).toBeAttached();

    // B types A's token as it is shown on screen: groups of 4 separated by spaces.
    await open(b);
    await connect(b, TOKEN.match(/.{1,4}/g).join(' '));

    assertClean(foreign, lines, [TOKEN]);
    for (const c of contexts) await c.close();
});
