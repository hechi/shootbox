# ShootBox web app

Next.js frontend for ShootBox. It talks to the ShootBox server through its own `/v1` route, so the browser sees one origin.

## Development

Needs Node 22 or newer and pnpm (`corepack enable` or `npm install -g pnpm`). Start the server first (see the root `README.md`).

```
pnpm install
pnpm dev                 # http://localhost:3000, server at SHOOTBOX_API_URL
```

| Variable                   | Default                 | Meaning                                                                 |
| -------------------------- | ----------------------- | ----------------------------------------------------------------------- |
| `SHOOTBOX_API_URL`         | `http://localhost:8080` | Where the ShootBox server runs, seen from the web app                   |
| `SHOOTBOX_DESIGN_FIXTURES` | unset                   | `1` turns on `/design/...` pages with the data of the reference screens |

## Checks

```
pnpm lint && pnpm typecheck && pnpm format:check && pnpm test && pnpm build
pnpm e2e                 # Playwright against a real server: build the server (installDist) and the app first
pnpm api:types           # regenerate src/api/schema.ts after a change to api/openapi.yaml
```

## Comparing with the design

Build with `SHOOTBOX_DESIGN_FIXTURES=1`, start `node .next/standalone/server.js` (copy `.next/static` into `.next/standalone/.next/` first) and take a screenshot at the frame size:

```
node scripts/shot.mjs http://localhost:3000/design/dashboard /tmp/dashboard.png
```

Then compare it with the frame in `references/shootbox-dark.figcraft`, for example with FigCraft `compare_design`.
