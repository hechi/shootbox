// SPDX-License-Identifier: AGPL-3.0-only
import { expect, test, type Page } from "@playwright/test";
import { env, signIn } from "./login";

const photos = (page: Page) => page.locator("[data-asset]");
const photo = (page: Page, name: string) =>
  page.getByRole("group", { name: new RegExp(`^${name.replace(".", "\\.")}`) });

async function join(page: Page, link: string, name: string, password?: string) {
  await page.goto(`/s/${link}`);
  await expect(page.getByText(/Enter your name so Rebel Photo knows who is picking/)).toBeVisible();
  await page.getByLabel("Your name").fill(name);
  if (password) await page.getByLabel("Password").fill(password);
  await page.getByRole("button", { name: "Open gallery" }).click();
}

test("a client opens the link, picks photos, and the picks stay", async ({ page }) => {
  await join(page, env("SHOOTBOX_E2E_CLIENT_LINK"), "Rey");
  await expect(page.getByRole("heading", { name: "Pick your favorites" })).toBeVisible();
  await expect(page.getByText("Rebel Photo", { exact: true })).toBeVisible();
  await expect(page.getByText("Rey", { exact: true })).toBeVisible();
  await expect(photos(page)).toHaveCount(3);
  await expect(page.getByText("0 selected")).toBeVisible();
  await expect(page.getByRole("button", { name: "Send selection" })).toBeDisabled();
  // the thumbnails come through the guest proxy
  await expect
    .poll(() =>
      page
        .locator("img")
        .first()
        .evaluate((img: HTMLImageElement) => img.complete && img.naturalWidth),
    )
    .toBeGreaterThan(0);

  const first = photo(page, "IMG_0401.jpg");
  await first.hover();
  await first.getByRole("button", { name: "5 of 5 stars" }).click();
  await first.getByRole("button", { name: "Label green" }).click();
  await expect(first).toHaveAccessibleName("IMG_0401.jpg, 5 stars, green");
  await expect(page.getByText("1 selected")).toBeVisible();

  const second = photo(page, "IMG_0402.jpg");
  await second.focus();
  await page.keyboard.press("h");
  await expect(second).toHaveAccessibleName("IMG_0402.jpg, Heart");
  await expect(page.getByText("2 selected")).toBeVisible();
  await expect(page.getByRole("link", { name: "★ 4+ 1" })).toBeVisible();

  // the marks are on the server
  await page.reload();
  await expect(photo(page, "IMG_0401.jpg")).toHaveAccessibleName("IMG_0401.jpg, 5 stars, green");
  await expect(page.getByText("2 selected")).toBeVisible();
  await page.getByRole("link", { name: "♥ Liked" }).click();
  await expect(page).toHaveURL(/f=liked/);
  await expect(photos(page)).toHaveCount(1);
  await page.getByText("Labels ▾").click();
  await page.getByRole("link", { name: /green/ }).click();
  await expect(page).toHaveURL(/f=label-green/);
  await expect(photos(page)).toHaveCount(1);
  await expect(photo(page, "IMG_0401.jpg")).toBeVisible();
});

