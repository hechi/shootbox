// SPDX-License-Identifier: AGPL-3.0-only
import { NewShootPreview } from "@/components/newshoot/NewShootPreview";
import { notFound } from "next/navigation";

/** The new shoot page in the state of the reference screen 04, to compare the layout with the picture. */
export default function DesignNewShoot() {
  if (process.env.SHOOTBOX_DESIGN_FIXTURES !== "1") notFound();
  return <NewShootPreview />;
}
