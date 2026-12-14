// SPDX-License-Identifier: AGPL-3.0-only
import { expect, test, type Page } from "@playwright/test";
import { env, signIn } from "./login";

const loaded = (page: Page, name: RegExp | string) =>
  expect
    .poll(() =>
      page
        .getByRole("img", { name })
        .evaluate((img: HTMLImageElement) => img.complete && img.naturalWidth),
    )
    .toBeGreaterThan(0);

test("the photographer goes through the files, marks, comments and draws", async ({ page }) => {
  await signIn(page);
  await page.goto(`/shoots/${env("SHOOTBOX_E2E_GALLERY")}?sort=name`);
  await page.getByRole("list", { name: "Files" }).locator("button[data-asset]").first().dblclick();
  await expect(page.getByRole("heading", { level: 1 })).toHaveText(/IMG_0401\.jpg\s*1 \/ 3/);
  await loaded(page, "Photo IMG_0401.jpg");

  await page.keyboard.press("ArrowRight");
  await expect(page.getByRole("heading", { level: 1 })).toHaveText(/IMG_0402\.jpg\s*2 \/ 3/);
  await page.keyboard.press("5");
  await expect(page.getByRole("button", { name: "Clear the stars" })).toHaveAttribute(
    "aria-pressed",
    "true",
  );
  await page.getByRole("button", { name: "Maybe" }).click();
  await expect(page.getByRole("button", { name: "Maybe" })).toHaveAttribute("aria-pressed", "true");

  // several color labels at once, and they stay
  await page.getByRole("button", { name: "Label red" }).click();
  await page.getByRole("button", { name: "Label blue" }).click();
  await expect(page.getByRole("button", { name: "Label red" })).toHaveAttribute(
    "aria-pressed",
    "true",
  );
  await expect(page.getByRole("button", { name: "Label blue" })).toHaveAttribute(
    "aria-pressed",
    "true",
  );
  await expect(page.getByText("Red + Blue. Click a color to add or remove it.")).toBeVisible();
  await page.keyboard.press("r"); // the key takes red away again
  await expect(page.getByRole("button", { name: "Label red" })).toHaveAttribute(
    "aria-pressed",
    "false",
  );
  await expect(page.getByRole("button", { name: "Label blue" })).toHaveAttribute(
    "aria-pressed",
    "true",
  );
  await page.getByRole("button", { name: "Label purple" }).click();
  await page.reload();
  await expect(page.getByRole("button", { name: "Label blue" })).toHaveAttribute(
    "aria-pressed",
    "true",
  );
  await expect(page.getByRole("button", { name: "Label purple" })).toHaveAttribute(
    "aria-pressed",
    "true",
  );
  await expect(page.getByRole("button", { name: "Label red" })).toHaveAttribute(
    "aria-pressed",
    "false",
  );

  await page.getByRole("textbox", { name: "Add a comment" }).fill("Let me retouch the sky.");
  await page.getByRole("button", { name: "Send" }).click();
  await expect(page.getByText("Let me retouch the sky.")).toBeVisible();

  // a stroke with the pen, then Undo
  await page.getByRole("button", { name: "Pen", exact: true }).click();
  const box = (await page.getByRole("img", { name: "Photo IMG_0402.jpg" }).boundingBox())!;
  await page.mouse.move(box.x + box.width * 0.3, box.y + box.height * 0.3);
  await page.mouse.down();
  await page.mouse.move(box.x + box.width * 0.5, box.y + box.height * 0.5, { steps: 8 });
  await page.mouse.up();
  await expect(page.locator("svg path")).toHaveCount(1);
  await page.getByRole("button", { name: "Undo" }).click();
  await expect(page.locator("svg path")).toHaveCount(0);

  // everything is on the server
  await page.reload();
  await expect(page.getByText("Let me retouch the sky.")).toBeVisible();
  await expect(page.getByRole("button", { name: "Maybe" })).toHaveAttribute("aria-pressed", "true");
  await expect(page.locator("svg path")).toHaveCount(0);

  // a stroke stays on the file after a reload, and Undo takes it back in the new visit too
  await page.getByRole("button", { name: "Pen", exact: true }).click();
  const again = (await page.getByRole("img", { name: "Photo IMG_0402.jpg" }).boundingBox())!;
  await page.mouse.move(again.x + again.width * 0.2, again.y + again.height * 0.2);
  await page.mouse.down();
  await page.mouse.move(again.x + again.width * 0.4, again.y + again.height * 0.4, { steps: 8 });
  await page.mouse.up();
  await expect(page.locator("svg path")).toHaveCount(1);
  await page.reload();
  await expect(page.locator("svg path")).toHaveCount(1);
  await page.getByRole("button", { name: "Undo" }).click();
  await expect(page.locator("svg path")).toHaveCount(0);
  await page.reload();
  await expect(page.locator("svg path")).toHaveCount(0);

  await page.keyboard.press("Escape");
  await expect(page).toHaveURL(new RegExp(`/shoots/${env("SHOOTBOX_E2E_GALLERY")}(\\?|$)`));
});

test("a client opens a photo, marks it and comments, and the photographer sees it", async ({
  page,
  browser,
}) => {
  await page.goto(`/s/${env("SHOOTBOX_E2E_CLIENT_LINK")}`);
  await page.getByLabel("Your name").fill("Chewie");
  await page.getByRole("button", { name: "Open gallery" }).click();
  await page.getByRole("group", { name: /^IMG_0403\.jpg/ }).click();
  await expect(page.getByRole("heading", { level: 1 })).toHaveText(/IMG_0403\.jpg\s*3 \/ 3/);
  await loaded(page, "Photo IMG_0403.jpg");
  // downloads are off on the link
  await expect(page.getByRole("link", { name: "Download" })).toHaveCount(0);

  await page.keyboard.press("h");
  await expect(page.getByRole("button", { name: "♥ Liked" })).toBeVisible();
  await page.getByRole("textbox", { name: "Add a comment" }).fill("This one for the poster.");
  await page.keyboard.press("Enter");
  await expect(page.getByText("This one for the poster.")).toBeVisible();
  // keys go to the comment box while it has the focus
  await page.getByRole("heading", { name: "Feedback" }).click();
  await page.keyboard.press("ArrowLeft");
  await expect(page.getByRole("heading", { level: 1 })).toHaveText(/IMG_0402\.jpg\s*2 \/ 3/);
  await page.keyboard.press("Escape");
  await expect(page).toHaveURL(new RegExp(`/s/${env("SHOOTBOX_E2E_CLIENT_LINK")}$`));
  await expect(page.getByRole("group", { name: "IMG_0403.jpg, Heart" })).toBeVisible();

  const team = await browser.newPage();
  await signIn(team);
  await team.goto(`/shoots/${env("SHOOTBOX_E2E_CLIENT")}`);
  await team.getByRole("list", { name: "Files" }).locator("button[data-asset]").nth(2).dblclick();
  await expect(team.getByText("This one for the poster.")).toBeVisible();
  await expect(team.locator("ol").getByText("Chewie", { exact: true })).toBeVisible();
  await team.close();
});
