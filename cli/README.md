# ShootBox CLI

Sends ratings, color labels and revisions between your editor (Darktable first) and a ShootBox server.
One static binary, no dependencies, MIT license.

## Build

```
cd cli
go build -o shootbox .
```

Needs Go 1.22 or later. Put the `shootbox` binary somewhere on your `PATH`.

## The first minutes

```
shootbox login --server https://pics.example.com     # asks for an API key (Integrations, New key)
shootbox shoots                                      # your shoots, named the way you type them

shootbox pull summer-campaign --since last           # what changed, nothing is written
shootbox pull summer-campaign --into ~/Pictures/summer
```

The key is saved in `~/.config/shootbox/config.json` (mode 600). `SHOOTBOX_SERVER` and `SHOOTBOX_API_KEY` override
the file. Create the key with the scopes `read`, `write` and `labels`.

A shoot is its slug (`summer-campaign`), its exact name, or its id.

## Pull: from the server to your sidecar files

```
shootbox pull summer-campaign --min-stars 4 --label green --flag yes --into ~/Pictures/summer
```

For every file the server reports, the rating and the color labels go into its `.xmp` sidecar. This is what
Darktable reads: `IMG_0406.CR2` gets `IMG_0406.CR2.xmp`. Then import the folder in Darktable, or reload the sidecar
files if it is already imported.

What the server reports is what the team and the clients chose together: your own rating, or where you gave none,
the average of the clients' ratings. Same for the color labels: yours, or where you gave none, every color any client chose. Hearts and the Yes, Maybe and No flags stay in
ShootBox. You can use them to choose files (`--flag yes`).

| Option | |
|---|---|
| `--into FOLDER` | the folder with your image files, looked at including its subfolders. Without it nothing is written and the pull only reports |
| `--since last` | only what changed since the last pull. Or a cursor. Without it you get everything |
| `--min-stars N`, `--label L`, `--flag F` | only files that match. `--label` takes one color or several, `red,blue`: a file with any of them matches |
| `--match name` | a file on the server is the file with the same name (default) |
| `--match stem` | the same name without the extension. For RAW files: `IMG_0406.jpg` on the server is `IMG_0406.CR2` here. If the proof is next to its RAW file, the RAW file gets the sidecar |
| `--prefer remote` or `local` | what to do when a rating or label was changed here and on the server |
| `--dry-run` | show what would be written |
| `--json` | print the result as JSON |

Only the rating and the color labels of a sidecar are touched. The rest of the file, the edit history included,
stays exactly as it was. A file that has no sidecar gets a new one.

### What counts as a change

The CLI remembers what both sides agreed on at the last pull or push, in `FOLDER/.shootbox/`. With it each rating and
label is decided on its own:

- changed on the server only: written into the file
- changed here only: left alone, and sent with the next push
- changed on both sides to different values: a conflict. The file is not touched. Settle it with
  `shootbox conflicts summer-campaign --into FOLDER`, then pull with `--prefer remote` (the server's value wins) or
  `--prefer local` (yours stays, and the next push sends it)

The server cannot say "nobody rated" apart from "the rating was cleared", so a file without a rating on the server
keeps the rating it has here. A file that is rejected in Darktable counts as changed here.

Files that are not in the folder yet are remembered and written by the next pull when they show up.

If a file is renamed on the server, the CLI follows it by its id. The sidecar of the local file is still updated, the
local file keeps its name (your files are never renamed), and the pull says so: `IMG_0401.jpg is now called pier.jpg
on the server; the local file keeps its name.` (`renamed` in `--json`). A later `push` sends the changes of that file
as before. In a `--ratings` file you can name a file by its local name or by its current name on the server. Only files this folder has synced before can be followed; a rename alone does not show in `pull --since last`
(the cursor follows marks), so it is reported with the next change of the file or by a full `pull`.

## Push: from your editor to the server

```
shootbox push summer-campaign --from ~/Pictures/summer
shootbox push summer-campaign --ratings ./edit.json
```

`--from FOLDER` looks at the files you pulled before and sends the ratings and labels that you changed in Darktable.
`--ratings FILE` sends a list instead:

```json
[{"filename": "IMG_0406.jpg", "stars": 4, "labels": ["green", "blue"]},
 {"filename": "IMG_0407.jpg", "labels": []}]
```

`labels` is the whole set of color labels, and `[]` clears it. A missing field stays as it is. Everything is checked first, so a wrong file name stops
the whole push.

What you push becomes the team's own rating and labels. If the server changed a file since you pulled it, you get a
conflict (exit code 3). Run it again with `--prefer local` to overwrite the server or `--prefer remote` to keep the
server's value (then bring it here with `pull --prefer remote`).

A file can have several color labels, and all of them are sent. A rejected file is skipped: ShootBox has no reject.

## Revise: upload edited files

```
shootbox revise summer-campaign ./out/IMG_0406.jpg --label Retouched --note "Skin tone softened"
```

Uploads each file as a new revision of the file with the same name in the shoot. The original stays. Clients are told
unless you add `--no-notify`, and `--hidden` keeps the revision from them. `--resolves ID,ID` names the comments it
answers. `--match stem` finds the file by name without extension. `--asset NAME` names the file on the server. Parts
that fail are sent again up to three times.

## Exit codes

| | |
|---|---|
| 0 | done |
| 1 | failed (the message says why) |
| 2 | wrong use of a command |
| 3 | done, but there are conflicts to settle |

## Tests

```
go vet ./... && gofmt -l . && go test -race ./...
e2e/run.sh        # against a real server: build it first with ./gradlew installDist in server/
```
