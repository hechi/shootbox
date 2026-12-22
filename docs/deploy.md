# Running ShootBox with Docker Compose

ShootBox is two containers: `api` (the server, Kotlin on the JVM, with libvips and ffmpeg) and `web` (the web app, Next.js). Browsers talk to `web` only; `web` passes `/v1` on to `api`. You bring the reverse proxy for HTTPS. The files are in `deploy/`.

| File | What it is |
|---|---|
| `docker-compose.yml` | The base: published images, SQLite, one data volume. |
| `docker-compose.traefik.yml` | Labels and network for your own Traefik v3. |
| `docker-compose.postgres.yml`, `docker-compose.mariadb.yml` | Add a database service and point the server at it. |
| `docker-compose.dev.yml` | Builds both images from this checkout, with a ready account and plain HTTP. Standalone. |
| `.env.example` | Every setting, with comments. Copy it to `.env`. |
| `smoke.sh` | Checks a running instance: sign-in, upload, renditions, signed links, ZIP, restart. |

Needs Docker with Compose v2.24 or newer (the Traefik file uses `!reset`). The images are for linux/amd64.

## Try it from this checkout

```
cd deploy
docker compose -f docker-compose.dev.yml up --build
```

Open http://localhost:3000 and sign in as `dev@example.com`. The development password is set in `docker-compose.dev.yml` (it is public, so use this file on your own computer only). The data is in the volume `shootbox-dev-data`; `docker compose -f docker-compose.dev.yml down -v` removes it. This file is not for the internet: the password is public and cookies are not marked secure.

`deploy/smoke.sh http://localhost:3000` runs a check against it. Set `COMPOSE="docker compose -f deploy/docker-compose.dev.yml"` and it also restarts the server and prints the memory use.

## Install from the images

1. `cp .env.example .env` and edit it: `SHOOTBOX_IMAGE_PREFIX` (where the images are), `SHOOTBOX_PUBLIC_URL` or `SHOOTBOX_DOMAIN`, `SHOOTBOX_ADMIN_EMAIL` and `SHOOTBOX_ADMIN_PASSWORD` (12 characters or more).
2. `docker compose up -d`
3. Sign in with the admin account. It is made once, when the instance has no users; changing the variables later does nothing. You may remove `SHOOTBOX_ADMIN_PASSWORD` from `.env` afterwards.

The base file publishes the web app on `127.0.0.1:3000` only. With a proxy on the same host, point it there. With Traefik, use the next section.

## Behind Traefik

Add the Traefik file and set the host name:

```
SHOOTBOX_DOMAIN=pics.example.com
# only when yours are called differently:
TRAEFIK_NETWORK=traefik
TRAEFIK_ENTRYPOINT=websecure
TRAEFIK_CERTRESOLVER=letsencrypt
```

```
docker compose -f docker-compose.yml -f docker-compose.traefik.yml up -d
```

What the file does: it removes the published port, joins `web` to your Traefik network (an existing external network), labels the router `Host(\`$SHOOTBOX_DOMAIN\`)` with TLS and your certificate resolver, and sets `SHOOTBOX_PUBLIC_URL=https://$SHOOTBOX_DOMAIN`, `SHOOTBOX_COOKIE_SECURE=true` and `SHOOTBOX_TRUST_PROXY=true`. The server (`api`) is not on the Traefik network and has no published port; nobody reaches it except through `web`.

Things to check on your Traefik:

- **Client addresses.** The server reads the first address in `X-Forwarded-For` for its rate limits (sign-in, share links). That is right only when Traefik sets the header itself. Keep `forwardedHeaders.insecure` off on the entry point (the default), or a visitor can send an address of their own and get a limit each time.
- **Uploads and downloads.** Files go up in parts and come down as signed links and ZIPs through the same address. If a slow upload of a large part is cut off, raise `respondingTimeouts.readTimeout` on the entry point; the default differs between Traefik versions.
- **Other proxies.** Any proxy works that forwards `Host` and `X-Forwarded-For` and sends everything for the host to `web:3000`. Set `SHOOTBOX_TRUST_PROXY=true` only then.

## Another database

SQLite is the default and the smallest. For MariaDB or PostgreSQL add a file and set `SHOOTBOX_DB_PASSWORD` in `.env`:

```
docker compose -f docker-compose.yml -f docker-compose.postgres.yml up -d
docker compose -f docker-compose.yml -f docker-compose.mariadb.yml up -d
```

Only the database moves; the photos stay in the data volume of the server. There is no move from SQLite to another database: start with an empty one. The files work on top of the dev file as well (`-f docker-compose.dev.yml -f docker-compose.postgres.yml`).

