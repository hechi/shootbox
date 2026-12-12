# ShootBox: project memory

Status: PLANNING. Design awaiting approval. No code written yet.
Last updated: 2026-12-11

Open-source, self-hosted client proofing and delivery for photographers. Clients review, select, rate and comment on images. Selections flow back into Darktable (first class) and optionally LightCraft.

## 1. Source material

- `references/*.png` (19 screens, 00–18) and `references/shootbox-dark.figcraft`. Dark theme, yellow accent `#FFD84D`, Inter, radius 12.
- Copy of the figcraft file for the MCP: `/home/poxy/Projects/figcraft/the earlier reference product/shootbox-dark.figcraft` (FigCraft can only read from that folder).
- The first screens used hearts/likes, a third-party editor export dialog and no-login guests. The product brief differs in places, see section 2.

Screens in references: 00 product analysis, 01 user flow, 02 design system, 03 dashboard, 04 new shoot + upload, 05 gallery editor, 06 share settings, 07 client gallery, 08 lightbox + scribble, 09 presentation, 10 export selects, 11 activity, 12 mobile client, 13 photo versions.

## 2. Gaps between the screens and the brief (design to update)

| Brief | Current screens | Change needed |
|---|---|---|
| 1–5 stars + 5 color labels + flag yes/no/maybe | Colors (green/yellow/red/blue/purple) + heart likes | Add star rating. Decide whether "like" stays (see questions) |
| Darktable / LightCraft sync | Export dialog for another editor (10) | Replace with Darktable + LightCraft sync and API key screen. Keep file-name list as fallback |
| Light, dark, light-gray proofing theme, background brightness slider | Dark only | Add theme switcher, neutral gray canvas, brightness control |
| Soft-proof / ICC | none | Add ICC indicator in lightbox |
| Maritime palette, per-brand colors | yellow only | Add theme preset picker in Settings |
| Roles: owner, admin, collaborator, client | Photographer / team / guest | Add Team + share (collaborator vs client) UI |
| Webhooks, API keys, audit log | none | Add Settings > Integrations screen |
| JPG primary, RAW optional, MP4 nice-to-have | Upload accepts RAW, TIFF, PSD, MOV | Mark RAW as optional/archival. Drop PSD/TIFF/MOV from MVP |
| Scribbles | Freehand pen | Brief says "optional region annotations". Keep, store as region + note |

### Added screens (approved)
Added to the figcraft file (`/home/poxy/Projects/figcraft/the earlier reference product/shootbox-dark.figcraft`, frames 14–18). PNG exports of all screens are in `references/`.
- 14 Lightbox on the light-gray proofing theme: 1–5 stars, 5 color labels, yes/maybe/no flags, heart, comments, canvas brightness slider, ICC badge.
- 15 Integrations: API keys, CLI snippet, Darktable label mapping (plugin marked "planned"), sync rules.
- 16 Appearance: Dark, Light, Light gray proofing, Maritime. Brightness, ICC and soft-proof toggles, branding.
- 17 Share to people: invite as collaborator or client, guest-to-account prompt, per-link review tools.
- 18 Video playback and clip review: player with scrub track, section selection, time-coded comments and annotations, clip strip, same rating/label/flag/heart controls.
- Updated to the new model: 05 gallery editor (stars, label and flag filters, video badge), 07 client gallery, 08 lightbox, 10 Darktable CLI sync (replaces the old export dialog), 12 mobile client, plus text on 00, 01, 04, 06.
- Not changed: 03, 09, 11, 13 (no conflicting content).
- Exports: `references/`. The updated design file is also copied over `references/shootbox-dark.figcraft`.

## 3. Scope

### MVP
- Orgs, users, memberships (owner, admin, collaborator, client).
- Shoots, albums, assets (JPG original + renditions via libvips, ICC preserved, optional watermark).
- Share links: client or collaborator, password, expiry, per-link permissions, signed downloads.
- Review: 1–5 stars, 5 color labels (enabled per shoot), flag yes/no/maybe, comments, region annotations.
- Revisions per asset: compare (slider, side by side), changelog, approve, delivery set (ZIP). Originals preserved.
- Public REST API + OpenAPI, API keys, CLI for deltas / conflict resolution / batch apply.
- API + CLI are the integration path in the MVP. Darktable Lua plugin and LightCraft follow later.
- MP4 clips: upload, poster frame, web transcode (ffmpeg), playback with review tools.
- i18n-ready UI and emails, English only.
- Notifications: email and in-app digest. Webhooks.
- Live updates per shoot (Server-Sent Events) for comments, selections and finished files.
- Themes: light, dark, light-gray proofing, maritime preset, brand logo/colors.
- Docker Compose install, SQLite default, MariaDB/PostgreSQL supported.

### Post-MVP
- Live Ingest Agent (folder watcher, throttling, retry, pre-auth tokens) and live gallery updates from tethering.
- Direct shooting-app / Darktable streaming.
- Darktable Lua plugin, LightCraft plugin.
- Optional 2FA, S3 storage, Redis queues.

## 4. Architecture

