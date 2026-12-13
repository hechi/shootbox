// SPDX-License-Identifier: AGPL-3.0-only
import { expect, test, type Page } from "@playwright/test";
import { env, signIn } from "./login";

const open = async (page: Page, shoot: string) => {
  await page.goto(`/shoots/${shoot}`);
  await page.getByRole("button", { name: "Share", exact: true }).click();
  const dialog = page.getByRole("dialog", { name: "Share shoot" });
  await expect(dialog.getByText("Han Solo (you)")).toBeVisible();
  return dialog;
};

test("the photographer invites a client, who makes an account, and then changes and ends their access", async ({
  page,
  browser,
}) => {
  test.setTimeout(90_000);
  const shoot = env("SHOOTBOX_E2E_CLIPS");
  await signIn(page);
  let dialog = await open(page, shoot);
  await expect(dialog.getByRole("heading", { name: "Share shoot" })).toBeVisible();
  // the team is listed, with the owner marked
  await expect(dialog.getByRole("listitem").first()).toContainText("Owner");

  // an invitation: no mail server in the test, so the address is shown to pass on
  await dialog.getByLabel("Email address").fill("pat@example.org");
  await dialog.getByRole("button", { name: "Send invite" }).click();
  const note = dialog.getByRole("status");
  await expect(note).toContainText(
    "No email went out. Send this link to pat@example.org yourself:",
  );
  const address = (await note.locator("code").textContent())!;
  expect(address).toMatch(/\/invite\/[A-Za-z0-9_-]+$/);
  await expect(dialog.getByRole("listitem").filter({ hasText: "pat@example.org" })).toContainText(
    "invited, runs out",
  );
  // a wrong thing is explained
  await dialog.getByLabel("Email address").fill("han@rebels.example");
  await dialog.getByRole("button", { name: "Send invite" }).click();
  await expect(dialog.getByRole("alert")).toHaveText(
    "This person is on your team and sees every shoot.",
  );

  // the client opens the invitation, makes an account and lands in the gallery
  const pat = await browser.newContext();
  const phone = await pat.newPage();
  await phone.goto(address);
  await expect(phone.getByRole("heading", { name: "E2E Clips" })).toBeVisible();
  await phone.getByLabel("Your name").fill("Pat Q.");
  await phone.getByLabel("Password, 12 characters or more").fill("short");
  await phone.getByRole("button", { name: "Create account" }).click();
  await expect(phone.getByText("Use at least 12 characters.")).toBeVisible();
  await phone.getByLabel("Password, 12 characters or more").fill("a long passphrase here");
  await phone.getByRole("button", { name: "Create account" }).click();
  await expect(phone).toHaveURL(/\/s\/[A-Za-z0-9_-]+$/);
  await expect(phone.getByText("E2E Clips", { exact: true })).toBeVisible();
  // the invitation is used once
  const again = await browser.newPage();
  await again.goto(address);
  await expect(
    again.getByRole("heading", { name: "This invitation no longer works" }),
  ).toBeVisible();
  await again.close();

  // back to the list: Pat has an account now, and a role that can change
  dialog = await open(page, shoot);
  const row = dialog.getByRole("listitem").filter({ hasText: "pat@example.org" });
  await expect(row).toContainText("(account)");
  await row.getByRole("combobox").selectOption("collaborator");
  await expect(row.getByRole("combobox")).toHaveValue("collaborator");
  // as a collaborator, Pat sees this shoot and no other
  await phone.goto("/");
  await expect(phone.getByRole("heading", { name: "E2E Clips" })).toBeVisible();
  await expect(phone.getByRole("heading", { name: "E2E Gallery" })).toHaveCount(0);
  // and with the access ended, none
  await row.getByRole("combobox").selectOption("remove");
  await expect(dialog.getByRole("listitem").filter({ hasText: "pat@example.org" })).toHaveCount(0);
  await phone.goto(`/shoots/${shoot}`);
  await expect(phone.getByRole("heading", { name: "E2E Clips" })).toHaveCount(0);
  await pat.close();
});

test("a guest of the link is invited to make an account, and keeps being the same person", async ({
  page,
  browser,
}) => {
  test.setTimeout(90_000);
  const shoot = env("SHOOTBOX_E2E_CLIPS");
  await signIn(page);
  // the link of the shoot (made by the invitation of the test before), and a guest who opens it
  const links = (await (await page.request.get(`/v1/shoots/${shoot}/shares`)).json()) as {
    items: { url: string; revokedAt?: string }[];
  };
  const token = links.items.find((l) => !l.revokedAt)!.url.split("/s/")[1]!;
  const guest = await browser.newPage();
  await guest.goto(`/s/${token}`);
  await guest.getByLabel("Your name").fill("Lando C.");
  await guest.getByRole("button", { name: "Open gallery" }).click();
  await expect(guest.getByText("E2E Clips", { exact: true })).toBeVisible();

  const dialog = await open(page, shoot);
  const row = dialog.getByRole("listitem").filter({ hasText: "Lando C." });
  await expect(row).toContainText("guest via link, no account");
  await row.getByRole("button", { name: "Create account?" }).click();
  await expect(dialog.getByLabel("Email address")).toHaveAttribute(
    "placeholder",
    "Email address of Lando C.",
  );
  await dialog.getByLabel("Email address").fill("lando@example.org");
  await dialog.getByRole("button", { name: "Send invite" }).click();
  const address = (await dialog.getByRole("status").locator("code").textContent())!;
  // the guest row gives way to the invitation
  await expect(dialog.getByRole("listitem").filter({ hasText: "guest via link" })).toHaveCount(0);
  await expect(dialog.getByRole("listitem").filter({ hasText: "lando@example.org" })).toContainText(
    "invited",
  );

  const account = await browser.newPage();
  await account.goto(address);
  await account.getByLabel("Your name").fill("Lando Calrissian");
  await account.getByLabel("Password, 12 characters or more").fill("a long passphrase here");
  await account.getByRole("button", { name: "Create account" }).click();
  await expect(account).toHaveURL(/\/s\/[A-Za-z0-9_-]+$/);
  // the guest's session is the account from now on
  const me = (await (await guest.request.get(`/g/v1/share/${token}/me`)).json()) as {
    hasAccount: boolean;
  };
  expect(me.hasAccount).toBe(true);
  // and the list names the account
  const next = await open(page, shoot);
  await expect(next.getByRole("listitem").filter({ hasText: "lando@example.org" })).toContainText(
    "(account)",
  );
  // a signed-in client opens the link as themselves, without giving a name
  const second = await browser.newContext();
  const sign = await second.newPage();
  await sign.goto("/login");
  await sign.getByLabel("Email").fill("lando@example.org");
  await sign.getByLabel("Password").fill("a long passphrase here");
  await Promise.all([
    sign.waitForResponse((r) => r.url().includes("/v1/auth/login") && r.ok()),
    sign.getByRole("button", { name: /sign in/i }).click(),
  ]);
  await sign.goto(`/s/${token}`);
  await expect(sign.getByText("E2E Clips", { exact: true })).toBeVisible();
  await expect(sign.getByLabel("Your name")).toHaveCount(0);
  await second.close();
});
