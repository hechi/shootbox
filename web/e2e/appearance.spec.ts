// SPDX-License-Identifier: AGPL-3.0-only
import { expect, test, type Page } from "@playwright/test";
import { env, signIn } from "./login";

const save = async (page: Page) => {
  await page.getByRole("button", { name: "Save changes" }).click();
  await expect(page.getByRole("status")).toHaveText("Saved.");
};

// one sign-in for both: the server limits how often one address may sign in
test.describe.serial("the look of the galleries", () => {
  let page: Page;
  test.beforeAll(async ({ browser }) => {
    page = await browser.newPage();
    await signIn(page);
  });
  test.afterAll(async () => {
    await page.close();
  });

  test("the photographer changes the look of the galleries, and clients see it", async ({
    browser,
  }) => {
    test.setTimeout(60_000);
    await page.goto("/settings/appearance");
    await expect(page.getByRole("heading", { level: 1, name: "Appearance" })).toBeVisible();
    await expect(page.getByRole("link", { name: "Settings" })).toHaveAttribute(
      "aria-current",
      "page",
    );
    await expect(page.getByRole("radio", { name: "Dark" })).toBeChecked();
    await expect(page.getByLabel("Studio name")).toHaveValue("Rebel Photo");

    const visitor = await browser.newPage();
    const scope = visitor.locator("body [data-theme]").first();
    const accent = () =>
      scope.evaluate((el) =>
        getComputedStyle(el).getPropertyValue("--accent").trim().toUpperCase(),
      );
    try {
      // before anything is saved: the dark theme and its yellow
      await visitor.goto(`/s/${env("SHOOTBOX_E2E_CLIENT_LINK")}`);
      await expect(scope).toHaveAttribute("data-theme", "dark");
      expect(await accent()).toBe("#FFD84D");

      // maritime, with its own accent, and the studio's name
      await page.getByRole("radio", { name: "Maritime" }).check();
      await expect(page.getByText("#4DB8FF. Shown to clients on share links.")).toBeVisible();
      await page.getByLabel("Studio name").fill("Solo Studio");
      await save(page);
      await visitor.reload();
      await expect(scope).toHaveAttribute("data-theme", "maritime");
      expect(await accent()).toBe("#4DB8FF");
      await visitor.getByLabel("Your name").fill("Poe");
      await visitor.getByRole("button", { name: "Open gallery" }).click();
      await expect(visitor.getByText("Solo Studio", { exact: true })).toBeVisible();
      await expect(visitor.locator("[data-theme='maritime']")).toBeVisible();

      // an accent of their own, kept after a reload of the settings
      await page.getByLabel("Accent color").fill("#e5483b");
      await save(page);
      await page.reload();
      await expect(page.getByText("#E5483B. Shown to clients on share links.")).toBeVisible();
      await visitor.reload();
      expect(await accent()).toBe("#E5483B");

      // the proofing theme gives the lightbox its canvas, and the brightness saved here
      await page.getByRole("radio", { name: "Light gray proofing" }).check();
      await page.getByLabel("Background brightness").fill("80");
      await save(page);
      await visitor.goto(
        `/s/${env("SHOOTBOX_E2E_CLIENT_LINK")}/a/${env("SHOOTBOX_E2E_CLIENT_ASSET")}`,
      );
      await expect(visitor.getByText("Canvas brightness")).toBeVisible();
      await expect(visitor.getByLabel("Canvas brightness")).toHaveValue("80");
      await expect(visitor.getByText(/^ICC: /)).toBeVisible();

      // without the ICC profile the line is gone
      await page.getByRole("switch", { name: "Show ICC profile of each photo" }).uncheck();
      await save(page);
      await visitor.reload();
      await expect(visitor.getByText("Canvas brightness")).toBeVisible();
      await expect(visitor.getByText(/^ICC: /)).toHaveCount(0);
    } finally {
      // back to the start, so that the other tests see the default look
      await page.getByRole("radio", { name: "Dark" }).check();
      await page.getByLabel("Accent color").fill("#ffd84d");
      await page.getByLabel("Background brightness").fill("50");
      const icc = page.getByRole("switch", { name: "Show ICC profile of each photo" });
      if (!(await icc.isChecked())) await icc.check();
      await page.getByLabel("Studio name").fill("");
      await save(page);
      await visitor.close();
    }
    await page.reload();
    await expect(page.getByLabel("Studio name")).toHaveValue("Rebel Photo");
    await expect(page.getByText("#FFD84D. Shown to clients on share links.")).toBeVisible();
  });

  test("a gallery gets a look of its own, the other galleries keep the studio's, and clients see it", async ({
    browser,
  }) => {
    test.setTimeout(60_000);
    const shoot = env("SHOOTBOX_E2E_CLIENT");
    const link = env("SHOOTBOX_E2E_CLIENT_LINK");
    await page.goto(`/shoots/${shoot}`);
    // the row sits in the left panel under GALLERY, with no mark while nothing is set
    const row = page.getByRole("button", { name: "Gallery look" });
    await expect(row).toBeVisible();
    await expect(row).not.toContainText("Custom");

    const visitor = await browser.newPage();
    const scope = visitor.locator("body [data-theme]").first();
    try {
      await visitor.goto(`/s/${link}`);
      await expect(scope).toHaveAttribute("data-theme", "dark");
      await expect(visitor.getByRole("heading", { name: "E2E Client" })).toBeVisible();

      await row.click();
      const dialog = page.getByRole("dialog", { name: "Gallery look" });
      await expect(dialog.getByLabel("Studio name")).toHaveValue("");
      await expect(dialog.getByRole("radio", { name: "Studio default" })).toBeChecked();
      await dialog.getByLabel("Gallery title").fill("The Millers");
      await dialog.getByLabel("Studio name").fill("Solo Weddings");
      await dialog.getByRole("radio", { name: "Maritime" }).check();
      await dialog.getByRole("button", { name: "Save changes" }).click();
      await expect(dialog.getByText("Saved.")).toBeVisible();
      await dialog.getByRole("button", { name: "Close" }).click();
      await expect(page.getByRole("button", { name: "Gallery look Custom" })).toBeVisible();

      // clients see the title, the name and the theme of this gallery
      await visitor.reload();
      await expect(scope).toHaveAttribute("data-theme", "maritime");
      await expect(visitor.getByRole("heading", { name: "The Millers" })).toBeVisible();
      await expect(visitor.getByText("Solo Weddings", { exact: true })).toBeVisible();

      // it is kept after a reload, and the studio's own look is not touched
      await page.reload();
      await page.getByRole("button", { name: "Gallery look Custom" }).click();
      await expect(page.getByLabel("Gallery title")).toHaveValue("The Millers");
      await expect(page.getByRole("radio", { name: "Maritime" })).toBeChecked();
      const studio = await page.request.get("/v1/org/branding");
      expect(((await studio.json()) as { theme: string }).theme).toBe("dark");

      // taking everything back to the studio
      await page.getByRole("button", { name: "Reset to studio look" }).click();
      await page.getByRole("button", { name: "Save changes" }).click();
      await expect(page.getByText("Saved.")).toBeVisible();
      await visitor.reload();
      await expect(scope).toHaveAttribute("data-theme", "dark");
      await expect(visitor.getByRole("heading", { name: "E2E Client" })).toBeVisible();
    } finally {
      // so that the other tests see the usual look
      await page.request.put(`/v1/shoots/${shoot}/look`, {
        data: {
          galleryTitle: null,
          studioName: null,
          theme: null,
          accentColor: null,
          proofingCanvasBrightness: null,
          showColorProfile: null,
        },
      });
      await visitor.close();
    }
  });
});
