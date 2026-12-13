// SPDX-License-Identifier: AGPL-3.0-only
import { expect, test } from "@playwright/test";
import { readFileSync } from "node:fs";
import path from "node:path";
import { env, signIn } from "./login";

const fixture = path.resolve(import.meta.dirname, "../../cli/e2e/fixtures/IMG_0402.jpg");

test("a client who has a photo open sees the new version of it when it is ready, and comments on it", async ({
  browser,
  page,
}) => {
  test.setTimeout(90_000);
  const asset = env("SHOOTBOX_E2E_CLIENT_ASSET");

  // the client opens IMG_0401 of the shoot
  const client = await browser.newPage();
  await client.goto(`/s/${env("SHOOTBOX_E2E_CLIENT_LINK")}`);
  await client.getByLabel("Your name").fill("Rey");
  await client.getByRole("button", { name: "Open gallery" }).click();
  await client.getByRole("group", { name: /^IMG_0401\.jpg/ }).click();
  const photo = client.getByRole("img", { name: "Photo IMG_0401.jpg" });
  await expect(photo).toHaveAttribute(
    "src",
    new RegExp(`/g/v1/assets/${asset}/renditions/preview\\?revision=1$`),
  );

  // the photographer uploads a new version, shown to clients
  await signIn(page);
  const bytes = readFileSync(fixture);
  const started = await page.request.post(`/v1/assets/${asset}/revisions`, {
    data: {
      label: "Retouched",
      upload: { filename: "IMG_0401_retouched.jpg", size: bytes.length, contentType: "image/jpeg" },
    },
  });
  expect(started.status()).toBe(201);
  const upload = ((await started.json()) as { upload: { id: string } }).upload.id;
  expect((await page.request.put(`/v1/uploads/${upload}/parts/1`, { data: bytes })).ok()).toBe(
    true,
  );
  expect((await page.request.post(`/v1/uploads/${upload}/complete`)).status()).toBe(202);

  // nobody reloads the client's page: it loads the new picture when the version is ready
  await expect(photo).toHaveAttribute("src", /renditions\/preview\?revision=2$/, {
    timeout: 30_000,
  });

  // a comment goes to the new version
  await client.getByRole("textbox", { name: "Add a comment" }).fill("Better, thank you.");
  await client.keyboard.press("Enter");
  await expect(client.getByText("Better, thank you.")).toBeVisible();
  const comments = await page.request.get(`/v1/assets/${asset}/comments`);
  const mine = (
    (await comments.json()) as { items: { body: string; revision: number }[] }
  ).items.find((c) => c.body === "Better, thank you.");
  expect(mine?.revision).toBe(2);
  await client.close();
});
