// SPDX-License-Identifier: AGPL-3.0-only
import { expect, test } from "@playwright/test";
import { signIn } from "./login";

test("the preview shows the client view in the look chosen on the page, before it is saved", async ({
  page,
  context,
}) => {
  await signIn(page);
  await page.goto("/settings/appearance");
  const html = page.locator("html");
  const own = await html.getAttribute("data-theme");

  // pick Maritime without saving and open the preview
  await page.getByRole("radio", { name: "Maritime" }).check();
  const [preview] = await Promise.all([
    context.waitForEvent("page"),
    page.getByRole("link", { name: /Preview as client/ }).click(),
  ]);
  await preview.waitForLoadState();
  await expect(preview).toHaveURL(/\/settings\/appearance\/preview\?.*theme=maritime/);
  await expect(preview.locator('[data-theme="maritime"]').first()).toBeVisible();
  await expect(preview.getByRole("region", { name: "Preview" })).toContainText("Maritime");
  await expect(preview.getByText("Summer campaign")).toBeVisible();

  // nothing was saved: the setting and the signed-in pages are as before
  await preview.close();
  await page.reload();
  await expect(page.getByRole("radio", { name: "Dark", exact: true })).toBeChecked();
  await expect(html).toHaveAttribute("data-theme", own ?? "dark");

  // a malformed address falls back instead of breaking, and a stranger is sent to sign in
  await page.goto("/settings/appearance/preview?theme=neon&accent=red");
  await expect(page.locator('[data-theme="dark"]').first()).toBeVisible();
  const stranger = await context
    .browser()!
    .newContext({ baseURL: page.url().split("/settings")[0] });
  const other = await stranger.newPage();
  await other.goto("/settings/appearance/preview?theme=maritime");
  await expect(other).toHaveURL(/\/login/);
  await stranger.close();
});
