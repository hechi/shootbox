// SPDX-License-Identifier: AGPL-3.0-only
import { expect, test } from "@playwright/test";
import path from "node:path";
import { env, signIn } from "./login";

const fixture = path.resolve(import.meta.dirname, "../../cli/e2e/fixtures/IMG_0401.jpg");

test("the photographer uploads a new version that answers the client's comment", async ({
  page,
}) => {
  test.setTimeout(60_000);
  await signIn(page);
  // IMG_0403 of the client shoot has Chewie's comment from the lightbox test
  await page.goto(`/shoots/${env("SHOOTBOX_E2E_CLIENT")}`);
  await page.getByRole("list", { name: "Files" }).locator("button[data-asset]").nth(2).dblclick();
  await page.getByRole("link", { name: "Versions" }).click();
  await expect(page.getByRole("heading", { name: "IMG_0403.jpg", level: 1 })).toBeVisible();
  await expect(page.getByText("V1 latest")).toBeVisible();
  await expect(page.getByText(/Showing\s+V1/)).toBeVisible();

  await page.getByLabel("Choose the edited file").setInputFiles(fixture);
  await expect(page.getByText("IMG_0401.jpg is ready to upload")).toBeVisible();
  await page
    .getByRole("textbox", { name: "What changed? (shown to the client)" })
    .fill("Brighter, as asked.");
  await page.getByRole("button", { name: "Upload V2" }).click();

  // the server makes the renditions, then the page shows the new version
  await expect(page.getByText("V2 latest")).toBeVisible({ timeout: 30_000 });
  await expect(page.getByText(/Comparing\s+V1\s+with\s+V2/)).toBeVisible();
  const v2 = page.getByRole("region", { name: "V2" });
  await expect(v2.getByText("Awaiting approval")).toBeVisible();
  await expect(v2.getByText("Brighter, as asked.")).toBeVisible();
  await expect(v2.getByText("✓ Addresses Chewie's comment on V1")).toBeVisible();
  const v1 = page.getByRole("region", { name: "V1" });
  await expect(v1.getByText("Changes requested")).toBeVisible();
  await expect(v1.getByText("This one for the poster.")).toBeVisible();
  await expect
    .poll(() =>
      page
        .getByRole("img", { name: "V2" })
        .evaluate((img: HTMLImageElement) => img.complete && img.naturalWidth),
    )
    .toBeGreaterThan(0);

  // the slider moves with the keys
  const divider = page.getByRole("slider", { name: "Divider between the versions" });
  await divider.focus();
  await page.keyboard.press("End");
  await expect(divider).toHaveAttribute("aria-valuenow", "100");

  // at the far right the handle stays whole and can be grabbed by its left half, then dragged back
  const picture = page.locator("[class*=scrub]");
  const frame = (await picture.boundingBox())!;
  const grip = (await divider.boundingBox())!;
  expect(grip.x + grip.width).toBeLessThanOrEqual(frame.x + frame.width + 0.5);
  await page.mouse.move(grip.x + 8, grip.y + grip.height / 2);
  await page.mouse.down();
  await page.mouse.move(frame.x + frame.width * 0.6, grip.y + grip.height / 2, { steps: 6 });
  await page.mouse.up();
  await expect(divider).toHaveAttribute("aria-valuenow", /^(59|60|61)$/);
  // a click anywhere on the picture jumps the divider there
  await page.mouse.click(frame.x + frame.width * 0.25, frame.y + frame.height * 0.8);
  await expect(divider).toHaveAttribute("aria-valuenow", /^(24|25|26)$/);
  await page.mouse.click(frame.x + frame.width - 2, frame.y + frame.height / 2);
  await expect(divider).toHaveAttribute("aria-valuenow", "100");

  // dragging across the picture and up over the text above it selects nothing and drags no picture away
  const title = (await page
    .getByRole("heading", { name: "IMG_0403.jpg", level: 1 })
    .boundingBox())!;
  await page.mouse.move(frame.x + frame.width * 0.8, frame.y + frame.height / 2);
  await page.mouse.down();
  await page.mouse.move(frame.x + frame.width * 0.2, frame.y + frame.height / 2, { steps: 6 });
  await page.mouse.move(title.x, title.y + title.height / 2, { steps: 6 });
  expect(await page.evaluate(() => window.getSelection()?.toString())).toBe("");
  expect(await page.evaluate(() => document.body.style.userSelect)).toBe("none");
  await page.mouse.up();
  expect(await page.evaluate(() => window.getSelection()?.toString())).toBe("");
  expect(await page.evaluate(() => document.body.style.userSelect)).toBe("");

  // the earlier versions can be kept to the team, and the setting stays
  const earlier = page.getByRole("switch", { name: "Let client see earlier versions" });
  await expect(earlier).toBeChecked();
  await earlier.click();
  await expect(earlier).not.toBeChecked();
  await page.reload();
  await expect(
    page.getByRole("switch", { name: "Let client see earlier versions" }),
  ).not.toBeChecked();
});
