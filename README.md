# ShootBox

Self-hosted, open-source proofing and delivery for photographers. Clients review, rate and comment on images and clips. Ratings, color labels and picks sync back to Darktable through a public API and CLI.

Status: early development. See `PROJECT.md` for scope and decisions, `AGENTS.md` for contributor and agent rules.

## Layout

| Path | Contents | License |
|---|---|---|
| `server/` | Kotlin/Ktor service | AGPL-3.0 |
| `web/` | Next.js frontend. See `web/README.md` | AGPL-3.0 |
| `cli/` | Command line client (Go). See `cli/README.md` | MIT |
| `sdk/` | Generated API clients | MIT |
| `plugins/` | Darktable (Lua) and LightCraft plugins | MIT |
| `api/` | `openapi.yaml`, the API source of truth | AGPL-3.0 |
| `deploy/` | Docker Compose and Dockerfiles | AGPL-3.0 |
| `references/` | Design exports and the figcraft file | n/a |

Licenses: the root `LICENSE` (AGPL-3.0) covers everything except the directories with their own `LICENSE` (MIT).

## Running with Docker

```
cd deploy
docker compose -f docker-compose.dev.yml up --build     # from this checkout, then open http://localhost:3000
```

For a server of your own use `deploy/docker-compose.yml` (published images, SQLite) with `docker-compose.traefik.yml` for a Traefik you run yourself, and `docker-compose.postgres.yml` or `docker-compose.mariadb.yml` for another database. Install, upgrade, backup, memory numbers and the proxy settings are in [`docs/deploy.md`](docs/deploy.md).

## Running the server without Docker

```
cd server && ./gradlew installDist
SHOOTBOX_ADMIN_EMAIL=you@example.com SHOOTBOX_ADMIN_PASSWORD='a long passphrase' \
SHOOTBOX_COOKIE_SECURE=false build/install/shootbox-server/bin/shootbox-server
```

| Variable | Default | Meaning |
|---|---|---|
| `SHOOTBOX_PORT` | `8080` | HTTP port |
| `SHOOTBOX_DATA_DIR` | `data` | Local files and the SQLite database |
| `SHOOTBOX_DB_URL` | SQLite in the data dir | `jdbc:mariadb://...` or `jdbc:postgresql://...` for the other databases |
| `SHOOTBOX_DB_USER`, `SHOOTBOX_DB_PASSWORD` | none | Credentials for MariaDB or PostgreSQL |
| `SHOOTBOX_ADMIN_EMAIL`, `SHOOTBOX_ADMIN_PASSWORD` | none | Creates the first owner when the instance has no users. Password: 12 characters or more |
| `SHOOTBOX_ADMIN_NAME`, `SHOOTBOX_ORG_NAME` | `Owner`, `My Studio` | Names for that first account |
| `SHOOTBOX_COOKIE_SECURE` | `true` | Send the session cookie over HTTPS only. Set `false` for plain HTTP |
| `SHOOTBOX_TRUST_PROXY` | `false` | Use `X-Forwarded-For` for the client address. Only behind your own reverse proxy |
| `SHOOTBOX_PUBLIC_URL` | taken from the request | The address clients use, for example `https://pics.example.com`. Put into signed media links. Set it behind a reverse proxy |
| `SHOOTBOX_SIGNING_KEY` | generated in `<data>/signing.key` | Key (32 bytes or more) that signs media and download links. Set it to keep links valid across instances |
| `SHOOTBOX_SMTP_HOST`, `SHOOTBOX_SMTP_FROM` | no mail | A mail server for invitations, and the sender (`ShootBox <box@example.org>`). Without a host, an invitation gives the link to pass on by hand |
| `SHOOTBOX_SMTP_PORT`, `SHOOTBOX_SMTP_SECURITY` | `587`, `starttls` | `starttls` (587), `ssl` (465) or `none` (a server on the same machine) |
| `SHOOTBOX_SMTP_USER`, `SHOOTBOX_SMTP_PASSWORD` | none | Sign-in to the mail server |
| `SHOOTBOX_STORAGE_QUOTA_GB` | no limit | The most an organization may store, in gigabytes. Shown as a bar next to the used storage |

The server needs `vipsthumbnail`/`vipsheader` (libvips-tools), `ffmpeg` and `ffprobe` on the PATH to make thumbnails, previews and video transcodes. On Debian: `apt install libvips-tools ffmpeg`.