- Backend: Kotlin + Ktor, single service. Hexagonal (ports and adapters). Exposed or jOOQ (undecided, see questions). Flyway migrations.
- Packages (proposal): `domain` (pure), `application` (use cases, ports), `adapters.in` (http, ws, cli), `adapters.out` (db, storage, imaging, mail, queue).
- DB: SQLite default, MariaDB, PostgreSQL. All three tested in CI.
- Jobs: in-process or DB-backed queue. Redis only when enabled.
- Storage: local filesystem default, S3-compatible optional (port + two adapters).
- Imaging: libvips (thumbnails, renditions, watermark, ICC kept).
- Realtime: Server-Sent Events, one stream per shoot (`GET /shoots/{id}/events`). WebSockets were dropped because SSE is simpler and enough for news that only flows from server to page (decision 2026-12-12).
- Auth: sessions for the web UI, JWT optional, scoped share tokens, signed download URLs, API keys for CLI/plugins. Rate limiting and brute-force protection. Strong password hashing (argon2id).
- Observability: structured logs, `/health`, `/metrics`, per-shoot audit events.
- Frontend: Next.js + TypeScript. Admin, gallery, review. Themes via CSS variables.
- Budget: app + DB under 512 MB RAM. This constrains JVM settings (small heap, consider CDS/native-image later) and libvips concurrency.

### Data model
User, Organization, Membership(role), Shoot, Album, Asset (original + renditions), Revision, Comment, Annotation, Rating(1–5), Label(5 colors), Flag(yes/no/maybe), ShareLink(permissions, password, expiry), DownloadToken, ActivityEvent, Webhook, BrandingSettings, AuditLog, ApiKey.

### API (illustrative)
`POST /shoots`, `GET/PATCH /shoots/{id}`, `POST /shoots/{id}/assets`, `GET /assets/{id}/renditions`, `POST /assets/{id}/revisions`, `POST /assets/{id}/ratings|labels|flags`, `POST /shoots/{id}/shares`, `POST /comments`, `POST /annotations`, `GET /events`. OpenAPI spec is the source of truth. Darktable/LightCraft label mappings are synced periodically through public endpoints.

## 5. Design system (from screens)

- Colors: text `#F4F2EE`, background `#0E0E10`, surface `#1A1A1E`, accent `#FFD84D`, yes `#3FB950`, maybe `#F2B600`, no `#E5483B`, info `#3B82F6`, purple label `#8B5CF6`.
- Type: Inter. Display 56 Bold, Title 32 Bold, Heading 20 SemiBold, Body 15, Caption 12.
- Radius 12 (cards, inputs), pill buttons. Spacing 4/8/16/24/32.
- Rules: photos carry only the small marks the reference screens show (label dot, likes, comments, clip length); other tools appear on hover. One accent per screen for the main action. Client views use the photographer's brand color.
- To add: light-gray proofing theme (neutral gray canvas, no tinted UI around images), maritime preset.

## 6. Licensing and governance

Server AGPL-3.0. CLI and SDKs MIT. Add CONTRIBUTING.md, CODE_OF_CONDUCT.md, issue templates, semver releases.

## 7. Open questions

None open. Answered 2026-12-12, see decisions log.

## 8. Decisions log

- 2026-12-11: Project documents created.
- 2026-12-11: Hearts (likes) stay, alongside 1–5 stars, 5 color labels and yes/no/maybe flags.
- 2026-12-11: Color labels are Darktable's: red, yellow, green, blue, purple.
- 2026-12-11: Clients can use a link as guest (name only) or create an optional account. Guest activity can be claimed by an account later.
- 2026-12-11: ORM is Exposed.
- 2026-12-11: Order of work: API (OpenAPI) and CLI first. Darktable Lua plugin later, as a feature request. LightCraft later still.
- 2026-12-11: Monorepo.
- 2026-12-11: MP4 upload and playback are part of the MVP (poster frame + web-friendly transcode via ffmpeg, short clips).
- 2026-12-11: English only at first. All UI strings go through an i18n layer (message keys, locale files, locale in user/guest settings) so adding a language needs no code change. Server emails and API error codes use keys too.

- 2026-12-11: Design approved (screens 00–18). AGENT.md renamed to AGENTS.md. Definition of done added: tests written and green, frontend matches reference images.

- 2026-12-11: Step 1 built. Monorepo layout, licenses, `api/openapi.yaml` (47 paths, linted with Redocly, 7 spec tests), server skeleton (Kotlin 2.4.21, Ktor 3.6.2, Gradle 9.8, JDK 21) with `/v1/health` and `/v1/health/ready`. Hexagonal layers enforced by a test. Responses are checked against the OpenAPI schemas in tests. Lint: ktlint 13.1 and detekt 2.0.0-alpha.8 (detekt 1.x does not support Kotlin 2.4).
- 2026-12-11: JVM flags in `build.gradle.kts`: `-Xmx256m -XX:+UseSerialGC`. Measured app RSS about 150 MB after 300 requests (no DB yet).
- 2026-12-11: Review state (stars, label, flag, like) uses PUT set-semantics plus a version number. Integrations pull with `GET /reviews?since=` and push with `POST /reviews:apply` (conflicts returned, resolution `report`, `prefer-local`, `prefer-remote`). This differs from the brief's illustrative `POST /ratings`.
- Open: `/metrics` is in the spec but not implemented. Auth and everything else in the spec is not implemented yet.

