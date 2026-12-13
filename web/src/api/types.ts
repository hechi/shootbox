// SPDX-License-Identifier: AGPL-3.0-only
import type { components } from "./schema";

type Schemas = components["schemas"];

export type Shoot = Schemas["Shoot"];
export type ShootPage = Schemas["ShootPage"];
export type EventPage = Schemas["EventPage"];
export type StorageUsage = Schemas["StorageUsage"];
export type Asset = Schemas["Asset"];
export type AssetPage = Schemas["AssetPage"];
export type AssetCounts = NonNullable<AssetPage["counts"]>;
export type ColorLabel = Schemas["ColorLabel"];
export type Flag = Schemas["Flag"];
export type ActivityEvent = Schemas["Event"];
export type ViewerList = Schemas["ViewerList"];
export type Viewer = ViewerList["items"][number];
export type SharePublic = Schemas["SharePublic"];
export type ShareGuest = Schemas["ShareGuest"];
export type ReviewTools = Schemas["ReviewTools"];
export type Comment = Schemas["Comment"];
export type Annotation = Schemas["Annotation"];
export type Shape = Schemas["Shape"];
export type ReviewState = Schemas["ReviewState"];
export type Revision = Schemas["Revision"];
export type Upload = Schemas["Upload"];
export type ApiKey = Schemas["ApiKey"];
export type ApiKeyCreated = Schemas["ApiKeyCreated"];
export type ApiScope = Schemas["ApiScope"];
export type ShareLink = Schemas["ShareLink"];
export type ShootMode = Schemas["ShootMode"];
export type Theme = Schemas["Theme"];
export type Branding = Schemas["Branding"];
export type LinkBranding = Schemas["LinkBranding"];
export type Member = Schemas["Member"];
export type InviteResult = Schemas["InviteResult"];
export type InvitationInfo = Schemas["InvitationInfo"];
export type InvitationAccepted = Schemas["InvitationAccepted"];
export type User = Schemas["User"];