## Settings

Everything is an environment variable of the `api` service, listed with comments in `.env.example` and in the README. The compose file passes on only the ones that are set. Set `SHOOTBOX_SIGNING_KEY` (32 characters or more) if you want signed links to stay valid after you move the data to another host; without it a key is made in the data volume.

## Memory

Measured on the dev stack, with a photo and a clip uploaded and processed (`docker stats`):

| Setup | api | web | database | Total |
|---|---|---|---|---|
| SQLite | 141 to 174 MiB | 52 to 57 MiB | none | about 200 to 230 MiB |
| PostgreSQL | 162 MiB | 49 MiB | 36 MiB | about 250 MiB |
| MariaDB | 159 MiB | 50 MiB | 114 MiB | about 325 MiB |

The server's heap is capped at 256 MB (`JAVA_OPTS` changes it). The compose files set limits of 512 MB for `api`, 192 MB for `web`, 192 MB for PostgreSQL and 256 MB for MariaDB; they are ceilings for big files, not what is used. Very large photos or clips need more while libvips and ffmpeg work.

## Backup and restore

Back up the data volume and the database together, while the server is stopped or idle.

SQLite and files (the volume is `shootbox_shootbox-data` for the base file, `shootbox-dev_shootbox-dev-data` for the dev file):

```
docker compose stop api
docker run --rm -v shootbox_shootbox-data:/data -v "$PWD":/backup alpine tar czf /backup/shootbox-data.tgz -C /data .
docker compose start api
```

PostgreSQL (the files still need the volume backup above):

```
docker compose exec db pg_dump -U shootbox shootbox > shootbox.sql
```

MariaDB:

```
docker compose exec db sh -c 'mariadb-dump -u shootbox -p"$MARIADB_PASSWORD" shootbox' > shootbox.sql
```

To restore, stop `api`, put the volume or the dump back (`tar xzf` into an empty volume, `psql` or `mariadb` into an empty database), and start `api`. Keep `.env`: the signing key and the passwords are in it or in the volume.

## Upgrade

```
docker compose pull
docker compose up -d
```

The server updates its database when it starts (Flyway). Back up first: there is no way back to an older version once the database has moved on. Pin `SHOOTBOX_VERSION` to a version number if you do not want `latest`.

## Publishing the images

CI builds both images on every change and runs `smoke.sh` against them. The last job, `Publish the images`, builds them again and pushes `ghcr.io/hechi/shootbox-server` and `ghcr.io/hechi/shootbox-web`. It runs only after every other job has passed (secrets scan, API spec, server tests on SQLite, MariaDB and PostgreSQL, CLI, both end-to-end suites and the Docker smoke test), and never for a pull request. If one of them fails, nothing is pushed.

| Pushed | Image tags |
| --- | --- |
| a commit on `main` | `edge` and `sha-<short commit>` |
| a tag `vX.Y.Z` | `X.Y.Z`, `X.Y` and `latest` (a pre-release such as `v1.0.0-rc.1` gets only its own version) |

`latest` is the newest release, not the newest commit. To try the newest commit, set `SHOOTBOX_VERSION=edge`. To release: `git tag v0.1.0 && git push origin v0.1.0`.

GitHub makes a package private the first time it is pushed. After the first run, open the two packages under the account's Packages page and set their visibility to public (Package settings, Danger Zone), or `docker compose pull` on a server needs a login (`docker login ghcr.io` with a token that has `read:packages`). Until a tag has been pushed there is no `latest`: use `SHOOTBOX_VERSION=edge`, the dev file, or build the images yourself (`docker build server -t ...`, `docker build web -t ...`) and set `SHOOTBOX_IMAGE_PREFIX` and `SHOOTBOX_VERSION` to match.

## When something is wrong

- **Sign-in works but you are signed out at once.** The cookie is marked secure and you use plain HTTP. Use HTTPS, or set `SHOOTBOX_COOKIE_SECURE=false` on a trusted network.
- **Images or links point to `localhost`.** `SHOOTBOX_PUBLIC_URL` is not the address people open.
- **`api` is `unhealthy`.** `docker compose logs api`. A wrong database password, or an admin password shorter than 12 characters, stops the start.
- **No thumbnails.** The server needs `vipsthumbnail` and `ffmpeg`; the image has both. Look for errors in `docker compose logs api` while a file is processed.
- **Mail does not go out.** Without `SHOOTBOX_SMTP_HOST` an invitation shows a link to pass on by hand. With it, a failed send does the same and is logged.
