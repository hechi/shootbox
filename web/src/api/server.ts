// SPDX-License-Identifier: AGPL-3.0-only
import { cookies } from "next/headers";
import { redirect } from "next/navigation";

/** Where the ShootBox server listens. The browser never talks to it directly: it goes through /v1 of this app. */
export function apiBase(): string {
  return (process.env.SHOOTBOX_API_URL ?? "http://localhost:8080").replace(/\/+$/, "");
}

export class ApiError extends Error {
  constructor(
    readonly status: number,
    readonly code: string | undefined,
    message: string,
  ) {
    super(message);
  }
}

/**
 * Reads from the server with the visitor's session. Without a valid session the visitor goes to the sign-in page.
 * Call it from server components only.
 */
export async function apiGet<T>(path: string): Promise<T> {
  const cookie = (await cookies()).toString();
  let res: Response;
  try {
    res = await fetch(`${apiBase()}/v1${path}`, {
      headers: { cookie, accept: "application/json" },
      cache: "no-store",
    });
  } catch (cause) {
    throw new ApiError(0, undefined, `cannot reach the ShootBox server: ${String(cause)}`);
  }
  if (res.status === 401) redirect("/login");
  if (!res.ok) {
    const problem = (await res.json().catch(() => ({}))) as { title?: string; code?: string };
    throw new ApiError(res.status, problem.code, problem.title ?? `HTTP ${res.status}`);
  }
  return (await res.json()) as T;
}
