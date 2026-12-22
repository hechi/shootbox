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
  const wrapNote = page.getByText("That was the last file. Back at the first one.");
  await expect(wrapNote).toHaveCount(0);

  // after the last file the first one comes again, and a short message says so
  await page.keyboard.press("ArrowRight");
  await expect(page.getByRole("heading", { level: 1 })).toHaveText(/IMG_0402\.jpg\s*2 \/ 3/);
  await page.keyboard.press("ArrowRight");
  await expect(page.getByRole("heading", { level: 1 })).toHaveText(/IMG_0403\.jpg\s*3 \/ 3/);
  await expect(wrapNote).toHaveCount(0);
  await page.keyboard.press("ArrowRight");
  await expect(page.getByRole("heading", { level: 1 })).toHaveText(/IMG_0401\.jpg\s*1 \/ 3/);
  await expect(wrapNote).toBeVisible();
  // it goes away by itself, and is not said again after a reload
  await expect(wrapNote).toBeHidden({ timeout: 8_000 });
  await page.reload();
  await expect(page.getByRole("heading", { level: 1 })).toHaveText(/IMG_0401\.jpg\s*1 \/ 3/);
  await expect(wrapNote).toHaveCount(0);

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

  // scribbles can be left off the picture for the visit, and come back with S or the pen
  const paths = page.locator("svg path");
  const heading = page.getByRole("heading", { level: 1 });
  await page.getByRole("button", { name: "Pen", exact: true }).click();
  const pic = (await page.getByRole("img", { name: "Photo IMG_0402.jpg" }).boundingBox())!;
  await page.mouse.move(pic.x + pic.width * 0.3, pic.y + pic.height * 0.3);
  await page.mouse.down();
  await page.mouse.move(pic.x + pic.width * 0.5, pic.y + pic.height * 0.5, { steps: 8 });
  await page.mouse.up();
  await expect(paths).toHaveCount(1);
  await page.getByRole("button", { name: "Hide scribbles" }).click();
  await expect(paths).toHaveCount(0);
  const showScribbles = page.getByRole("button", { name: "Show scribbles" });
  await expect(showScribbles).toHaveAttribute("aria-pressed", "true");
  await page.keyboard.press("ArrowRight");
  await expect(heading).toHaveText(/IMG_0403\.jpg\s*3 \/ 3/);
  await expect(showScribbles).toBeVisible(); // still off in the next file
  await page.keyboard.press("ArrowLeft");
  await expect(heading).toHaveText(/IMG_0402\.jpg/);
  await expect(paths).toHaveCount(0);
  await page.keyboard.press("s");
  await expect(paths).toHaveCount(1); // the same scribble, not lost
  await page.keyboard.press("S");
  await expect(paths).toHaveCount(0);
  await page.getByRole("button", { name: "Pen", exact: true }).click();
  await expect(paths).toHaveCount(1); // the pen shows them again

  // full screen: the picture alone, filling the screen, with only moving on, S and F
  const fullscreen = () => page.evaluate(() => document.fullscreenElement !== null);
  const feedback = page.getByRole("tab", { name: "Feedback", exact: true });
  await page.keyboard.press("f");
  await expect.poll(fullscreen).toBe(true);
  await expect(feedback).toBeHidden();
  await expect(page.getByRole("link", { name: "‹ Close" })).toBeHidden();
  await expect(paths).toHaveCount(1);
  const big = (await page.getByRole("img", { name: "Photo IMG_0402.jpg" }).boundingBox())!;
  const view = page.viewportSize()!;
  expect(big.width >= view.width - 1 || big.height >= view.height - 1).toBe(true);
  await expect(page.getByText(/Esc leaves fullscreen/)).toBeVisible();
  await page.keyboard.press("1"); // not given in full screen
  await page.keyboard.press("ArrowRight");
  await expect(page.getByRole("img", { name: "Photo IMG_0403.jpg" })).toBeVisible();
  expect(await fullscreen()).toBe(true);
  await page.keyboard.press("ArrowLeft");
  await expect(page.getByRole("img", { name: "Photo IMG_0402.jpg" })).toBeVisible();
  const url = page.url();
  await page.keyboard.press("Escape");
  await expect.poll(fullscreen).toBe(false);
  await expect(feedback).toBeVisible();
  expect(page.url()).toBe(url); // Escape left full screen and did not close
  await expect(page.getByRole("button", { name: "Clear the stars" })).toHaveAttribute(
    "aria-pressed",
    "true",
  ); // still the 5 from before, the 1 was not given
  await page.getByRole("button", { name: /Fullscreen/ }).click();
  await expect.poll(fullscreen).toBe(true);
  await page.keyboard.press("f");
  await expect.poll(fullscreen).toBe(false);
  await page.getByRole("button", { name: "Undo" }).click();
  await expect(paths).toHaveCount(0);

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

  // a client too goes on to the first photo after the last, and is told
  await page.keyboard.press("ArrowRight");
  await expect(page.getByRole("heading", { level: 1 })).toHaveText(/IMG_0401\.jpg\s*1 \/ 3/);
  await expect(page.getByText("That was the last file. Back at the first one.")).toBeVisible();
  await page.getByRole("link", { name: "IMG_0403.jpg" }).click();
  await expect(page.getByRole("heading", { level: 1 })).toHaveText(/IMG_0403\.jpg\s*3 \/ 3/);
  await expect(page.getByText("That was the last file. Back at the first one.")).toHaveCount(0);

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