- 2026-12-11: Step 2 built. Flyway V1 migration (portable SQL: UUID strings, epoch-millisecond BIGINT times, JSON as TEXT), Exposed repositories, argon2id (Bouncy Castle, 19 MiB, 2 passes), server sessions (token stored as SHA-256 hash, 14 days), in-memory login rate limit (5 per email, 30 per address per 15 min), audit log. Endpoints: `POST /auth/login`, `POST /auth/logout`, `GET /me`, shoots list/create/get/patch/delete (archive, `?purge=true` for owner and admin). Same repository and migration tests run on SQLite, MariaDB and PostgreSQL via Testcontainers. 150 server tests green.
- 2026-12-11: Cookie sessions rely on SameSite=Lax plus an Origin vs Host check on state-changing requests. API keys, share sessions and 2FA are in the spec but not implemented yet. Users with the `client` role get 403 on `/shoots` until shoot memberships exist.
- 2026-12-11: Every operation in `api/openapi.yaml` also declares `4XX`, so validation (422), rate limit (429) and bad-request (400) responses are covered by the contract tests.

- 2026-12-11: Step 3 built. API keys (`sbk_` prefix, only the hash is stored, scopes `read`/`write`/`labels`, optional shoot restriction, keys cannot manage keys) with bearer auth. GitHub Actions CI (api job, server job with all three databases). Storage port with a local-disk adapter that refuses path traversal and symlinks. Resumable multipart upload (`POST /shoots/{id}/assets`, `PUT /uploads/{id}/parts/{n}`, `POST /uploads/{id}/complete`). The file type comes from the content, never from the name or declared type.
- 2026-12-11: Renditions are made by libvips and ffmpeg run as external commands (`VIPS_CONCURRENCY=1`, timeouts), behind the `MediaProcessor` port. Photos get `thumb` (400 px) and `preview` (2048 px), shrink only, ICC profile kept. Clips get `poster`, `thumb` and `video-720p`. A database-backed job queue with a background worker runs them (3 attempts, growing delay, jobs left running by a crash are recovered at start). Files are served from `GET /media/{assetId}/{kind}` through HMAC-signed links that expire after 10 minutes, with byte ranges. `GET /assets/{id}/download` redirects to such a link and writes an audit entry. Watermarked renditions and the S3 adapter are not built yet.
- 2026-12-11: Review marks (`PUT /assets/{id}/rating|label|flag|like`, `GET /shoots/{id}/reviews`, `POST /shoots/{id}/reviews:apply`). Staff share one review state per asset (stored under the actor `team`). That is the state editors sync with. Changes are written with compare-and-set on the version, so two writers cannot overwrite each other silently. `apply` checks the whole request first (unknown or repeated asset ids give 422 and nothing is applied). With `prefer-remote` a stale change is dropped and the server state comes back in `applied`. The pull cursor (`r1-<ms>`) is inclusive, so the newest items can repeat. Editors compare `version`. Label, flag and like marks of a photographer are not limited by the shoot's tool switches. Those switches limit clients and guests and will be enforced when they can mark.
- 2026-12-11: Asset list: filters `minStars`, `label`, `flag`, `liked`, `hasComments`, sorts `stars` and `likes`, a `review` summary per asset and `counts` for the filter panel (first page only). Today they read the team state and `hasComments` is always empty because comments do not exist yet. When guests and clients can mark, the summary becomes "photographer's rating, else the clients' average" as the spec says.
- 2026-12-11: The spec lists the flag value `yes` in quotes. An unquoted `yes` is the boolean true in YAML 1.1 parsers (SnakeYAML), which the contract tests use.
- 2026-12-11: Server tests: 359, all green on SQLite, MariaDB and PostgreSQL. ktlint and detekt clean. detekt limits were raised a little where code reads binary formats or runs background workers (`config/detekt.yml`). Measured app RSS about 155 MB without database load. `/metrics` is in the spec but not implemented.

- 2026-12-12: Step 4 built. Share links and guest sessions. A staff member creates links per shoot (`/shoots/{id}/shares`, `/shares/{id}`) with a role (`client` or `collaborator`), tool switches, an optional password (argon2id) and an optional expiry. The link URL is `<public url>/s/<token>`. The token is 32 random bytes, URL-safe, and is stored as is so the owner can copy the link again (unlike API keys and sessions, which are hashed). Revoking is a soft delete and can be undone with `PATCH {revoked:false}`.
- 2026-12-12: A guest joins with `POST /share/{token}/session` (display name, password if the link has one) and sends the returned token as `X-Share-Session`. Sessions last 30 days and never outlive the link. Session tokens are stored hashed. Revoking or expiring the link, or archiving the shoot, stops existing sessions at once. Wrong passwords are throttled per link (5 per 15 minutes) and every request on `/share/*` is limited per address (120 per 15 minutes), both in memory.
- 2026-12-12: What a guest may do: read the gallery of the link's shoot (ready assets only), see renditions, mark (stars, label, flag, like) and download originals, each only if both the link and the shoot allow the tool (`link.limitedBy(shoot)`, checked on every request, so switching a tool off on the shoot works immediately). A guest cannot use any staff endpoint, pull or push reviews, or see other shoots. Staff routes ignore `X-Share-Session`. A bearer key beats it.
- 2026-12-12: Guest marks are stored per session under the session id, separate from the team state that editors sync with. The asset list, filters, sorts and counts use the caller's own marks (team state for staff). The "photographer's rating, else clients' average" summary from the spec, and showing client picks to the photographer, are not built yet.
- 2026-12-12: Not built yet: `POST /share/{token}/claim` and optional guest accounts (`guestsMayRegister` is always false), client memberships (a client-role user still gets 403 on `/shoots`), comments (the `comments` tool exists but there are no endpoints), branding in `GET /share/{token}` (theme is always `dark`, no studio name or logo), `watermark` and `notifyOnActivity` are stored but have no effect. 410 is used for revoked, expired and archived links, as the spec says.
- 2026-12-12: Server tests: 404, all green. ktlint and detekt clean. detekt `LongMethod` limit is 80 lines.

