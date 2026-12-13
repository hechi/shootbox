# Configuration

The server is set with environment variables. With Docker Compose you put them in `deploy/.env` (copy `deploy/.env.example`, which lists every setting with comments) and the compose file passes on the ones that are set. Never commit the real `.env`.

Without Docker, set them in the shell that starts `build/install/shootbox-server/bin/shootbox-server`.

## Server

| Variable | Default | Meaning |
|---|---|---|
| `SHOOTBOX_PORT` | `8080` | HTTP port |
| `SHOOTBOX_DATA_DIR` | `data` | Local files and the SQLite database |
| `SHOOTBOX_DB_URL` | SQLite in the data dir | `jdbc:mariadb://...` or `jdbc:postgresql://...` for the other databases |
| `SHOOTBOX_DB_USER`, `SHOOTBOX_DB_PASSWORD` | none | Credentials for MariaDB or PostgreSQL |
| `SHOOTBOX_ADMIN_EMAIL`, `SHOOTBOX_ADMIN_PASSWORD` | none | Creates the first owner when the instance has no users. Password: 12 characters or more. Used once |
| `SHOOTBOX_ADMIN_NAME`, `SHOOTBOX_ORG_NAME` | `Owner`, `My Studio` | Names for that first account |
| `SHOOTBOX_COOKIE_SECURE` | `true` | Send the session cookie over HTTPS only. Set `false` for plain HTTP on a trusted network |
| `SHOOTBOX_TRUST_PROXY` | `false` | Use `X-Forwarded-For` for the client address. Only behind your own reverse proxy |
| `SHOOTBOX_PUBLIC_URL` | taken from the request | The address clients use, for example `https://pics.example.com`. Put into signed media links. Set it behind a reverse proxy |
| `SHOOTBOX_SIGNING_KEY` | generated in `<data>/signing.key` | Key (32 bytes or more) that signs media and download links. Set it to keep links valid after you move the data |
| `SHOOTBOX_SMTP_HOST`, `SHOOTBOX_SMTP_FROM` | no mail | A mail server for invitations, and the sender (`ShootBox <box@example.org>`). Without a host, an invitation gives the link to pass on by hand |
| `SHOOTBOX_SMTP_PORT`, `SHOOTBOX_SMTP_SECURITY` | `587`, `starttls` | `starttls` (587), `ssl` (465) or `none` (a server on the same machine) |
| `SHOOTBOX_SMTP_USER`, `SHOOTBOX_SMTP_PASSWORD` | none | Sign-in to the mail server |
| `SHOOTBOX_STORAGE_QUOTA_GB` | no limit | The most an organization may store, in gigabytes. Shown as a bar next to the used storage |

Email is used for invitations only.

The server needs `vipsthumbnail` and `vipsheader` (libvips-tools), `ffmpeg` and `ffprobe` on the `PATH` for thumbnails, previews and video. The Docker image has them. On Debian: `apt install libvips-tools ffmpeg`.

## Web app

| Variable | Default | Meaning |
|---|---|---|
| `SHOOTBOX_API_URL` | `http://localhost:8080` | Where the server runs, seen from the web app |
| `SHOOTBOX_DESIGN_FIXTURES` | unset | For development only: `1` turns on `/design/...` pages with sample data. Never set it on a server |

## Compose only

| Variable | Meaning |
|---|---|
| `SHOOTBOX_IMAGE_PREFIX`, `SHOOTBOX_VERSION` | Where the images are, and which version |
| `SHOOTBOX_HTTP_PORT` | The port on 127.0.0.1 (default 3000) |
| `SHOOTBOX_DOMAIN`, `TRAEFIK_*` | For `docker-compose.traefik.yml` |
| `SHOOTBOX_DB_PASSWORD` | For the PostgreSQL and MariaDB files |

## In the app

Looks and people are set in the web app, not in variables: Settings, Appearance (themes, accent color and studio name that clients see), Team (invitations and roles) and Integrations (API keys). A person's own look is under Profile and is separate from the look clients see.
