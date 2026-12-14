# Architecture

The longer story and the reasons are in [PROJECT.md](../PROJECT.md), section 4 and the decisions log. This page is the short map.

## Parts

| Part | Tech | Job |
|---|---|---|
| `server/` | Kotlin, Ktor | The API, review logic, media jobs. One process |
| `web/` | Next.js, TypeScript | The photographer's app and the client gallery. Passes `/v1` (team) and `/g/v1` (clients) to the server |
| `cli/` | Go, standard library only | Darktable workflow over the API |
| `api/` | OpenAPI 3 | The contract. Changed first |
| `deploy/` | Docker Compose | Images and examples |

Browsers talk to the web app only. The server is not published by the compose files.

## Server layers

Hexagonal (ports and adapters). Dependencies point inward.

```
domain        pure Kotlin: entities, rules (no framework, database or IO)
application   use cases and the ports they need
adapters
  inbound/http          Ktor routes, DTOs, error mapping
  outbound/persistence  Exposed repositories, Flyway migrations
  outbound/storage      local files (S3 later)
  outbound/media        libvips and ffmpeg
  outbound/jobs         background work
  outbound/mail         SMTP
  outbound/security     argon2id, rate limits, signed links
  outbound/events       live updates
```

## Data

SQLite by default, MariaDB or PostgreSQL if you choose. Schema changes are Flyway migrations (`server/src/main/resources/db/migration`) that must run on all three. Files are on disk in the data directory. Originals are never changed. Previews, thumbnails and video versions are derived.

Main entities: organization, user and membership, shoot, asset with versions, share link and share session, review marks (stars, color labels, flag, like), comments and annotations, collections, audit and activity events, API keys.

## Who can see what

- The web app's staff route sends the signed-in person's cookie, the guest route sends only the client's share session.
- Clients get a share session from a link. A link has a role, optional password and end date, and a set of tools.
- Team-only data (collections, the clients' marks, the inbox) is refused to guests at the server, not only hidden in the page.

## Realtime

One Server-Sent Events stream per shoot carries comments, selections, finished files and who is viewing. Browsers reconnect by themselves.

## Memory budget

App plus database should stay under 512 MB. The JVM runs with a 256 MB heap cap and a serial collector, and libvips concurrency is low. Measured numbers are in [deploy.md](deploy.md#memory).

## Design

The screens in `references/` (PNG and `shootbox-dark.figcraft`) are the reference for the web app. Pages are checked against them. See [development.md](development.md).
