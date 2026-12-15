# API

The full reference is [`api/openapi.yaml`](../api/openapi.yaml) (OpenAPI 3). It is written before the code, and tests check the server against it. Paste it into any OpenAPI viewer to browse it.

## Get a key

1. Sign in to the web app and open **Settings, Integrations**.
2. Create a key. Choose its scopes and, if you want, the shoots it may touch:
   - `read`: read shoots, files and review marks
   - `write`: read and change them
   - `labels`: read and write the ratings and color labels of the team, and nothing else (enough for `pull` and `push` of the command line client)
3. Copy the key now. It starts with `sbk_` and is shown once. Revoke it in Integrations if it leaks or you stop using it.

## First call

The web address of your server forwards `/v1` to the API, so one address is enough:

```sh
export SHOOTBOX_URL=https://pics.example.com
export SHOOTBOX_API_KEY=<your key>

curl -H "Authorization: Bearer $SHOOTBOX_API_KEY" "$SHOOTBOX_URL/v1/shoots"
```

Never put a key in a repository or a script you share. Use an environment variable or a secrets store.

## Things to know

- Ways to sign in: a session cookie (the web app), a bearer API key (scripts and the command line client), and a share session header `X-Share-Session` (clients, under `/g/v1` in the web app).
- Errors are `application/problem+json`. `code` is a message key such as `share.password_required`.
- Lists are paged with a cursor. Send `limit`, and the `nextCursor` of the last page as `cursor`.
- Live updates of a shoot come from `GET /shoots/{shootId}/events` (Server-Sent Events).
- `GET /health`, `GET /health/ready` and `GET /metrics` are for monitoring.
- Sign-in and share-link endpoints are rate limited.
- A file has a set of color labels, not one: `labels` is a list such as `["red", "blue"]`, always in the order red, yellow, green, blue, purple. `PUT /assets/{assetId}/labels` replaces the whole set, and `[]` clears it. The asset list and `GET /shoots/{shootId}/reviews` filter with `labels=red,blue` and return the files that have any of the colors. The single `label` of earlier versions is gone.
- Files are added to a shoot that exists the same way as to a new one: `POST /shoots/{shootId}/assets`, the parts, then `POST /uploads/{uploadId}/complete`.
- `PATCH /assets/{assetId}` changes any of `filename` (same extension, unique in the shoot), `caption` (`null` clears it), `tags` (replaces them) and `earlierVersionsVisible`. Tags are for the team and are left out for share sessions; the caption is shown to clients.
- `DELETE /assets/{assetId}` removes a file for good, with every version, comment, drawing and mark. There is no bulk call: send one per file. `GET /shoots/{shootId}/download?assets=id,id` makes a ZIP of up to 100 chosen files.
- A shoot can have several share links. Each has a `label` (1 to 80 characters), its own `mode` (`collaboration` or `presentation`), and `peopleCount`, the number of people who opened it. `PATCH /shares/{id}` changes `label`, `mode`, `role`, `permissions`, `password`, `expiresAt` and the other settings; `DELETE /shares/{id}` ends the link.
- A guest renames their session with `PATCH /share/{token}/me` (`displayName`); their comments, drawings and marks show the new name.
- The ratings and labels endpoints that the command line client uses (`pull` and `push`) are `GET /shoots/{shootId}/reviews` and its companions under the Integrations tag.

## Command line client

[cli/README.md](../cli/README.md) shows `shootbox login`, `pull`, `push`, `conflicts` and `revise`.
