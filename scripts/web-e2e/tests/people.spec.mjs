// v0.7 multi-person on the web (plan §5.4, DECIDED 5): one alarm card + one system notification per (minute, person),
// each with the person's label; a card's Take logs exactly that person's doses. Synthetic data only.
import fs from 'node:fs';
import {
    test, expect, open, tap, button, text, tab, importFixture, restoreBackup, notifications, setting,
    BEFORE_FIRST_DOSE, HOUSEHOLD,
} from './lib.mjs';

const BODY = 'Open Dosis to see which ones and log them.';
const NINE = Date.parse('2026-12-15T15:00:00Z');

test('two people at the same minute: two cards, two notifications; Take on one logs only that person', async ({ page, context }) => {
    await context.grantPermissions(['notifications']);
    await page.clock.install({ time: BEFORE_FIRST_DOSE });
    await open(page);
    await restoreBackup(page, HOUSEHOLD);
    await page.mouse.click(5, 300); // unlocks the sound, as a user would
    await page.clock.fastForward('10:30');
    await page.clock.runFor(2_000);
    await expect(text(page, 'Uno · 9:00 AM · 2 medicines').first()).toBeAttached({ timeout: 20_000 });
    await expect(text(page, 'Dos · 9:00 AM · 1 medicine').first()).toBeAttached();
    await expect.poll(() => notifications(page), { timeout: 15_000 }).toEqual([
        `Dos · 9:00 AM · 1 medicine | ${BODY}`,
        `Uno · 9:00 AM · 2 medicines | ${BODY}`,
    ]);
    // 2+ people: each card's Take names its person. The alarm card comes first; Today's slot cards below have the same
    // per-person buttons.
    await expect(button(page, 'Take all · Uno').first()).toBeAttached();
    await tap(page, button(page, 'Take all · Dos').first());
    await expect(text(page, 'Dos · 9:00 AM')).toHaveCount(0, { timeout: 15_000 });
    await expect(text(page, 'Uno · 9:00 AM · 2 medicines').first()).toBeAttached();
    await expect.poll(() => notifications(page), { timeout: 15_000 }).toEqual([`Uno · 9:00 AM · 2 medicines | ${BODY}`]);

    // The data: Dos's 9:00 dose taken, Uno's two still pending.
    await tab(page, 'Settings');
    const download = page.waitForEvent('download');
    await tap(page, button(page, 'Export backup (JSON)'));
    const backup = JSON.parse(fs.readFileSync(await (await download).path(), 'utf8'));
    expect(backup.version).toBe(2);
    const medName = Object.fromEntries(backup.medications.map((m) => [m.id, m.name]));
    const at9 = Object.fromEntries(backup.doses.filter((d) => d.plannedAt === NINE).map((d) => [medName[d.medicationId], d.status]));
    expect(at9).toEqual({ Testamol: 'PLANNED', Placebina: 'PLANNED', Vitaminex: 'TAKEN' });
});

test('snooze on one card snoozes only that person', async ({ page, context }) => {
    await context.grantPermissions(['notifications']);
    await page.clock.install({ time: BEFORE_FIRST_DOSE });
    await open(page);
    await restoreBackup(page, HOUSEHOLD);
    await page.clock.fastForward('10:30');
    await page.clock.runFor(2_000);
    await expect(text(page, 'Uno · 9:00 AM · 2 medicines').first()).toBeAttached({ timeout: 20_000 });
    // The second card's Snooze (cards are in display order: Uno, then Dos).
    await tap(page, button(page, 'Snooze 10 min').nth(1));
    await expect(text(page, 'Dos · 9:00 AM')).toHaveCount(0, { timeout: 15_000 });
    await expect(text(page, 'Uno · 9:00 AM · 2 medicines').first()).toBeAttached();
    await expect.poll(() => notifications(page), { timeout: 15_000 }).toEqual([`Uno · 9:00 AM · 2 medicines | ${BODY}`]);

    // Uno logged elsewhere (Today's own button): Uno's card goes and the snoozed Dos is not brought back early.
    await tap(page, button(page, 'Take all · Uno').last());
    await expect(text(page, 'Uno · 9:00 AM')).toHaveCount(0, { timeout: 15_000 });
    await page.clock.runFor(60_000);
    await expect(text(page, 'Dos · 9:00 AM')).toHaveCount(0);
    await expect.poll(() => notifications(page), { timeout: 15_000 }).toEqual([]);
});

