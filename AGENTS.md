# AGENTS.md

Instructions for AI agents working on ShootBox. Read `PROJECT.md` first for scope, decisions and open questions. Update it when decisions change.

## Project summary

ShootBox is a self-hosted, open-source proofing and delivery platform for photographers. Kotlin (Ktor) backend with hexagonal architecture, Next.js (TypeScript) frontend, public OpenAPI REST API, WebSockets, Darktable/LightCraft integration. Target: Debian + Docker Compose, under 512 MB RAM for app and DB.

## Repository layout (planned)

```
server/      Kotlin/Ktor service (AGPL-3.0)
web/         Next.js frontend (AGPL-3.0)
cli/         CLI (MIT)
sdk/         Generated SDKs (MIT)
plugins/     darktable (Lua), lightcraft
api/         openapi.yaml (source of truth for the API)
deploy/      docker-compose, Dockerfiles
references/  Design exports and the .figcraft file
docs/
```

## Rules

### Architecture
- Hexagonal: `domain` has no framework, DB or IO imports. `application` defines use cases and ports. Adapters implement ports. Dependencies point inward only.
- Never call Exposed/jOOQ, Ktor or libvips from `domain` or `application`.
- Storage, queue, mail, imaging and DB are ports with swappable adapters (local/S3, in-process/DB/Redis, SQLite/MariaDB/PostgreSQL).
- API first: change `api/openapi.yaml` before the handler. Generated clients must stay in sync.

### Database
- Flyway migrations only. Never edit an applied migration. Migrations must run on SQLite, MariaDB and PostgreSQL. Avoid vendor-specific SQL, or isolate it behind an adapter.
- SQLite is the default. Test all three backends in CI.

### Security
- Hash passwords with argon2id. Never log secrets, tokens or share-link passwords.
- Share tokens are scoped (shoot, role, permissions) and expire. Downloads use signed URLs. Rate limit auth and share-link endpoints.
- Validate all input at the HTTP boundary. Use parameterized queries only. Check upload type by content, not extension. Prevent path traversal in the local storage adapter.
- Every state-changing action writes an audit event.

### Images
- Never modify originals. Renditions are derived. Preserve ICC profiles. JPG is the proofing format. RAW is optional and only for archive/delivery.
- Keep libvips concurrency and JVM heap low to meet the memory budget.

### Frontend
- Follow the design system in `PROJECT.md` section 5 and the figcraft file. Use CSS variables for themes (light, dark, light-gray proofing, maritime). Small marks on photos (label dot, likes, comments, clip length) are shown as the reference screens show them; the approved screens are the truth when a rule here disagrees. The proofing theme uses a neutral gray canvas with no color cast.
- Accessibility: keyboard navigation in galleries and lightbox, visible focus, sufficient contrast, color labels also distinguishable by name or shape, not color alone.
- No telemetry or third-party trackers.

### Code
- Kotlin: ktlint + detekt. Tests with JUnit5 and Kotest or similar. Domain tests need no containers. Adapter tests use Testcontainers for MariaDB/PostgreSQL.
- TypeScript: strict mode, ESLint, Prettier. Component and e2e (Playwright) tests for the review flow.
- Conventional Commits. Small, reviewable changes. Semver releases.
- Licenses: server and web are AGPL-3.0, CLI and SDKs are MIT. Add SPDX headers to new files. Do not add dependencies with incompatible licenses.

### Definition of done (binding)
- A step is done only when tests for it are written and all tests run without an error. Show the command and its output. Do not report done on a failing, skipped or missing test.
- Backend: unit tests for domain and use cases, adapter tests against SQLite, MariaDB and PostgreSQL, API tests against `api/openapi.yaml`.
- Frontend: component tests plus Playwright e2e for the flow you changed.
- Frontend work is verified against the reference images in `references/`. Render the built page at the frame size, take a screenshot, and compare it with the reference, for example with figcraft `compare_design`. Fix every listed difference in layout, spacing, color and content. A screen is done only when it matches its reference. Fonts and antialiasing may differ slightly.
- If the reference and the brief disagree, stop and ask. Do not pick one silently.
- Record the verification (test run, screenshot, compare result) in the step's summary.

### Working with the user
- Ask before hard-to-reverse actions and before expanding scope.
- Do not invent features beyond `PROJECT.md`. Put new ideas in its open questions.
- Record decisions in the `PROJECT.md` decisions log.
- For UI work, update the figcraft design and get approval before building a screen.
- Run the build, tests and linters before reporting a task done (see Definition of done).

## Release process

When the user says **"build the release"** (also "release", "publish a release"), that is the approval to commit, tag, push and publish. Do not ask again, unless a step fails or the version is unclear. Never skip a step, and never use `--no-verify` or force pushes.

