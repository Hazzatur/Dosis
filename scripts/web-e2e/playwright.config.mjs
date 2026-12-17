// Dosis web e2e (Chromium). Run through scripts/web-e2e/run.sh: it builds nothing, serves
// webApp/build/dist/wasmJs/productionExecutable on 127.0.0.1:18100-18199 and runs these tests.
import { defineConfig } from 'playwright/test';

const port = Number(process.env.DOSIS_PORT || 18117);
export default defineConfig({
    testDir: './tests',
    testIgnore: /sync\.spec\.mjs/,
    timeout: 90_000,
    workers: 1,
    retries: 0,
    reporter: [['list']],
    outputDir: process.env.DOSIS_E2E_OUT || './test-results',
    use: {
        baseURL: `http://127.0.0.1:${port}/`,
        browserName: 'chromium',
        // Full Chromium in headless mode: the headless shell reports notification permission as denied.
        channel: 'chromium',
        timezoneId: 'America/Mexico_City',
        locale: 'en-US',
        viewport: { width: 1280, height: 800 },
    },
    webServer: {
        command: `node serve.mjs "${process.env.DOSIS_DIST}" ${port}`,
        url: `http://127.0.0.1:${port}/index.html`,
        reuseExistingServer: false,
        timeout: 20_000,
    },
});