- 2026-12-12: Step 5 built. Comments (`/assets/{id}/comments`, `/comments/{id}`) and region annotations (`/assets/{id}/annotations`, plus a new `DELETE /annotations/{id}`, which the spec lacked). Staff and guests use the same endpoints (`X-Share-Session` for guests). Guests need the `comments` or `annotations` tool on both the link and the shoot. Everyone with access to an asset sees all its comments and annotations, including other guests'.
- 2026-12-12: Who may do what: only the author edits the text of a comment. The author or any team member marks it resolved. The author or any team member deletes a comment or an annotation. Authors are stored as a snapshot (kind, id, name, whether they came in on a client link), so a comment keeps its name if the person is later renamed or the session ends. Guests can only change their own words while their session lives.
- 2026-12-12: Checks: a timecode is allowed only on a clip and must lie within its length. A shape needs 1 point (pin), 2 (rect, ellipse, arrow) or 2 to 2000 (freehand), all inside the image (0 to 1), and an optional `#rrggbb` colour. Limits: 4000 characters per comment, 1000 per note, 500 comments and 200 annotations per asset (409 beyond that), and 30 comments or annotations per 10 minutes per guest (429, in memory). Comment text is never written to the audit log.
- 2026-12-12: The asset list now fills `review.comments`, `hasComments` and `counts.withComments`. A guest whose link has the comments tool off sees 0. Comments are ordered by time. Two comments in the same millisecond have no fixed order.
- 2026-12-12: Not built yet: revisions (`revision` accepts only the current one, 1 for now), edits of an annotation, replies, mentions, notifications for new comments, live updates.
- 2026-12-12: Server tests: 451, all green. ktlint and detekt clean. The limiter wiring moved into one `Limiters` class in `Main.kt`.

- 2026-12-12: Step 6 built. Revisions (`/assets/{id}/revisions`, `/revisions/{n}/approve`, `/changelog`). Every file of an asset is a revision. Revision 1 is the original and is never touched. A new revision is a new file with a label, a note and its own original, renditions and processing job. The asset keeps its identity (id, file name, review marks) and shows the newest revision that is finished. A revision that is still uploading, processing or failed never replaces the current file. Migration V6 gives existing assets their revision 1.
- 2026-12-12: Making a revision: `POST /assets/{id}/revisions` returns the revision (state `uploading`) and an upload. The parts and `complete` work as for any file. The file must be the same kind as the asset. The asset must be ready. At most 50 revisions per asset. A refused file removes its revision, so the number is free again. A failed revision stays visible (state `failed`, its file can still be downloaded).
- 2026-12-12: `resolvesCommentIds` on a new revision marks those comments resolved once the revision is ready, not when it is created. The comment then shows `resolvedInRevision`. Resolving or reopening by hand clears it.
- 2026-12-12: Status of a revision, as on screen 13: `approved`, else `changes-requested` while a comment by a client on that revision is open, else `awaiting-approval`. Comments by the team do not request changes. `commentCount` and `openCommentCount` are included for the history list. Approval is for team members only and is per revision.
- 2026-12-12: What guests see: only revisions that are ready and have `visibleToClient`. The asset appears to them as it was in the newest such revision (size, dimensions, current revision). Comments and annotations on a hidden revision are invisible to guests, and guests cannot attach anything to one. Renditions and downloads take `?revision=`. Without it, staff get the newest finished revision and guests the newest one shown to them.
- 2026-12-12: The changelog is built from the revisions (original uploaded, revision added, revision approved), newest first. Each entry has a message key `code` and an English `summary`.
- 2026-12-12: Open question (reference and spec differ): screen 13 has a switch "Let client see earlier versions" next to "Notify client", but the spec has `visibleToClient` per revision and no way to change it afterwards. I built the spec. If the switch should hide or show earlier versions later, we need a `PATCH` for revisions or a setting on the shoot or link. Notifications (`notifyClient`) are stored and not sent yet.
- 2026-12-12: Known gap: the comment count in the asset list for guests also counts comments on revisions hidden from them.
- 2026-12-12: Server tests: 501, all green on SQLite, MariaDB and PostgreSQL. ktlint and detekt clean. `Main.kt` now groups all repositories in one `Repos` class.

