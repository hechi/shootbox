// SPDX-License-Identifier: AGPL-3.0-only
import { proxy } from "@/lib/proxyRoute";

export const dynamic = "force-dynamic";

/** A client's way to the server, from the pages of a share link: /v1 with their share session. */
const handler = proxy("guest");

export {
  handler as GET,
  handler as POST,
  handler as PUT,
  handler as PATCH,
  handler as DELETE,
  handler as HEAD,
};
