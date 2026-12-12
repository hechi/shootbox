// SPDX-License-Identifier: AGPL-3.0-only
import { apiBase } from "@/api/server";
import { forwardHeaders, rewriteLocation, sameOrigin } from "@/lib/proxy";
import type { NextRequest } from "next/server";

export const dynamic = "force-dynamic";

type Context = { params: Promise<{ path: string[] }> };

/**
 * The browser talks to this app only. This handler passes /v1 on to the ShootBox server, so the session cookie
 * belongs to one origin and no cross-site setup is needed. Writes from another origin are refused here, as the
 * server does itself.
 */
async function proxy(req: NextRequest, context: Context): Promise<Response> {
  if (!sameOrigin(req.method, req.headers)) {
    return Response.json(
      { title: "Forbidden", status: 403, code: "auth.cross_origin" },
      { status: 403, headers: { "content-type": "application/problem+json" } },
    );
  }
  const { path } = await context.params;
  const target = `${apiBase()}/v1/${path.map(encodeURIComponent).join("/")}${req.nextUrl.search}`;
  const hasBody = req.method !== "GET" && req.method !== "HEAD";
  let upstream: Response;
  try {
    upstream = await fetch(target, {
      method: req.method,
      headers: forwardHeaders(req.headers),
      body: hasBody ? req.body : undefined,
      // @ts-expect-error duplex is needed to send a stream and is not in the fetch types yet
      duplex: "half",
      redirect: "manual",
      cache: "no-store",
    });
  } catch {
    return Response.json(
      { title: "Bad Gateway", status: 502, code: "server.unreachable" },
      { status: 502, headers: { "content-type": "application/problem+json" } },
    );
  }
  const headers = new Headers(upstream.headers);
  // fetch has already unpacked the body: these two no longer describe it
  headers.delete("content-encoding");
  headers.delete("content-length");
  const location = headers.get("location");
  if (location) headers.set("location", rewriteLocation(location, apiBase()));
  return new Response(upstream.body, { status: upstream.status, headers });
}

export {
  proxy as GET,
  proxy as POST,
  proxy as PUT,
  proxy as PATCH,
  proxy as DELETE,
  proxy as HEAD,
};