- 2026-12-12: Decided with the user: notifications are shown in the page (the activity feed with unread marks). Email notifications can be added later. Clients may approve revisions too.
- 2026-12-12: Step 7 built. Activity feed and in-page notifications (screen 11). `GET /activity` lists what happened in the whole organization, newest first, with `actor=me|team|clients`. `GET /shoots/{id}/activity` does the same for one shoot. `POST /activity/read` is "Mark all as read". The feed is read from the audit log (V7 adds who did it, whether they are team or client, and the asset). Only the news worth showing is listed: visits, uploads, downloads, marks, comments, annotations, revisions, approvals and share links.
- 2026-12-12: Entries of one kind by one person in a row, within 10 minutes of each other, are one line with a `count` ("Leia O. tagged 3 photos green", "Rey P. uploaded 124 files"). Marks are grouped by what they changed (label and colour, stars, flag, like). Each entry carries a message key `activity.<type>` and parameters in `data` for translation.
- 2026-12-12: Unread: one reading position per person, not one flag per entry. An entry is unread if it is newer than the position and was not made by the reader. A new account starts at its creation time, so it does not begin with the whole history unread. The badge number (`unread`) counts lines, not single events.
- 2026-12-12: Clients get notifications on the same endpoints, for their shoot. For now the only news for clients is a new revision that the photographer chose to announce (`notifyClient` on, and shown to clients). Their reading position starts when they joined. Comments by the team, approvals and other news for clients are not built yet.
- 2026-12-12: Clients approve with `POST /assets/{id}/revisions/{n}/approve`, on revisions shown to them, if the new tool `approvals` is on for the link and the shoot (default on, switchable like the other tools). The approval shows the client's name in the revision, the changelog and the team's feed. There is no way to take an approval back yet. This may be worth adding, because a client can click by mistake.
- 2026-12-12: Still open: screen 13 shows a switch "Let client see earlier versions" that the spec does not have. Needs an answer before the web UI for that screen.
- 2026-12-12: Server tests: 535, all green on SQLite, MariaDB and PostgreSQL. ktlint and detekt clean.