1. **Start clean.** Be on `main`, run `git fetch`, and check that `main` is not behind `origin/main` (if it is, stop and ask). Note what is uncommitted.
2. **Run all tests, the same as CI.** Run them one after the other and show each command with its result. At the first failure **stop**: report what failed, and do not commit, tag or push.
   - api: `cd api && npm ci && npm test`
   - server: `cd server && ./gradlew ktlintCheck detekt test` (Docker must run: the tests start MariaDB and PostgreSQL)
   - cli: `cd cli && test -z "$(gofmt -l .)" && go vet ./... && go test -race ./...`
   - web: `cd web && pnpm install --frozen-lockfile && pnpm api:types && git diff --exit-code src/api/schema.ts && pnpm lint && pnpm typecheck && pnpm format:check && pnpm test && pnpm build`
   - end to end: `cd server && ./gradlew installDist`, then `cli/e2e/run.sh`, then `cd web && pnpm build && e2e/run.sh`
   - images: use a project and a port of their own, so a dev stack of the user (`shootbox-dev`, port 3000, with its data volume) is never touched. Write the commands out in full (a variable holding the command does not work in zsh): `SHOOTBOX_HTTP_PORT=3100 docker compose -p shootbox-release -f deploy/docker-compose.dev.yml up --build -d --wait --wait-timeout 180`, then `COMPOSE="docker compose -p shootbox-release -f deploy/docker-compose.dev.yml" deploy/smoke.sh http://localhost:3100`, and always, also when it failed, `SHOOTBOX_HTTP_PORT=3100 docker compose -p shootbox-release -f deploy/docker-compose.dev.yml down -v` (that only removes the volume of `shootbox-release`).
3. **Choose the version** (semver, tags look like `v0.1.0`). The last release is `git describe --tags --abbrev=0 --match 'v*'`. With no tag yet, the first release is `v0.1.0`. Otherwise look at the commits since that tag: a breaking change (`!` or `BREAKING CHANGE`) raises the minor version while it is `0.x` and the major version from `1.0`; a `feat` raises the minor version; anything else raises the patch version. If the user names a version, use that one. Never reuse a tag, and never delete or move a pushed one without being asked.
4. **Set the version** in `server/build.gradle.kts` (`version = "X.Y.Z"`, it shows in the health check) and in `web/package.json`, and add a line to the `PROJECT.md` decisions log (date, version, what is in it, test results).
5. **Commit.** Commit any pending work first, in small Conventional Commits with the files named (no `git add -A` of things you did not look at). Then commit the version change as `chore(release): vX.Y.Z`.
6. **Push and tag.** `git push origin main`, then an annotated tag whose message lists the commit subjects since the last tag: `git tag -a vX.Y.Z -m "..."`, then `git push origin vX.Y.Z`. The tag starts CI, which runs every test again and only then pushes `ghcr.io/hechi/shootbox-server` and `ghcr.io/hechi/shootbox-web` as `X.Y.Z`, `X.Y` and `latest` (see `docs/deploy.md`). Pushing the tag is what publishes.
7. **Check the result.** `gh` is not installed; the runs are public: `curl -s "https://api.github.com/repos/hechi/shootbox/actions/runs?per_page=5"` shows `name`, `head_branch`, `status` and `conclusion` of each run. Wait for the run of the tag to finish and report its result with the version, the commit and the tag. The first release also needs the two packages set to public once by the user (GitHub, Packages), say so.
8. **If CI fails after the tag is pushed**, nothing is published for it. Report the failing job, do not delete the tag, fix the cause, and release the next patch version.

## Commands

```
api:    cd api && npm install && npm test        # lint + spec tests
server: cd server && ./gradlew ktlintCheck detekt test
        cd server && ./gradlew run               # port 8080, data dir ./data
cli:    cd cli && go vet ./... && go test -race ./...   # Go 1.22+, standard library only
        cli/e2e/run.sh                           # against a real server, build it first (installDist)
web:    cd web && pnpm install && pnpm lint && pnpm typecheck && pnpm format:check && pnpm test && pnpm build
        cd web && pnpm e2e                       # Playwright against a real server, build both first
        node web/scripts/shot.mjs URL OUT.png    # screenshot at 1440x900 for compare_design
stack:  docker compose -f deploy/docker-compose.dev.yml up --build   # builds both images from the checkout, see docs/deploy.md
        deploy/smoke.sh http://localhost:3000                     # sign-in, upload, renditions, ZIP, restart
```

Server env (see `README.md` for the full list): `SHOOTBOX_PORT`, `SHOOTBOX_DATA_DIR`, `SHOOTBOX_DB_URL`, `SHOOTBOX_ADMIN_EMAIL`, `SHOOTBOX_ADMIN_PASSWORD`.
Server tests start MariaDB and PostgreSQL containers, so Docker must be running.
