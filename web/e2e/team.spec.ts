// SPDX-License-Identifier: AGPL-3.0-only
import { expect, test } from "@playwright/test";
import { signIn } from "./login";

test("the owner invites a team member, who joins, and then changes the role, disables, enables and withdraws", async ({
  page,
  browser,
}) => {
  test.setTimeout(90_000);
  await signIn(page);
  await page.goto("/settings/team");
  await expect(page.getByRole("heading", { name: "Team", level: 1 })).toBeVisible();
  // the sidebar stays, with Team marked as the page we are on
  await expect(page.getByRole("link", { name: "Team" }).first()).toHaveAttribute(
    "aria-current",
    "page",
  );
  await expect(page.getByRole("main").getByRole("listitem").first()).toContainText(
    "Han Solo (you)",
  );

  // no mail server in the test: the address is shown to pass on
  await page.getByLabel("Email address").fill("ahsoka@rebels.example");
  await page.getByRole("button", { name: "Send invite" }).click();
  const note = page.getByRole("status");
  await expect(note).toContainText(
    "No email went out. Send this link to ahsoka@rebels.example yourself:",
  );
  const address = (await note.locator("code").textContent())!;
  expect(address).toMatch(/\/join\/[A-Za-z0-9_-]+$/);
  const row = page
    .getByRole("main")
    .getByRole("listitem")
    .filter({ hasText: "ahsoka@rebels.example" });
  await expect(row).toContainText("invited, runs out");
  // an address that has an account is refused with a reason
  await page.getByLabel("Email address").fill("han@rebels.example");
  await page.getByRole("button", { name: "Send invite" }).click();
  await expect(page.locator("p[role=alert]")).toHaveText("This address has an account already.");

  // the new member makes an account and lands on the shoots
  const ahsoka = await browser.newContext();
  const theirs = await ahsoka.newPage();
  await theirs.goto(address);
  await expect(theirs.getByRole("heading", { name: "Team" })).toBeVisible();
  await theirs.getByLabel("Your name").fill("Ahsoka T.");
  await theirs.getByLabel("Password, 12 characters or more").fill("short");
  await theirs.getByRole("button", { name: "Create account" }).click();
  await expect(theirs.getByText("Use at least 12 characters.")).toBeVisible();
  await theirs.getByLabel("Password, 12 characters or more").fill("a long passphrase here");
  await theirs.getByRole("button", { name: "Create account" }).click();
  await expect(theirs.getByRole("heading", { name: "Shoots", level: 1 })).toBeVisible();
  // the link works once
  const again = await browser.newPage();
  await again.goto(address);
  await expect(
    again.getByRole("heading", { name: "This invitation no longer works" }),
  ).toBeVisible();

  // the owner sees them as active, makes them an admin, disables and enables them
  await page.reload();
  const person = page.getByRole("main").getByRole("listitem").filter({ hasText: "Ahsoka T." });
  await expect(person).toContainText("Active");
  const role = person.getByLabel("Role: Ahsoka T.");
  const changed = page.waitForResponse((r) => r.request().method() === "PATCH" && r.ok());
  await role.selectOption("admin");
  await changed;
  await page.reload();
  await expect(page.getByLabel("Role: Ahsoka T.")).toHaveValue("admin");

  const off = page.waitForResponse((r) => r.request().method() === "PATCH" && r.ok());
  await person.getByRole("button", { name: "Disable: Ahsoka T." }).click();
  await off;
  await expect(person).toContainText("Disabled");
  // a disabled person is signed out at once
  await theirs.reload();
  await expect(theirs).toHaveURL(/\/login$/);
  const on = page.waitForResponse((r) => r.request().method() === "PATCH" && r.ok());
  await person.getByRole("button", { name: "Enable: Ahsoka T." }).click();
  await on;
  await expect(person).toContainText("Active");

  // an invitation is withdrawn, and its link stops working
  await page.getByLabel("Email address").fill("kanan@rebels.example");
  await page.getByRole("button", { name: "Send invite" }).click();
  const link = (await page.getByRole("status").locator("code").textContent())!;
  const gone = page.waitForResponse((r) => r.request().method() === "DELETE" && r.ok());
  await page.getByRole("button", { name: "Withdraw: kanan@rebels.example" }).click();
  await gone;
  await expect(page.getByText("kanan@rebels.example")).toHaveCount(0);
  await again.goto(link);
  await expect(
    again.getByRole("heading", { name: "This invitation no longer works" }),
  ).toBeVisible();
});