- 2026-12-12: Decided with the user: clients can see and select earlier versions. That is how it works now: a client sees every revision that is ready and not hidden, can open any of them (`?revision=` on renditions and downloads) and comment on it. The photographer can still keep a draft from clients with `visibleToClient: false` when creating a revision. No extra switch for hiding earlier versions is built. This closes the question about screen 13.
- 2026-12-12: Step 8 built. Taking an approval back: `DELETE /assets/{id}/revisions/{n}/approve`. The team may withdraw any approval. A client only their own, while they may approve (the approver's id is stored). Repeating it changes nothing. It shows in the team's feed as `revision.approval_withdrawn`. The changelog lists only approvals that stand.
- 2026-12-12: Live updates with Server-Sent Events, `GET /shoots/{id}/events`. Team members get all events of the shoot and `asset.processed`. Clients get the same news as in their feed. Access is checked before the stream starts. The audit log publishes to an in-process bus, so every recorded action is available live (one process only; a shared bus such as Redis can replace it behind the `LiveEvents` port). A reconnecting browser sends `Last-Event-ID` and gets up to 200 missed events first. A sign of life (`: ping`) comes every 20 seconds (10 seconds since the viewers list, so a reader who left is noticed within about 20 seconds). A slow reader loses its oldest queued events (queue of 256).
- 2026-12-12: Server tests: 558, all green on SQLite, MariaDB and PostgreSQL. ktlint and detekt clean.

- 2026-12-12: Step 9 built. Client picks for the photographer. The team now sees what the clients chose: the asset list (summary, filters, sorts, filter panel counts), the pull for editors (`GET /shoots/{id}/reviews`) and the new `GET /assets/{id}/picks` all use one combined state per asset. Rule, as the spec says: the team's rating wins, and where the team gave none, the average of the clients' ratings (rounded half up for filters and for the pull, one decimal in the summary). The same for label and flag: the team's, else the most common among the clients (a tie goes to the first value of the enum). `likes` counts everybody who liked it. A client sees only their own marks.
- 2026-12-12: The combined state is kept in the table `review_summary` and updated in the same request as every mark (V9), so lists and filters are plain joins. The server fills it for marks written before the table existed when it starts. One lock inside the process keeps two updates of an asset in order, which is enough while only one process writes.
- 2026-12-12: For editors: the pull shows the combined state with the team's `version`. An asset comes back in the pull when a client marks it. Pushing (`reviews:apply`) still writes the team's own marks only and checks the team's version, so an editor can take over a client's pick with `baseVersion` 0. After that the pick is the team's.
- 2026-12-12: Known limits: every share-link session is one person for picks, so someone who joins twice counts twice (guest accounts and `claim` will fix this). Guests on a collaborator link count as clients here too. A client who is shown a team-only revision does not change any of this.
- 2026-12-12: Server tests: 581, all green on SQLite, MariaDB and PostgreSQL. ktlint and detekt clean.

- 2026-12-12: Step 10 built. The CLI, in `cli/`, MIT. It is written in Go: one static binary, no Java or Node needed on a photographer's machine, standard library only. Commands: `login`, `logout`, `shoots`, `pull`, `push`, `revise`, `conflicts`, `version`. A shoot is typed as its slug (`summer-campaign`), its name or its id. Exit code 3 means "done, but there are conflicts". The key is kept in `~/.config/shootbox/config.json` (mode 600) or comes from `SHOOTBOX_SERVER` and `SHOOTBOX_API_KEY`.
- 2026-12-12: `pull --into FOLDER` writes the combined rating and color label (see step 9) into the Darktable sidecar `<file>.xmp`. Only `xmp:Rating`, `xmp:Label` and `darktable:colorlabels` are touched, the rest of the sidecar (edit history included) stays byte for byte. Hearts and Yes/Maybe/No stay in ShootBox, as screen 15 says, and serve as filters (`--flag yes`, `--min-stars`, `--label`). Label numbers follow Darktable (red 0 to purple 4). `--match stem` maps a proof `IMG_0406.jpg` on the server to `IMG_0406.CR2` here.
- 2026-12-12: Merging is three-way, per rating and per label: what the file says now, what both sides agreed on at the last pull or push (kept in `FOLDER/.shootbox/<shoot id>.json`), and what the server says now. Changed on one side only: that side wins. Changed on both: a conflict, the file is not touched, `--prefer remote|local` settles it. Things that could not be written (file not in the folder yet, name fits several files, conflict) are kept and tried again by the next pull, so `--since last` never loses them. `push` sends what was changed in the sidecars, with the team's version as `baseVersion`, so the server's conflict check does the rest.
- 2026-12-12: Limits: the server cannot tell "nobody rated" from "rating cleared", so a pull never clears a rating or label that is set in the file. A rejected file (Darktable -1) is a local change that cannot be pushed, and a file with several color labels is skipped, because ShootBox has one. `revise` uploads parts again on a failure but does not resume a stopped upload. The Darktable label mapping and the sync rules of screen 15 (`/integrations/darktable/mapping`, interval, conflict default) are in the spec but not on the server yet, so the CLI uses the same names and its own flags. Windows and macOS are not tested yet (the code is portable).
- 2026-12-12: Tests: 86 Go tests (with the race detector, on Go 1.22 and 1.27) and `cli/e2e/run.sh`, which starts the real server and runs 32 checks through the CLI: login, pull, edit, push, conflicts both ways, a ratings file, a revision and a wrong key. CI has two new jobs, `cli` and `cli-e2e`.

- 2026-12-12: For the dashboard (screen 03) the server got what the cards need. `Shoot.stats` is now real: `likes` (all likes of the team and the clients), `selected` (files marked yes), `comments`, `downloads` (single-file downloads from the audit log) and `uploadProgress` (ready files divided by the files that are ready or on their way, only while some are on their way). `GET /shoots` has `counts` on its first page (`all`, `collaboration`, `presentation`, `needsReview`, archived shoots left out) and the filter `needsReview`. I defined "needs review" as: the shoot has a comment by a client that nobody has resolved. Screen 03 does not say what it means, so please confirm or change it.
- 2026-12-12: Pictures in pages use `GET /assets/{id}/renditions/{kind}` (`?revision=` optional): a stable address that redirects to a fresh signed link (the redirect may be cached for five minutes). Without it a gallery of 250 files would need 250 calls to list renditions, and the signed links would expire in an open page. It follows the same rules as the other rendition calls (clients only get revisions shown to them).

- 2026-12-12: The storage meter of the sidebar (shown on every screen) has `GET /org/storage`: `usedBytes` (all originals of every revision plus all renditions of the organization) and `quotaBytes` (from `SHOOTBOX_STORAGE_QUOTA_GB`, left out when there is no limit).

- 2026-12-12: A shoot's cover is set by the server: the first file that is ready becomes the cover, and when the cover is deleted the oldest file that is ready replaces it (V10 gives existing shoots one). Setting `coverAssetId` by hand still works.

- 2026-12-12: Web stack. Next.js 16 (App Router, server components, standalone output), React 19, pnpm. TypeScript is pinned to ~5.9 and ESLint to ^9 because `eslint-config-next` and `openapi-typescript` do not yet accept TypeScript 6 or ESLint 10. API types are generated from `api/openapi.yaml` (`pnpm api:types`); CI fails when they are out of date.
- 2026-12-12: The browser talks only to the web app. `/v1/*` is passed on to the server (`SHOOTBOX_API_URL`, default `http://localhost:8080`) with a header allowlist, so the session cookie stays on one origin and no CORS is needed. Writes from another origin are refused in the proxy too. Server pages call the API directly and forward the cookie; a 401 sends the visitor to `/login`.
- 2026-12-12: UI strings live in `web/src/i18n/en.ts` as message keys with `.one`/`.other` plurals. Only English for now. Design tokens are CSS variables in `globals.css`; `data-theme` on `<html>` selects the theme, only dark exists.
- 2026-12-12: Dashboard (screen 03). Filters, search and page size live in the address (`?filter=&q=&limit=`), so the page works without client JavaScript; "Show more" doubles the page up to 200. `Shoot.stats.passwordProtected` was added for the "Password protected" line (a link with a password that works now). A presentation with such a link shows that line instead of numbers; a shoot with files on their way shows the upload progress and no badge. `/design/dashboard` renders the reference data for layout checks and exists only with `SHOOTBOX_DESIGN_FIXTURES=1`.

- 2026-12-12: "Needs review" stays as built: a shoot needs review while a client comment is not resolved (confirmed).
- 2026-12-12: The green dot on a dashboard card is `Shoot.stats.live`: somebody has the shoot's live updates open, or a team member or client did something there in the last 5 minutes (anything in the activity feed; the server's own work does not count). Open streams are counted by the live event bus of the process; with several instances that bus must be shared.

