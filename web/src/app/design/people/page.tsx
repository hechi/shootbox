// SPDX-License-Identifier: AGPL-3.0-only
import { ShareButton } from "@/components/share/ShareDialog";
import { peopleFixture, shareFixture } from "@/lib/designFixtures";
import { notFound } from "next/navigation";

/** The share dialog with the people and the data of the reference screen 17. */
export default function DesignPeople() {
  if (process.env.SHOOTBOX_DESIGN_FIXTURES !== "1") notFound();
  return (
    <ShareButton
      shootId="summer"
      mode="collaboration"
      tools={{ annotations: true }}
      initialOpen
      preset={shareFixture.links}
      // screen 42 shows three people: the owner, a client with an account and a guest of "Client review"
      people={peopleFixture
        .filter((p) => p.role !== "collaborator")
        .map((p) => (p.kind === "guest" ? { ...p, linkLabel: "Client review" } : p))}
      className="visually-hidden"
    />
  );
}
