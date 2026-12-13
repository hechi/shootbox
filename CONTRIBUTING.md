# Contributing to ShootBox

Thanks for helping. ShootBox has one maintainer, so small and focused pull requests get reviewed fastest. Please follow the [Code of Conduct](CODE_OF_CONDUCT.md).

## Before you start

- A bigger change or a new feature? Open an issue first so we can agree on it.
- A security problem? Do not open an issue. Read [SECURITY.md](SECURITY.md).
- Decisions and scope are in [PROJECT.md](PROJECT.md). AI coding agents also follow [AGENTS.md](AGENTS.md).

## Set up and check

| Part | Needs | Check command |
|---|---|---|
| `api/` | Node 22 | `cd api && npm ci && npm test` |
| `server/` | JDK 21, Docker (for MariaDB and PostgreSQL tests), libvips-tools, ffmpeg | `cd server && ./gradlew ktlintCheck detekt test` |
| `web/` | Node 22, pnpm | `cd web && pnpm install && pnpm lint && pnpm typecheck && pnpm format:check && pnpm test && pnpm build` |
| `cli/` | Go 1.22 | `cd cli && go vet ./... && go test -race ./...` |

End-to-end tests: build the server (`cd server && ./gradlew installDist`) and the web app (`cd web && pnpm build`), then `cd web && pnpm e2e`. The command line client has its own run in `cli/e2e/run.sh`.

To try your change in a browser, use `deploy/docker-compose.dev.yml` (see the [README](README.md#quick-start)).

## Workflow

1. Fork the repository and branch from `main`: `feat/short-name` or `fix/short-name`.
2. Changing the API? Edit `api/openapi.yaml` first, then the handler.
3. Write tests with the change. A change is done when the checks above pass.
4. Changing the web UI? Compare it with the matching screen in `references/`.
5. Commit with [Conventional Commits](https://www.conventionalcommits.org/) (`feat:`, `fix:`, `docs:`, `chore:`) and sign off each commit (`git commit -s`). The sign-off says you agree to the [Developer Certificate of Origin](https://developercertificate.org/).
6. Open a pull request. Say what changed, why, and how you tested it.
7. The maintainer reviews it. Answer the comments, then it is squash-merged.

## Rules in short

- Keep the layers: `domain` has no framework, database or IO imports. Adapters implement ports.
- Database changes are Flyway migrations. Never edit one that was applied. They must run on SQLite, MariaDB and PostgreSQL.
- Validate input at the HTTP boundary. Use parameterized queries only.
- No secrets in code, logs or tests. Test and development passwords must be marked as such. CI scans every commit with [gitleaks](https://github.com/gitleaks/gitleaks); run `gitleaks git .` yourself before you push if you have it installed. A made-up value that the scan wrongly flags goes into `.gitleaks.toml`, a real one never does: remove it and rotate it.
- No telemetry and no third-party trackers.
- New files get an SPDX header: `AGPL-3.0-only` for `server/` and `web/`, `MIT` for `cli/`, `sdk/` and `plugins/`.
- Strings in the web UI are message keys in `web/src/i18n/en.ts`.

## License

By contributing you agree that your work is licensed under the license of the folder you change: AGPL-3.0-only, or MIT in `cli/`, `sdk/` and `plugins/`.
