// SPDX-License-Identifier: AGPL-3.0-only
import { defineConfig } from "@playwright/test";

// The tests run against a real server and the built app: start them with e2e/run.sh.
export default defineConfig({
  testDir: "e2e",
  fullyParallel: false,
  workers: 1,
  // In CI a failed test also becomes an annotation of the job, with its name and message. Those can be read
  // without logging in, unlike the log.
  reporter: process.env.CI ? [["list"], ["github"]] : [["list"]],
  use: {
    trace: "retain-on-failure",
    baseURL: process.env.SHOOTBOX_WEB_URL ?? "http://127.0.0.1:13000",
    viewport: { width: 1440, height: 900 },
  },
});
