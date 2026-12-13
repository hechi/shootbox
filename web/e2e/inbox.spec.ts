// SPDX-License-Identifier: AGPL-3.0-only
import { expect, test } from "@playwright/test";
import { env, signIn } from "./login";

test("the photographer sees what clients sent, replies, resolves a comment and opens a selection", async ({
  page,
}) => {
  test.setTimeout(60_000);
  const api = env("SHOOTBOX_E2E_API");
  const guest = {
    "X-Share-Session": env("SHOOTBOX_E2E_GUEST"),
    "content-type": "application/json",
  };
  const gallery = env("SHOOTBOX_E2E_GALLERY");
  const asset = env("SHOOTBOX_E2E_ASSET3");

  // the client writes a comment and sends their selection
  const text = `Please crop tighter ${Date.now()}`;
  const made = await fetch(`${api}/assets/${asset}/comments`, {
    method: "POST",
    headers: guest,
    body: JSON.stringify({ body: text }),
  });
  expect(made.status).toBe(201);
  const sent = await fetch(`${api}/shoots/${gallery}/selection:send`, {
    method: "POST",
    headers: guest,
  });
  expect(sent.status).toBe(200);

  await signIn(page);
  await page.getByRole("link", { name: /^Inbox/ }).click();
  await expect(page).toHaveURL(/\/inbox$/);
  await expect(page.getByRole("heading", { name: "Inbox", level: 1 })).toBeVisible();
  await expect(page.getByRole("link", { name: /^Inbox\s*\d+ open$/ })).toBeVisible();

  // the comment names who, which file and where, and Reply leads to the file
  const row = page.getByRole("listitem").filter({ hasText: text });
  await expect(row).toContainText("Leia O. commented on IMG_0403");
  await expect(row).toContainText("E2E Gallery");
  await expect(row.getByRole("link", { name: "Reply" })).toHaveAttribute(
    "href",
    `/shoots/${gallery}/a/${asset}`,
  );

  // the filters narrow the list
  await page.getByRole("link", { name: /^Selections/ }).click();
  await expect(page).toHaveURL(/kind=selection/);
  await expect(page.getByRole("listitem").filter({ hasText: text })).toHaveCount(0);
  await expect(page.getByRole("button", { name: "Open selection" }).first()).toBeVisible();
  await page.getByRole("link", { name: /^Comments/ }).click();
  await expect(row).toBeVisible();
  await expect(page.getByRole("button", { name: "Open selection" })).toHaveCount(0);

  // resolving takes the comment out, and it stays out
  const resolved = page.waitForResponse((r) => r.request().method() === "PATCH" && r.ok());
  await row.getByRole("button", { name: /^Resolve/ }).click();
  await resolved;
  await expect(row).toHaveCount(0);
  await page.reload();
  await expect(row).toHaveCount(0);

  // opening a selection deals with it and shows the shoot
  await page.goto("/inbox?kind=selection");
  const before = await page.getByRole("button", { name: "Open selection" }).count();
  expect(before).toBeGreaterThan(0);
  await page.getByRole("button", { name: "Open selection" }).first().click();
  await expect(page).toHaveURL(new RegExp(`/shoots/${gallery}$`));
  await page.goto("/inbox?kind=selection");
  await expect(page.getByRole("button", { name: "Open selection" })).toHaveCount(before - 1);
});

test("a visitor without a session is sent to sign in", async ({ page }) => {
  await page.goto("/inbox");
  await expect(page).toHaveURL(/\/login$/);
});
