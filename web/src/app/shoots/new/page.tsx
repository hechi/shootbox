// SPDX-License-Identifier: AGPL-3.0-only
import { NewShoot } from "@/components/newshoot/NewShoot";
import type { Metadata } from "next";

export const metadata: Metadata = { title: "New shoot" };

export default function NewShootPage() {
  return <NewShoot />;
}