- 2026-12-12: Gallery editor (screen 05) at `/shoots/{id}`. Filter and order are in the address (`?f=stars|labels|label-green|flag-yes|liked|comments|video&sort=name|date|likes`). The first 100 files come with the page, "Show more" loads the next pages in the browser by cursor. One file is selected; arrow keys, Home and End move the selection and only the selected tile is in the tab order. "Show file names" and "Show ratings" are kept in the browser (localStorage). The page listens to the shoot's live events and reloads its data at most about once a second, so marks, the live activity card and the viewers follow what clients do. The live activity card shows the two newest client entries. Sync / export, Share and Download all are shown but marked "not available yet" until their screens exist.
- 2026-12-12: The server gained what the screen needs: `GET /shoots/{id}/viewers` (people with the live stream open, without the caller; kept in the process like the event bus), the live-only `presence.changed` event for team streams, and `hasLabel` on the asset list for the "Color labels" row. Netty only notices a reader who left when a write fails, which is the second ping after the close, so the ping comes every 10 seconds instead of 20 and a viewer who left disappears within about 20 seconds.

- 2026-12-12: The approved screens win over the written rules. Marks on photos at rest (label dot, likes and comments chips, clip length) stay as screen 05 shows them; the "no overlays at rest" rule in AGENTS.md and section 5 was wrong and is corrected. Every screen follows its own reference, the client gallery included.

- 2026-12-12: Client gallery (screen 07) at `/s/{token}`, the address the server already puts in share links. Without a session the client gives their name (and the password, if the link has one), laid out as screen 12. The session token is kept in an HttpOnly cookie `sb_guest` (SameSite=Lax, Secure on HTTPS), set by the web app, so scripts never see it and pictures load with it. Pages of the link talk to the server through a second proxy, `/g/v1`, which sends only the guest session and drops every other cookie: a photographer signed in in the same browser is a plain guest there, and their own pages under `/v1` stay theirs. One browser holds one guest session; opening another link asks for the name again.
- 2026-12-12: On the client grid the label is a 4px frame around the photo and a liked photo shows its heart; stars, labels and the heart appear on hover or focus. With a photo focused, 0 to 5 set the stars, H the heart and R, Y, G, B, P the labels; arrow keys move between photos. Marks are saved at once and taken back with a message if the server refuses. "N selected" counts the files the client marked in any way (`counts.marked`). Send selection (`POST /shoots/{id}/selection:send`) tells the photographer through the activity feed and live (`selection.sent`, "Leia O. sent a selection of 12 files."); marks stay open to change. The header shows the organization name as the studio (`studioName`).

- 2026-12-12: Clients get all five color labels, in Darktable's order (red, yellow, green, blue, purple), as in the label mapping of screen 15. Screen 07 was changed to match: its label tray now has five dots and is 142 wide. `references/07-client-gallery.png` and the figcraft file were updated.

- 2026-12-12: Lightbox (screens 08 and 14) at `/shoots/{id}/a/{assetId}` for the photographer and `/s/{token}/a/{assetId}` for clients, with the gallery's filter and order carried in the address. It opens with a double click or Enter in the editor grid and with a click or Enter on a client photo. Left and right go through the files, Escape closes, 0–5, H and R/Y/G/B/P mark. The photographer edits the team's marks and sees everybody's likes; a client edits their own. Comments are sent with Send or Enter. The pen draws freehand strokes in red, yellow or white, saved as annotations at once; Undo removes this visit's last stroke. Neighbours and the "6 / 248" position are found by reading the filtered list from the start (up to 25 pages of 200). Screen 08 now shows the color labels in Darktable order too.
- 2026-12-12: The light-gray proofing theme is the lightbox of screen 14: neutral gray canvas whose brightness is kept in the browser, the ICC profile of the file, no pen. Which theme a gallery uses is set on the Appearance screen (16), which is not built yet, so real pages use dark for now; `/design/proofing` shows the theme.

- 2026-12-12: Version history (screen 13) at `/shoots/{id}/a/{assetId}/versions`, reached from the photographer's lightbox ("Versions" next to Download, which the screens do not show). The original is compared with the chosen version (the newest at first) with a slider, side by side or alone; a click on a version card chooses it. The history lists, newest first, each version with its note, the comments it answers and the client's requests on it (team replies stay in the lightbox). Status pills: the newest version is approved, awaiting approval or has changes requested; an earlier one shows "Resolved in Vn", but a request answered by a newest version that is not approved yet still shows as "Changes requested". A new version is dropped or chosen, then uploaded in parts with the note; it answers the open client comments on the newest version. Version labels (such as "Retouched") are not asked for, as the screen has no field for them; such versions are named "V4".