test("two people on one browser switch, rename and leave (screens 39 to 41)", async ({ page }) => {
  const link = env("SHOOTBOX_E2E_CLIENT_LINK");
  const menu = (name: string) => page.getByRole("button", { name: `${name}: who is reviewing` });
  await join(page, link, "Mara J.");
  const first = photo(page, "IMG_0403.jpg");
  await first.hover();
  await first.getByRole("button", { name: "4 of 5 stars" }).click();
  await expect(first).toHaveAccessibleName(/IMG_0403\.jpg, 4 stars/);

  // somebody else takes the laptop: their own name, their own marks
  await menu("Mara J.").click();
  await expect(page.getByText("Reviewing on this browser")).toBeVisible();
  await page.getByRole("link", { name: /Someone else/ }).click();
  await page.getByLabel("Your name").fill("Kyle K.");
  await page.getByRole("button", { name: "Open gallery" }).click();
  await expect(menu("Kyle K.")).toBeVisible();
  await expect(photo(page, "IMG_0403.jpg")).not.toHaveAccessibleName(/4 stars/);

  // back to the first person, with her marks
  await menu("Kyle K.").click();
  // the person in use is on top, although she joined second; the person before her follows
  const listed = page
    .getByRole("list")
    .filter({ has: page.getByRole("link", { name: /Someone else/ }) });
  await expect(listed.getByRole("listitem")).toHaveText([/Kyle K\./, /Mara J\./, /Someone else/]);
  await page.getByRole("button", { name: "Mara J.", exact: true }).click();
  await expect(menu("Mara J.")).toBeVisible();
  await expect(photo(page, "IMG_0403.jpg")).toHaveAccessibleName(/4 stars/);
  // and now she is on top, with the switch still reaching the right person
  await menu("Mara J.").click();
  await expect(listed.getByRole("listitem")).toHaveText([/Mara J\./, /Kyle K\./, /Someone else/]);
  await page.keyboard.press("Escape");

  // a new name; the marks stay
  await menu("Mara J.").click();
  await page.getByRole("button", { name: "Change my name" }).click();
  await page.getByLabel("Your name").fill("Mara Jade");
  await page.getByRole("button", { name: "Save" }).click();
  await expect(menu("Mara Jade")).toBeVisible();
  await page.reload();
  await expect(menu("Mara Jade")).toBeVisible();
  await expect(photo(page, "IMG_0403.jpg")).toHaveAccessibleName(/4 stars/);

  // this browser forgets her: Kyle goes on, and after him the name page comes
  await menu("Mara Jade").click();
  await page.getByRole("button", { name: "Leave on this browser…" }).click();
  await expect(
    page.getByRole("alertdialog", { name: "Remove Mara Jade from this browser?" }),
  ).toBeVisible();
  await page.getByRole("button", { name: "Remove" }).click();
  await expect(menu("Kyle K.")).toBeVisible();
  await menu("Kyle K.").click();
  await expect(page.getByRole("button", { name: /Mara Jade/ })).toHaveCount(0);
  await page.getByRole("button", { name: "Leave on this browser…" }).click();
  await page.getByRole("button", { name: "Remove" }).click();
  await expect(page.getByLabel("Your name")).toBeVisible();
});

test("sending the selection reaches the photographer", async ({ page, browser }) => {
  await join(page, env("SHOOTBOX_E2E_CLIENT_LINK"), "Finn");
  const tile = photo(page, "IMG_0403.jpg");
  await tile.focus();
  await page.keyboard.press("4");
  await expect(page.getByText("1 selected")).toBeVisible();
  await page.getByRole("button", { name: "Send selection" }).click();
  await expect(page.getByRole("status")).toHaveText("Sent. Rebel Photo can see your picks.");

  const team = await browser.newPage();
  await signIn(team);
  await team.goto(`/shoots/${env("SHOOTBOX_E2E_CLIENT")}`);
  await expect(team.getByRole("region", { name: "Live activity" })).toContainText(
    "Finn sent a selection of 1 file.",
  );
  await team.close();
});

test("a link with a password asks for it", async ({ page }) => {
  await join(page, env("SHOOTBOX_E2E_LOCKED_LINK"), "Poe", "wrong password");
  await expect(
    page.getByRole("alert").filter({ hasText: "The password is not right." }),
  ).toBeVisible();
  await page.getByLabel("Password").fill("secret1");
  await page.getByRole("button", { name: "Open gallery" }).click();
  await expect(page.getByRole("heading", { name: "Pick your favorites" })).toBeVisible();
});

test("a revoked link says it no longer works", async ({ page }) => {
  await page.goto(`/s/${env("SHOOTBOX_E2E_GONE_LINK")}`);
  await expect(page.getByRole("heading", { name: "This link no longer works" })).toBeVisible();
});

test("a signed-in photographer is still a guest on a client link", async ({ page }) => {
  await signIn(page);
  await page.goto(`/s/${env("SHOOTBOX_E2E_CLIENT_LINK")}`);
  await expect(page.getByLabel("Your name")).toBeVisible();
  await page.getByLabel("Your name").fill("Han testing");
  await page.getByRole("button", { name: "Open gallery" }).click();
  await expect(page.getByText("0 selected")).toBeVisible();
  // and the own gallery still works as the photographer
  await page.goto(`/shoots/${env("SHOOTBOX_E2E_CLIENT")}`);
  await expect(page.getByRole("heading", { name: "E2E Client", level: 1 })).toBeVisible();
  await expect
    .poll(() =>
      page
        .locator("img")
        .first()
        .evaluate((img: HTMLImageElement) => img.complete && img.naturalWidth),
    )
    .toBeGreaterThan(0);
});
