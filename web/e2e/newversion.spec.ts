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

  // the bar under the photo: the client goes back to version 1, which cannot be approved, and approves version 2
  await expect(client.getByText("Version 2 of 2")).toBeVisible();
  await expect(
    client.getByRole("status").filter({ hasText: "Waiting for your approval" }),
  ).toBeVisible();
  await client.getByRole("button", { name: "Show version 1" }).click();
  await expect(photo).toHaveAttribute("src", /renditions\/preview\?revision=1$/);
  await expect(client.getByText("Version 1 of 2")).toBeVisible();
  await expect(client.getByRole("button", { name: /^Approve version/ })).toHaveCount(0);
  await client.getByRole("button", { name: "Show version 2" }).click();
  await expect(photo).toHaveAttribute("src", /renditions\/preview\?revision=2$/);
  await client.getByRole("button", { name: "Approve version 2" }).click();
  await expect(client.getByRole("button", { name: "Approved ✓" })).toBeDisabled();
  const revisions = await page.request.get(`/v1/assets/${asset}/revisions`);
  const two = ((await revisions.json()) as { items: { number: number; approved: boolean }[] })
    .items;
  expect(two.find((r) => r.number === 2)?.approved).toBe(true);

  // a drawing belongs to the version it was made on, and the client can take it back later
  const stroke = async (from: number, to: number) => {
    const box = (await photo.boundingBox())!;
    await client.mouse.move(box.x + box.width * from, box.y + box.height * from);
    await client.mouse.down();
    await client.mouse.move(box.x + box.width * to, box.y + box.height * to, { steps: 8 });
    await client.mouse.up();
  };
  const revisionsOfDrawings = async () =>
    (
      (await (await page.request.get(`/v1/assets/${asset}/annotations`)).json()) as {
        items: { revision: number }[];
      }
    ).items.map((a) => a.revision);
  await client.getByRole("button", { name: "Pen", exact: true }).click();
  await stroke(0.2, 0.4);
  await expect(client.locator("svg path")).toHaveCount(1);
  expect(await revisionsOfDrawings()).toEqual([2]);
  await client.getByRole("button", { name: "Show version 1" }).click();
  await expect(client.locator("svg path")).toHaveCount(0);
  await stroke(0.5, 0.7);
  await expect(client.locator("svg path")).toHaveCount(1);
  expect(await revisionsOfDrawings()).toEqual([2, 1]);
  await client.reload();
  await expect(client.locator("svg path")).toHaveCount(1);
  await client.getByRole("button", { name: "Undo" }).click();
  await expect(client.locator("svg path")).toHaveCount(0);
  expect(await revisionsOfDrawings()).toEqual([1]);
  await client.getByRole("button", { name: "Show version 1" }).click();
  await expect(client.locator("svg path")).toHaveCount(1);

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