- 2026-12-12: "Let client see earlier versions" (screen 13) is a setting of each file, `earlierVersionsVisible` (migration V11, default on), changed with `PATCH /assets/{id}`. Off: clients see only the newest version shown to them, with the comments and drawings on it; renditions of earlier versions answer 404 for them. Their own comments on earlier versions are kept but out of their sight. This narrows the 2026-12-11 decision, which had no switch.

- 2026-12-12: Activity feed (screen 11) at `/activity`, linked from the sidebar, which shows the unread count. Filters Everyone, Me, My team and Clients are in the address (`?actor=`). Each entry has a dot coloured by kind (marks and approvals green, comments red, visits and links yellow, downloads blue, uploads and the rest purple), a sentence such as "Leia O. tagged 3 photos green in Summer campaign", and a second line with the time and the shoot (when the sentence does not name it), "Team" for the team's work, or how the shoot is shared. Team members are written "Rey P. (team)". Unread entries have a red dot; "Mark all as read" clears them. An entry leads to its file or shoot. Not as on the screen: the comment text is not quoted (comment texts are kept out of the audit log), "for the first time" and "(ZIP)" are not known, a visitor's place is not recorded, and the sidebar keeps its storage meter, which screen 11 leaves out.

- 2026-12-12: Integrations (screen 15) at `/settings/integrations`, reached from "Settings" in the sidebar. API keys are real: the list shows name, scopes and when each was last used, "+ New key" makes one (name and scopes read, write, labels) and shows the secret once with a Copy button, and each key can be revoked. The command line card shows the sample commands with the address this server is reached at. The Darktable label mapping and the sync rules are read-only for now: the five labels map to the Darktable colors of the same name (which is what the CLI does), and the sync rules show the CLI's behavior (conflicts are asked about, exit code 3, and `--prefer` settles them). There is no setting behind them yet, nor `/integrations/darktable/mapping` on the server; they become editable with the Darktable plugin. The tabs CLI, Webhooks, Darktable and LightCraft are shown, marked "Not available yet". Settings has no page of its own yet, so it leads here.

- 2026-12-12: New shoot and upload (screen 04) at `/shoots/new`, reached by "+ New shoot" on the dashboard. Name, client, mode and an optional password for the client link (not on the screen as a field: the switch shows one when it is on, at least 6 characters). Files can be chosen or dropped, folders included (hidden files left out), before or after the shoot is made. "Create shoot" makes the shoot, makes the password link if asked, then sends the files three at a time in parts of the size the server names; a part that fails because of the connection or the server is tried again up to four times, so a dropped connection costs one part. When everything is up the gallery opens; if a file failed, the page stays and says why for each file. Closing the page during an upload asks first. A file that fails is not resumed after a reload (the upload stays open on the server). The page shows only four files at a time; the count is in the heading.
- 2026-12-12: The first share link of a shoot that is a draft moves it to `collaborating` or `presenting`, by its mode. Until now nothing left `draft`, so every card on the dashboard said "Draft, not shared yet".

- 2026-12-12: Share gallery (screen 06) is a dialog opened by "Share" in the gallery. It works on the newest client link that has not been revoked or run out; a gallery without one offers "Make a link" (making the first link also takes a draft shoot out of draft). Shown: the link (on this site's address, `/s/{token}`, whatever address the server names), Copy link, mode (changes the shoot), the six client tools, password (set with Enter or when leaving the field, at least 6 characters, removable) and end date (a day, valid to its end, removable). Tool switches move at once and go back if the server says no. A tool is on for clients when the link and the shoot both allow it; switching one on also turns it on for the shoot when the shoot had it off. "Stars and hearts" stands for both. Watermark, Your branding and Email me on activity are shown switched as stored but cannot be changed yet: watermarked pictures, branding on the link page (screen 16) and email do not exist. Tools of a link are read when a client's session starts, so people already inside keep what they had.
- 2026-12-12: Screen 17 (share with people: invite by email, people with access, Collaborator and Client roles) is not built. It needs accounts for clients and collaborators, invitations and email, none of which exist (the server has link sessions only, and `/shoots/{id}/members` is only in the spec). It waits for guest accounts and `claim` (next steps 1) and the mail adapter.

## 9. Next steps

1. Guest accounts and `claim` (one person, one set of picks across visits), branding in the public link info.
2. The web UI against the reference screens (Next.js). Done: sign in, app frame, dashboard, gallery editor, client gallery, lightbox, version history, activity, integrations, new shoot and upload, share gallery. Next: video review (18), presentation (09), appearance and themes (16), and the mobile views (12).
3. Darktable label mapping and sync rules on the server (`/integrations/darktable/mapping`), the Darktable Lua plugin later.
4. Delivery ZIP from approved revisions, email notifications (`notifyOnActivity`, `notifyClient`) and a digest, more news for clients (team replies, approvals), webhooks, branding and themes, privacy export and erase, 2FA, `/metrics`, watermarked renditions, S3 adapter, Docker Compose in `deploy/` (the image needs libvips-tools and ffmpeg).