test('a dose whose person changes while it rings (a sync, a re-pull) moves to its new person', async ({ page, context }) => {
    await context.grantPermissions(['notifications']);
    await page.clock.install({ time: BEFORE_FIRST_DOSE });
    await open(page);
    await restoreBackup(page, HOUSEHOLD);
    // A third person, before the dose.
    await tab(page, 'Settings');
    await tap(page, button(page, 'Add person'));
    await page.waitForTimeout(800); // dialog enter animation
    const allUpdated = button(page, 'All updated, continue');
    if (await allUpdated.count()) {
        await tap(page, allUpdated);
        await page.waitForTimeout(800);
    }
    for (const [field, value] of [['Name', 'Persona Tres'], ['Short label', 'Tres']]) {
        await tap(page, page.getByRole('textbox', { name: field }));
        await page.waitForTimeout(300); // focus moves to Compose's hidden input
        await page.keyboard.press('Control+A'); // the label is pre-filled from the name
        await page.keyboard.type(value);
    }
    // Slow machines (CI): let the "names start the same" hint settle the layout, and retry a Save click that was lost.
    await page.waitForTimeout(800);
    const added = page.getByRole('button', { name: /^Persona Tres/ });
    for (let i = 0; i < 3 && await added.count() === 0; i++) {
        if (await button(page, 'Save').count()) await tap(page, button(page, 'Save'));
        await added.waitFor({ state: 'attached', timeout: 5_000 }).catch(() => {});
    }
    await expect(added).toBeAttached({ timeout: 15_000 });
    await page.waitForTimeout(800); // dialog exit animation
    await tab(page, 'Today');

    await page.clock.fastForward('10:30');
    await page.clock.runFor(2_000);
    await expect(text(page, 'Dos · 9:00 AM · 1 medicine').first()).toBeAttached({ timeout: 20_000 });

    // While it rings, Vitaminex moves to Tres (here: the editor; in G1.9: the sync's full re-pull).
    await tab(page, 'Meds');
    await tap(page, page.getByRole('button', { name: /^Vitaminex 1000 UI/ }));
    await tap(page, button(page, 'Move to another person…'));
    await page.waitForTimeout(800);
    await tap(page, page.getByRole('radio', { name: 'Persona Tres' }));
    await page.waitForTimeout(800);
    await tap(page, button(page, 'OK'));
    await expect(text(page, 'Edit medicine · Tres')).toBeAttached({ timeout: 15_000 });
    await tab(page, 'Today');
    await page.clock.runFor(2_000);

    await expect(text(page, 'Tres · 9:00 AM · 1 medicine').first()).toBeAttached({ timeout: 20_000 });
    await expect(text(page, 'Dos · 9:00 AM')).toHaveCount(0);
    await expect.poll(() => notifications(page), { timeout: 15_000 }).toEqual([
        `Tres · 9:00 AM · 1 medicine | ${BODY}`,
        `Uno · 9:00 AM · 2 medicines | ${BODY}`,
    ]);
});

test('one person: the label is on, the button keeps its v0.6 words; a first run never gets the naming prompt', async ({ page, context }) => {
    await context.grantPermissions(['notifications']);
    await page.clock.install({ time: BEFORE_FIRST_DOSE });
    await open(page);
    // Fresh browser: the first-run card sets personPromptDone (plan §6, RT C2).
    await expect.poll(() => setting(page, 'person_prompt_done')).toBe(true);
    await importFixture(page);
    await page.clock.fastForward('10:30');
    await page.clock.runFor(2_000);
    await expect(text(page, 'Person 1 · 9:00 AM · 2 medicines').first()).toBeAttached({ timeout: 20_000 });
    await expect(button(page, 'Take all').first()).toBeAttached();
    await expect(button(page, 'Take all · Person 1')).toHaveCount(0);
});
