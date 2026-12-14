// SPDX-License-Identifier: AGPL-3.0-only
import { expect, test } from "@playwright/test";
import { env, signIn } from "./login";

// the pills of the dark theme: Yes green, Maybe yellow, No red
const green = "rgb(31, 61, 38)";
const yellow = "rgb(69, 56, 26)";
const red = "rgb(74, 35, 33)";

test("a chosen flag has its own color, and the gallery can switch that off and on", async ({
  page,
}) => {
  test.setTimeout(60_000);
  await signIn(page);
  const shoot = env("SHOOTBOX_E2E_CLIENT");
  const lightbox = `/shoots/${shoot}/a/${env("SHOOTBOX_E2E_CLIENT_ASSET")}`;
  const pill = (name: string) => page.getByRole("button", { name, exact: true });
  const background = (name: string) =>
    pill(name).evaluate((el) => getComputedStyle(el).backgroundColor);

  await page.goto(lightbox);
  for (const [name, color] of [
    ["Yes", green],
    ["Maybe", yellow],
    ["No", red],
  ] as const) {
    await pill(name).click();
    await expect(pill(name)).toHaveAttribute("aria-pressed", "true");
    await expect.poll(() => background(name)).toBe(color);
  }

  // the gallery switches it off: a chosen flag is green whichever it is
  const colored = async (on: boolean) => {
    await page.goto(`/shoots/${shoot}`);
    await page.getByRole("button", { name: "Share", exact: true }).click();
    await page
      .getByRole("dialog", { name: "Share shoot" })
      .getByRole("button", { name: "Link settings" })
      .click();
    const flags = page
      .getByRole("dialog", { name: "Share gallery" })
      .getByRole("switch", { name: /^Colored flags/ });
    await expect(flags).toBeChecked({ checked: !on });
    const stored = page.waitForResponse(
      (r) => r.url().includes(`/v1/shoots/${shoot}`) && r.request().method() === "PATCH",
    );
    await flags.setChecked(on);
    await stored;
    await expect(flags).toBeChecked({ checked: on });
  };
  await colored(false);
  await page.goto(lightbox);
  await expect(pill("No")).toHaveAttribute("aria-pressed", "true");
  await expect.poll(() => background("No")).toBe(green);
  await pill("Maybe").click();
  await expect.poll(() => background("Maybe")).toBe(green);

  // and back on, which also is how the gallery was left; the flag is cleared again
  await colored(true);
  await page.goto(lightbox);
  await expect.poll(() => background("Maybe")).toBe(yellow);
  await pill("Maybe").click();
  await expect(pill("Maybe")).toHaveAttribute("aria-pressed", "false");
});
