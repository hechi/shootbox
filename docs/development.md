# Development

The rules are in [CONTRIBUTING.md](../CONTRIBUTING.md) and, for AI coding agents, [AGENTS.md](../AGENTS.md). This page is how to get going.

## You need

JDK 21, Node 22 with pnpm, Go 1.22, Docker (the server tests start MariaDB and PostgreSQL), and for running the server `libvips-tools` and `ffmpeg`.

## Run it

Everything in Docker, built from your checkout:

```sh
cd deploy && docker compose -f docker-compose.dev.yml up --build
```

Or the parts directly, in two terminals:

```sh
cd server && SHOOTBOX_ADMIN_EMAIL=you@example.com SHOOTBOX_ADMIN_PASSWORD='<12+ characters>' \
  SHOOTBOX_COOKIE_SECURE=false ./gradlew run          # port 8080, data in ./data
cd web && pnpm install && pnpm dev                     # http://localhost:3000
```

## Check

```sh
cd api    && npm ci && npm test
cd server && ./gradlew ktlintFormat && ./gradlew ktlintCheck detekt test
cd web    && pnpm lint && pnpm typecheck && pnpm format:check && pnpm test && pnpm build
cd web    && pnpm e2e        # needs ./gradlew installDist in server/ and pnpm build in web/
cd cli    && go vet ./... && go test -race ./...
```

A single Kotlin test class: `./gradlew test --tests '*ClientFeedback*'`.

## Making a change

1. **API first.** Edit `api/openapi.yaml`, run `cd api && npm test`, then `cd web && pnpm api:types` to regenerate `web/src/api/schema.ts`.
2. **Server.** Put rules in `domain`, use cases in `application`, and database or HTTP details in adapters. A new table or column is a new Flyway migration. Never edit one that was applied.
3. **Tests.** Domain and use-case tests need no containers. Repository tests run on SQLite, MariaDB and PostgreSQL. API tests go through the real routes.
4. **Web.** Strings are keys in `web/src/i18n/en.ts`. Add component tests and, for a flow, a Playwright test in `web/e2e`.
5. **Match the design.** Build with `SHOOTBOX_DESIGN_FIXTURES=1`, open `/design/<name>`, take a screenshot at the frame size and compare it with the matching screen in `references/`:

   ```sh
   cd web && SHOOTBOX_DESIGN_FIXTURES=1 pnpm build
   cp -r .next/static .next/standalone/.next/
   PORT=3102 HOSTNAME=127.0.0.1 SHOOTBOX_DESIGN_FIXTURES=1 node .next/standalone/server.js &
   node scripts/shot.mjs http://127.0.0.1:3102/design/gallery /tmp/gallery.png 1440 900
   ```

   Fonts and antialiasing differ a little. Layout, spacing, color and content should not.
6. **Docs.** Record decisions in the log in `PROJECT.md` (section 8) and update the pages here that your change touches.

## Test accounts

The e2e scripts and tests use made-up accounts and passwords on throwaway servers. They are test values, not secrets.
