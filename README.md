# ShootBox

[![CI](https://github.com/hechi/shootbox/actions/workflows/ci.yml/badge.svg)](https://github.com/hechi/shootbox/actions/workflows/ci.yml)
[![License: AGPL v3](https://img.shields.io/badge/license-AGPL--3.0-blue.svg)](LICENSE)
![Status: early development](https://img.shields.io/badge/status-early%20development-orange)
[![Last commit](https://img.shields.io/github/last-commit/hechi/shootbox)](https://github.com/hechi/shootbox/commits)

Self-hosted proofing and delivery for photographers. Send a client a link. They rate, label and comment on your photos and clips, and send you their selection. You run it on your own server.

> **Please read first.** This project was built with the help of AI. I am a single developer, and I review the code and try to keep it as secure as I can. I give **no guarantee** of any kind. Do not run it on the open internet without reviewing it yourself.

## Quick start

You need Docker with Compose.

```sh
git clone https://github.com/hechi/shootbox.git
cd shootbox/deploy
docker compose -f docker-compose.dev.yml up --build
```

Open <http://localhost:3000> and sign in as `dev@example.com`. The development password is in `deploy/docker-compose.dev.yml`.

This setup is for trying it out on your own computer. It uses a public password and plain HTTP. For a real server, use the published images and your own settings: see [docs/deploy.md](docs/deploy.md).

## What it does

- Galleries of photos and video clips, with ratings, color labels, Yes/Maybe/No flags, likes and comments
- Share links with a password, an end date and a choice of tools per link
- See what each client chose, and open the files a client sent you
- Photo versions, collections, an inbox, an activity feed, a team with roles
- Looks you can change: themes, accent color and your studio name for clients, for the whole studio or for one gallery
- A public REST API and a command line client for Darktable workflows (a Darktable plugin is planned, not built yet)
- SQLite by default, MariaDB or PostgreSQL if you want them. Aims at under 512 MB of RAM

## Basic use

1. Sign in, create a shoot and upload files.
2. Press **Share**, choose the client role, copy the link and send it.
3. Watch the **Inbox** for comments and selections. **Open selection** shows the files that client marked.

Command line: build it with `cd cli && go build -o shootbox .`, then `shootbox login --server https://pics.example.com`. See [cli/README.md](cli/README.md).

## Contributing

Pull requests are welcome. Start with [CONTRIBUTING.md](CONTRIBUTING.md) and please follow the [Code of Conduct](CODE_OF_CONDUCT.md). Found a security problem? Do not open a public issue: see [SECURITY.md](SECURITY.md).

## License

The server and the web app are licensed under [AGPL-3.0-only](LICENSE). The command line client, SDKs and plugins are MIT (see the `LICENSE` file in each folder).

## Documentation

- [Documentation index](docs/README.md): [using ShootBox](docs/usage.md), [install and run](docs/deploy.md), [configuration](docs/configuration.md), [API](docs/api.md), [architecture](docs/architecture.md), [development](docs/development.md)
- [API reference](api/openapi.yaml) (OpenAPI)
- [Command line client](cli/README.md) and [web app development](web/README.md)
- [Project decisions](PROJECT.md)

<details>
<summary><strong>Details: architecture, configuration, tests</strong></summary>

### Architecture

A Kotlin/Ktor server with hexagonal layering (`domain`, `application`, adapters for the database, storage, mail and imaging), a Next.js web app that talks to the server through its own `/v1` route, and a Go command line client. The API is written down first in [`api/openapi.yaml`](api/openapi.yaml), the handlers follow it.

| Path | Contents | License |
|---|---|---|
| `server/` | Kotlin/Ktor service | AGPL-3.0 |
| `web/` | Next.js frontend. See `web/README.md` | AGPL-3.0 |
| `cli/` | Command line client (Go). See `cli/README.md` | MIT |
| `sdk/` | Generated API clients (not built yet) | MIT |
| `plugins/` | Darktable (Lua) and LightCraft plugins (not built yet) | MIT |
| `api/` | `openapi.yaml`, the API source of truth | AGPL-3.0 |
| `deploy/` | Docker Compose files and smoke test | AGPL-3.0 |
| `references/` | Design exports and the figcraft file | CC BY 4.0, see `references/README.md` |

The root `LICENSE` (AGPL-3.0) covers everything except the directories with their own `LICENSE` (MIT) and `references/` (CC BY 4.0). `sdk/` and `plugins/` are empty placeholders for now: there are no generated SDKs and no Darktable plugin yet. Use the command line client for Darktable.

### Running on a server

Use `deploy/docker-compose.yml` (published images, SQLite) with `docker-compose.traefik.yml` for a Traefik you run yourself, and `docker-compose.postgres.yml` or `docker-compose.mariadb.yml` for another database. Copy `deploy/.env.example` to `deploy/.env` and edit it. Never commit the real `.env`. Install, upgrade, backup, memory numbers and proxy settings are in [docs/deploy.md](docs/deploy.md).

### Running the server without Docker

```sh
cd server && ./gradlew installDist
SHOOTBOX_ADMIN_EMAIL=you@example.com SHOOTBOX_ADMIN_PASSWORD='<a passphrase of 12 or more characters>' \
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

### Tests and CI

```sh
cd api    && npm ci && npm test
cd server && ./gradlew ktlintCheck detekt test     # needs Docker for the MariaDB and PostgreSQL tests
cd web    && pnpm install && pnpm lint && pnpm typecheck && pnpm format:check && pnpm test && pnpm build
cd web    && pnpm e2e                              # build the server (installDist) and the web app first
cd cli    && go vet ./... && go test -race ./...
```

CI runs all of this, a secrets scan (gitleaks), an end-to-end test of the command line client and of the web app against a real server, and a Docker smoke test.

### For contributors and AI agents

[PROJECT.md](PROJECT.md) is the decision log. [AGENTS.md](AGENTS.md) holds the rules for AI coding agents working on the code.

</details>
