// Same-origin sync e2e (scripts/web-e2e/sync-e2e.sh starts the server and Caddy).
import { defineConfig } from 'playwright/test';

export default defineConfig({
    testDir: './tests',
    testMatch: /(sync|show-code)\.spec\.mjs/,
    timeout: 180_000,
    workers: 1,
    reporter: [['list']],
    outputDir: process.env.DOSIS_E2E_OUT || './test-results',
    use: {
        baseURL: process.env.DOSIS_SYNC_BASE,
        browserName: 'chromium',
        channel: 'chromium',
        ignoreHTTPSErrors: true, // Caddy's test-only internal CA
        timezoneId: 'America/Mexico_City',
        locale: 'en-US',
        viewport: { width: 1280, height: 800 },
    },
});
