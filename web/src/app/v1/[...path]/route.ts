// SPDX-License-Identifier: AGPL-3.0-only
import { proxy } from "@/lib/proxyRoute";

export const dynamic = "force-dynamic";

/** The photographer's way to the server: /v1 with the visitor's session cookie. */
const handler = proxy("staff");

export {
  handler as GET,
  handler as POST,
  handler as PUT,
  handler as PATCH,
  handler as DELETE,
  handler as HEAD,
};
