// SPDX-License-Identifier: AGPL-3.0-only
import { apiGet } from "@/api/server";
import type { TeamMember } from "@/api/types";
import { Team } from "@/components/team/Team";
import type { Metadata } from "next";

export const metadata: Metadata = { title: "Team" };

export default async function TeamPage() {
  const list = await apiGet<{ items: TeamMember[] }>("/org/members");
  return <Team initial={list.items} />;
}
