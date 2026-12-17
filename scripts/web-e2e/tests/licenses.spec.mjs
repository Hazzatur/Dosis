// v0.8 item 1 (web): Settings → About → Open-source licenses. No server, no medicine data.
import fs from 'node:fs';
import path from 'node:path';
import { fileURLToPath } from 'node:url';
import { test, expect, tap, tab, button, text, open } from './lib.mjs';

/** The repository root: run.sh copies the tests to build/web-e2e/suite, so walk up to the folder holding LICENSE. */
function repoRoot() {
    let dir = path.dirname(fileURLToPath(import.meta.url));
    while (!(fs.existsSync(path.join(dir, 'LICENSE')) && fs.existsSync(path.join(dir, 'settings.gradle.kts')))) {
        const up = path.dirname(dir);
        if (up === dir) throw new Error('repository root not found');
        dir = up;
    }
    return dir;
}

/**
 * Wheels the licenses list until [locator] is in the a11y tree (LazyColumn rows exist only when near view): down in
 * small steps, then back up, so a row passed between two checks on a slow machine (CI) is still found.
 */
async function scrollUntil(page, locator) {
    const vp = page.viewportSize();
    for (const dy of [250, -250]) {
        for (let i = 0; i < 120; i++) {
            if (await locator.count() > 0) return;
            await page.mouse.move(vp.width / 2, vp.height / 2);
            await page.mouse.wheel(0, dy);
            await page.waitForTimeout(300);
        }
    }
    throw new Error('never appeared: ' + locator);
}

test('the web build serves the GPL text byte-identical to LICENSE', async ({ page }) => {
    const res = await page.request.get('/composeResources/com.hazzatur.dosis.ui.res/files/licenses/GPL-3.0.txt');
    expect(res.status()).toBe(200);
    expect(Buffer.compare(await res.body(), fs.readFileSync(path.join(repoRoot(), 'LICENSE')))).toBe(0);
});

test('open licenses → GPL text, web rows, one section per license → Esc closes', async ({ page }) => {
    await open(page);
    await tab(page, 'Settings');
    await tap(page, button(page, 'Open-source licenses'));
    await expect(text(page, 'Dosis is free software under the GNU General Public License')).toBeAttached({ timeout: 20_000 });
    // The Settings column is replaced, not covered.
    await expect(text(page, 'Appearance')).toHaveCount(0);
    await expect(text(page, 'github.com/Hazzatur/Dosis').first()).toBeAttached();

    // GPL-3.0: loaded from Compose resources on demand (same origin; the guard fails any other request).
    await tap(page, text(page, 'Show license text').first());
    await expect(text(page, 'GNU GENERAL PUBLIC LICENSE Version 3, 29 June 2007')).toBeAttached({ timeout: 20_000 });
    await tap(page, text(page, 'Hide license text').first());
    await expect(text(page, 'GNU GENERAL PUBLIC LICENSE Version 3, 29 June 2007')).toHaveCount(0, { timeout: 10_000 });

    // Web rows: Skia's bundle, the font, js-joda, qrcode-kotlin; no desktop-only row.
    await scrollUntil(page, text(page, 'Skia and the libraries it bundles'));
    await scrollUntil(page, text(page, 'js-joda (core and time zones)'));
    await scrollUntil(page, text(page, 'Noto Sans (DosisSans font subset)'));
    await scrollUntil(page, text(page, 'qrcode-kotlin'));
    await expect(text(page, 'dbus-java')).toHaveCount(0);
    // The font's license section exists only on the web.
    await scrollUntil(page, page.getByRole('heading', { name: 'SIL Open Font License 1.1' }));

    // Esc is Back on the web: Settings again.
    await page.keyboard.press('Escape');
    await expect(button(page, 'Open-source licenses')).toBeAttached({ timeout: 15_000 });
    await expect(text(page, 'GNU GENERAL PUBLIC LICENSE')).toHaveCount(0);
});
