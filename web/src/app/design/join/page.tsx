// SPDX-License-Identifier: AGPL-3.0-only
import { GuestJoin } from "@/components/client/GuestJoin";
import { notFound } from "next/navigation";

/** The first step of a share link with the data of screen 12, to compare with the picture. */
export default function DesignJoin() {
  if (process.env.SHOOTBOX_DESIGN_FIXTURES !== "1") notFound();
  return (
    <GuestJoin
      token="design"
      studioName="Han Solo"
      shootName="Summer campaign"
      passwordRequired={false}
    />
  );
}
