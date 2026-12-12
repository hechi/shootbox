// SPDX-License-Identifier: AGPL-3.0-only
import { apiBase } from "@/api/server";
import { forwardHeaders, guestHeaders, rewriteLocation, sameOrigin } from "@/lib/proxy";
import type { NextRequest } from "next/server";

export type Context = { params: Promise<{ path: string[] }> };

const problem = (status: number, title: string, code: string) =>
  Response.json(
    { title, status, code },
    { status, headers: { "content-type": "application/problem+json" } },
  );

/**
 * Passes a request on to the ShootBox server, so the browser talks to one origin only. `staff` sends the visitor's
 * cookies (the photographer's session); `guest` sends the client's share session and nothing else. Writes from
 * another origin are refused here, as the server does itself.
 */
export function proxy(mode: "staff" | "guest") {
  return async (req: NextRequest, context: Context): Promise<Response> => {
    if (!sameOrigin(req.method, req.headers)) return problem(403, "Forbidden", "auth.cross_origin");
    const { path } = await context.params;
    const target = `${apiBase()}/v1/${path.map(encodeURIComponent).join("/")}${req.nextUrl.search}`;
    const hasBody = req.method !== "GET" && req.method !== "HEAD";
    let upstream: Response;
    try {
      upstream = await fetch(target, {
        method: req.method,
        headers: mode === "guest" ? guestHeaders(req.headers) : forwardHeaders(req.headers),
        body: hasBody ? req.body : undefined,
        // @ts-expect-error duplex is needed to send a stream and is not in the fetch types yet
        duplex: "half",
        redirect: "manual",
        cache: "no-store",
      });
    } catch {
      return problem(502, "Bad Gateway", "server.unreachable");
    }
    const headers = new Headers(upstream.headers);
    // fetch has already unpacked the body: these two no longer describe it
    headers.delete("content-encoding");
    headers.delete("content-length");
    // the guest proxy never lets the server set the photographer's cookie
    if (mode === "guest") headers.delete("set-cookie");
    const location = headers.get("location");
    if (location) headers.set("location", rewriteLocation(location, apiBase()));
    return new Response(upstream.body, { status: upstream.status, headers });
  };
}
