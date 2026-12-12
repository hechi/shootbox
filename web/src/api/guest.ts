// SPDX-License-Identifier: AGPL-3.0-only
import { GUEST_COOKIE } from "@/lib/proxy";
import { cookies } from "next/headers";
import { ApiError, apiBase } from "./server";

/**
 * Reads from the server as the client of a share link, with the session from the guest cookie. Unlike `apiGet` a
 * missing session is not sent to the sign-in page: the caller asks for the client's name instead.
 */
export async function guestGet<T>(path: string, withSession = true): Promise<T> {
  const session = withSession ? (await cookies()).get(GUEST_COOKIE)?.value : undefined;
  const headers: Record<string, string> = { accept: "application/json" };
  if (session) headers["x-share-session"] = session;
  let res: Response;
  try {
    res = await fetch(`${apiBase()}/v1${path}`, { headers, cache: "no-store" });
  } catch (cause) {
    throw new ApiError(0, undefined, `cannot reach the ShootBox server: ${String(cause)}`);
  }
  if (!res.ok) {
    const problem = (await res.json().catch(() => ({}))) as { title?: string; code?: string };
    throw new ApiError(res.status, problem.code, problem.title ?? `HTTP ${res.status}`);
  }
  return (await res.json()) as T;
}
