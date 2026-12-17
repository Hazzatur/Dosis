// OPFS upgrade (plan §11 G2): data created by the v0.6 web dist is opened by this dist on the SAME origin, so the
// database (Room v2 in OPFS, sahpool) is migrated to v3 in place. Needs the v0.6 dist unpacked in DOSIS_V06_DIST (run.sh
// does it from dosis-web-0.6.0.tar.gz when it finds one); skipped otherwise. Port: DOSIS_UPGRADE_PORT (18100-18199).
import { spawn } from 'node:child_process';
import path from 'node:path';
import { fileURLToPath } from 'node:url';
import {
    test, expect, open, text, importFixture, guardContext, assertClean, setting, notifications, BEFORE_FIRST_DOSE,
} from './lib.mjs';

const here = path.dirname(fileURLToPath(import.meta.url));
const V06 = process.env.DOSIS_V06_DIST;
const PORT = Number(process.env.DOSIS_UPGRADE_PORT || 18133);
const ORIGIN = `http://127.0.0.1:${PORT}`;

/** Starts serve.mjs on PORT and waits until it answers. */
async function serve(dir) {
    const proc = spawn(process.execPath, [path.join(here, '..', 'serve.mjs'), dir, String(PORT)], { stdio: 'ignore' });
    for (let i = 0; i < 100; i++) {
        try {
            if ((await fetch(`${ORIGIN}/index.html`)).ok) return proc;
        } catch { /* not yet */ }
        await new Promise((r) => setTimeout(r, 100));
    }
    proc.kill();
    throw new Error('server did not start');
}

async function stop(proc) {
    const done = new Promise((r) => proc.once('exit', r));
    proc.kill();
    await done;
}

test('OPFS: a v0.6 database opens in this version, migrated, and rings with the person label', async ({ browser }) => {
    test.skip(!V06, 'no v0.6 web dist (DOSIS_V06_DIST)');
    const context = await browser.newContext({
        baseURL: ORIGIN + '/', timezoneId: 'America/Mexico_City', locale: 'en-US', viewport: { width: 1280, height: 800 },
    });
    const foreign = [];
    const lines = [];
    await guardContext(context, ORIGIN, foreign, lines);
    await context.grantPermissions(['notifications']);
    let server = await serve(V06);
    try {
        const old = await context.newPage();
        await old.clock.install({ time: BEFORE_FIRST_DOSE });
        await open(old);
        await importFixture(old);
        await expect(text(old, 'Testamol').first()).toBeAttached();
        await old.close();
        await stop(server);

        server = await serve(process.env.DOSIS_DIST);
        const page = await context.newPage();
        await page.goto('/');
        // Acknowledged under v0.6: no first-run card, and the naming prompt stays possible (not a fresh install).
        await expect(page.getByRole('tab', { name: 'Today' })).toBeAttached({ timeout: 30_000 });
        await expect(text(page, 'Testamol').first()).toBeAttached({ timeout: 20_000 });
        await expect(text(page, 'Placebina').first()).toBeAttached();
        expect(await setting(page, 'person_prompt_done')).not.toBe(true);
        await page.clock.fastForward('10:30');
        await page.clock.runFor(2_000);
        await expect(text(page, 'Person 1 · 9:00 AM · 2 medicines').first()).toBeAttached({ timeout: 20_000 });
        await expect.poll(() => notifications(page), { timeout: 15_000 })
            .toEqual(['Person 1 · 9:00 AM · 2 medicines | Open Dosis to see which ones and log them.']);
        await page.close();
    } finally {
        await context.close();
        await stop(server);
    }
    assertClean(foreign, lines);
});
