# ShootBox

Self-hosted, open-source proofing and delivery for photographers. Clients review, rate and comment on images and clips. Ratings, color labels and picks sync back to Darktable through a public API and CLI.

Status: early development. See `PROJECT.md` for scope and decisions, `AGENTS.md` for contributor and agent rules.

## Layout

| Path | Contents | License |
|---|---|---|
| `server/` | Kotlin/Ktor service | AGPL-3.0 |
| `web/` | Next.js frontend | AGPL-3.0 |
| `cli/` | Command line client | MIT |
| `sdk/` | Generated API clients | MIT |
| `plugins/` | Darktable (Lua) and LightCraft plugins | MIT |
| `api/` | `openapi.yaml`, the API source of truth | AGPL-3.0 |
| `deploy/` | Docker Compose and Dockerfiles | AGPL-3.0 |
| `references/` | Design exports and the figcraft file | n/a |

Licenses: the root `LICENSE` (AGPL-3.0) covers everything except the directories with their own `LICENSE` (MIT).
