// SPDX-License-Identifier: AGPL-3.0-only
import { expect, test } from "@playwright/test";
import { env, signIn } from "./login";

test("the photographer reviews a clip: plays, selects a section and comments on it", async ({
  page,
}) => {
  test.setTimeout(60_000);
  await signIn(page);
  await page.goto(`/shoots/${env("SHOOTBOX_E2E_CLIPS")}/a/${env("SHOOTBOX_E2E_CLIP_A")}`);
  await expect(page.getByRole("heading", { level: 1 })).toHaveText(/CLIP_a\.mp4\s*1 \/ 2 clips/);
  await expect(page.getByRole("heading", { name: "Clips in this shoot" })).toBeVisible();
  await expect(page.getByLabel("Position in the clip")).toHaveAttribute("aria-valuemax", "6");

  // the clip plays and pauses
  const video = page.locator("video");
  await expect.poll(() => video.evaluate((v: HTMLVideoElement) => v.readyState)).toBeGreaterThan(0);
  await page.getByRole("button", { name: "Play" }).click();
  await expect(page.getByRole("button", { name: "Pause" })).toBeVisible();
  await page.getByRole("button", { name: "Pause" }).click();
  await expect(page.getByRole("button", { name: "Play" })).toBeVisible();

  // a click on the track moves the playhead
  const track = page.getByLabel("Position in the clip");
  const box = (await track.boundingBox())!;
  await page.mouse.click(box.x + box.width * 0.5, box.y + box.height / 2);
  await expect(page.getByText(/^0:03 \/ 0:06$/)).toBeVisible();

  // a drag selects a section, and the comment goes to it
  await page.mouse.move(box.x + box.width * 0.2, box.y + box.height / 2);
  await page.mouse.down();
  await page.mouse.move(box.x + box.width * 0.5, box.y + box.height / 2, { steps: 6 });
  await page.mouse.up();
  const field = page.getByRole("textbox", { name: "Add a comment" });
  await expect(field).toHaveAttribute("placeholder", "Comment at 0:01 – 0:03");
  await page.keyboard.press("c");
  await expect(field).toBeFocused();
  await field.fill("Trim the start of this part.");
  await page.getByRole("button", { name: "Send" }).click();
  const chip = page.getByRole("button", { name: "Go to 0:01" });
  await expect(chip).toBeVisible();
  await expect(page.getByText("Trim the start of this part.")).toBeVisible();
  // the field goes back to the moment of the playhead
  await expect(field).toHaveAttribute("placeholder", /^Comment at 0:0\d$/);

  // the server has the range, and a reload brings the comment back on its place
  const res = await page.request.get(`/v1/assets/${env("SHOOTBOX_E2E_CLIP_A")}/comments`);
  const items = (
    (await res.json()) as { items: { timecode?: { startMs: number; endMs?: number } }[] }
  ).items;
  expect(items).toHaveLength(1);
  expect(items[0]!.timecode!.startMs).toBeGreaterThan(900);
  expect(items[0]!.timecode!.endMs).toBeGreaterThan(2800);
  await page.reload();
  await page.getByRole("button", { name: "Go to 0:01" }).click();
  await expect(page.getByText(/^0:01 \/ 0:06$/)).toBeVisible();

  // next clip: the strip and the keys stay with the clips
  await page.keyboard.press("Escape");
  await page.goto(`/shoots/${env("SHOOTBOX_E2E_CLIPS")}/a/${env("SHOOTBOX_E2E_CLIP_A")}`);
  await page.keyboard.press("ArrowRight");
  await expect(page.getByRole("heading", { level: 1 })).toHaveText(/CLIP_b\.mp4\s*2 \/ 2 clips/);
});
