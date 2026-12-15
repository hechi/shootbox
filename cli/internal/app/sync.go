// SPDX-License-Identifier: MIT

package app

import (
	"context"
	"fmt"
	"strings"

	"github.com/shootbox/shootbox/cli/internal/api"
	"github.com/shootbox/shootbox/cli/internal/revise"
	"github.com/shootbox/shootbox/cli/internal/state"
	"github.com/shootbox/shootbox/cli/internal/syncer"
	"github.com/shootbox/shootbox/cli/internal/xmp"
)

func plural(n int, one, many string) string {
	if n == 1 {
		return fmt.Sprintf("%d %s", n, one)
	}
	return fmt.Sprintf("%d %s", n, many)
}

func list(names []string, max int) string {
	if len(names) <= max {
		return strings.Join(names, ", ")
	}
	return strings.Join(names[:max], ", ") + fmt.Sprintf(" and %d more", len(names)-max)
}

func validatePrefer(a *App, prefer string) (string, int, bool) {
	switch prefer {
	case "", syncer.PreferReport:
		return syncer.PreferReport, 0, true
	case syncer.PreferLocal, syncer.PreferRemote:
		return prefer, 0, true
	}
	return "", a.usageError("--prefer is local or remote, not %q", prefer), false
}

func cmdPull(ctx context.Context, a *App, args []string) int {
	fs := a.flags("pull", "SHOOT [options]")
	into := fs.String("into", "", "folder with your image files. Ratings and color labels are written into their .xmp sidecars")
	since := fs.String("since", "", "last for what changed since the last pull, or a cursor. Without it you get everything")
	minStars := fs.Int("min-stars", 0, "only files with at least this many stars (1 to 5)")
	label := fs.String("label", "", "only files with any of these color labels, separated by commas, for example red,blue ("+strings.Join(xmp.Labels, ", ")+")")
	flagName := fs.String("flag", "", "only files with this flag (yes, maybe, no)")
	matchFlag := fs.String("match", "name", "how files are found in the folder: name (the same file name) or stem (the same name without the extension, for RAW files)")
	prefer := fs.String("prefer", "", "when a rating or label changed here and on the server: remote or local wins. Without it you get a conflict to settle")
	dry := fs.Bool("dry-run", false, "show what would be written and write nothing")
	asJSON := fs.Bool("json", false, "print the result as JSON")
	pos, code, ok := parseOrExit(fs, args)
	if !ok {
		return code
	}
	if len(pos) != 1 {
		return a.usageError("name one shoot: shootbox pull SHOOT [options]")
	}
	if *minStars < 0 || *minStars > 5 {
		return a.usageError("--min-stars is from 1 to 5")
	}
	var labelFilter []string
	if *label != "" {
		var err error
		if labelFilter, err = xmp.ParseNames(strings.Split(*label, ",")); err != nil {
			return a.usageError("--label takes color labels separated by commas: %v", err)
		}
	}
	if *flagName != "" && *flagName != "yes" && *flagName != "maybe" && *flagName != "no" {
		return a.usageError("--flag is yes, maybe or no")
	}
	match, err := syncer.ParseMatch(*matchFlag)
	if err != nil {
		return a.usageError("%v", err)
	}
	pref, code, ok := validatePrefer(a, *prefer)
	if !ok {
		return code
	}
	c, cfg, err := a.client()
	if err != nil {
		return a.fail(err)
	}
	shoot, err := ResolveShoot(ctx, c, pos[0])
	if err != nil {
		return a.fail(err)
	}
	res, err := syncer.Pull(ctx, c, syncer.PullOptions{
		ShootID: shoot.ID, Server: cfg.Server, Dir: *into, Since: *since, Match: match, Prefer: pref, DryRun: *dry,
		Filter: api.PullFilter{MinStars: *minStars, Labels: labelFilter, Flag: *flagName},
	})
	if err != nil {
		return a.fail(err)
	}
	if *asJSON {
		a.printJSON(res)
	} else {
		printPull(a, shoot, pos[0], *into, res)
	}
	switch {
	case len(res.Errors) > 0:
		return ExitFailure
	case len(res.Conflicts) > 0:
		return ExitConflict
	}
	return ExitOK
}

func printPull(a *App, shoot api.Shoot, ref, into string, r *syncer.PullResult) {
	w := a.Out
	if into == "" {
		fmt.Fprintf(w, "%s: %s reported. %d yes, %s, %d rated, %d with a color label.\n",
			shoot.Name, plural(r.Items, "file", "files"), r.Yes, plural(r.Hearts, "heart", "hearts"), r.Rated, r.Labelled)
		if r.Items > 0 {
			fmt.Fprintln(w, "Nothing was written. Add --into FOLDER to write ratings and color labels into your sidecar files.")
		}
		return
	}
	verb := "updated"
	if r.DryRun {
		verb = "would be updated"
	}
	head := fmt.Sprintf("%s: %s %s", shoot.Name, plural(len(r.Written), "file", "files"), verb)
	if len(r.Conflicts) > 0 {
		files := map[string]bool{}
		for _, c := range r.Conflicts {
			files[c.Filename] = true
		}
		head += fmt.Sprintf(", %s", plural(len(files), "conflict", "conflicts"))
	}
	fmt.Fprintln(w, head+".")
	if r.Items > 0 {
		fmt.Fprintf(w, "The server reported %s: %d yes, %s, %d rated, %d with a color label.\n",
			plural(r.Items, "file", "files"), r.Yes, plural(r.Hearts, "heart", "hearts"), r.Rated, r.Labelled)
	}
	for _, x := range r.Written {
		fmt.Fprintf(w, "  %s: %s\n", x.Filename, strings.Join(x.Fields, " and "))
	}
	if r.UpToDate > 0 {
		fmt.Fprintf(w, "%s already up to date.\n", plural(r.UpToDate, "file is", "files are"))
	}
	if len(r.Kept) > 0 {
		fmt.Fprintf(w, "%s changed here and left alone. Send them with: shootbox push %s --from %s\n", plural(len(r.Kept), "file was", "files were"), ref, into)
	}
	for _, x := range r.Renamed {
		fmt.Fprintf(w, "%s is now called %s on the server; the local file keeps its name.\n", x.Local, x.Server)
	}
	if len(r.Missing) > 0 {
		fmt.Fprintf(w, "%s not found in %s: %s. They are written when they show up.\n", plural(len(r.Missing), "file was", "files were"), into, list(r.Missing, 5))
	}
	for _, x := range r.Ambiguous {
		fmt.Fprintf(w, "%s fits several files: %s\n", x.Filename, strings.Join(x.Candidates, ", "))
	}
	if len(r.Conflicts) > 0 {
		fmt.Fprintf(w, "Settle the conflicts: shootbox conflicts %s --into %s\n", ref, into)
	}
	for _, e := range r.Errors {
		fmt.Fprintf(a.Err, "shootbox: %s\n", e)
	}
	if r.Written != nil && !r.DryRun {
		fmt.Fprintf(w, "In Darktable, import the folder, or reload the sidecar files if it is already imported.\n")
	}
}

func cmdPush(ctx context.Context, a *App, args []string) int {
	fs := a.flags("push", "SHOOT (--from FOLDER | --ratings FILE) [options]")
	from := fs.String("from", "", "folder with your image files. Ratings and color labels you changed in their .xmp sidecars are sent")
	ratings := fs.String("ratings", "", `JSON file with changes: [{"filename": "IMG_1.jpg", "stars": 4, "labels": ["green", "blue"]}]. labels is the whole set, and [] clears it`)
	matchFlag := fs.String("match", "name", "how files are found in the folder: name or stem")
	prefer := fs.String("prefer", "", "when the server changed a file since you pulled it: local overwrites it, remote keeps the server's value. Without it you get a conflict to settle")
	dry := fs.Bool("dry-run", false, "show what would be sent and send nothing")
	asJSON := fs.Bool("json", false, "print the result as JSON")
	pos, code, ok := parseOrExit(fs, args)
	if !ok {
		return code
	}
	if len(pos) != 1 {
		return a.usageError("name one shoot: shootbox push SHOOT --from FOLDER")
	}
	if *from == "" && *ratings == "" {
		return a.usageError("say what to push: --from FOLDER or --ratings FILE")
	}
	match, err := syncer.ParseMatch(*matchFlag)
	if err != nil {
		return a.usageError("%v", err)
	}
	pref, code, ok := validatePrefer(a, *prefer)
	if !ok {
		return code
	}
	c, cfg, err := a.client()
	if err != nil {
		return a.fail(err)
	}
	shoot, err := ResolveShoot(ctx, c, pos[0])
	if err != nil {
		return a.fail(err)
	}
	res, err := syncer.Push(ctx, c, syncer.PushOptions{
		ShootID: shoot.ID, Server: cfg.Server, Dir: *from, RatingsFile: *ratings, Match: match, Prefer: pref, DryRun: *dry,
	})
	if err != nil {
		if res != nil && !*asJSON {
			printPush(a, shoot, pos[0], *from, res)
		}
		return a.fail(err)
	}
	if *asJSON {
		a.printJSON(res)
	} else {
		printPush(a, shoot, pos[0], *from, res)
	}
	if len(res.Conflicts) > 0 {
		return ExitConflict
	}
	return ExitOK
}

func printPush(a *App, shoot api.Shoot, ref, from string, r *syncer.PushResult) {
	w := a.Out
	switch {
	case r.DryRun:
		fmt.Fprintf(w, "%s: %s would be sent.\n", shoot.Name, plural(len(r.Planned), "change", "changes"))
	case len(r.Planned) == 0:
		fmt.Fprintf(w, "%s: nothing to send.\n", shoot.Name)
	default:
		head := fmt.Sprintf("%s: %s sent", shoot.Name, plural(r.Applied, "change", "changes"))
		if len(r.Conflicts) > 0 {
			files := map[string]bool{}
			for _, c := range r.Conflicts {
				files[c.Filename] = true
			}
			head += fmt.Sprintf(", %s", plural(len(files), "conflict", "conflicts"))
		}
		fmt.Fprintln(w, head+".")
	}
	if r.DryRun {
		for _, p := range r.Planned {
			var what []string
			if p.Stars != nil {
				what = append(what, fmt.Sprintf("rating %s", describe(*p.Stars)))
			}
			if p.Labels != nil {
				l := "no labels"
				if len(*p.Labels) > 0 {
					l = "labels " + strings.Join(*p.Labels, ", ")
				}
				what = append(what, l)
			}
			fmt.Fprintf(w, "  %s: %s\n", p.Filename, strings.Join(what, ", "))
		}
	}
	for _, s := range r.Skipped {
		fmt.Fprintf(w, "Skipped %s\n", s)
	}
	for _, c := range r.Conflicts {
		fmt.Fprintf(w, "  %s %s: here %s, server %s\n", c.Filename, c.Field, c.Local, c.Remote)
	}
	if len(r.Conflicts) > 0 {
		fmt.Fprintln(w, "Resolve with --prefer remote or --prefer local.")
	}
	if len(r.RemoteKept) > 0 {
		fmt.Fprintf(w, "%s kept the server's value. Bring it here with: shootbox pull %s --into %s --prefer remote\n",
			plural(len(r.RemoteKept), "file", "files"), ref, from)
	}
}

func describe(stars int) string {
	if stars == 0 {
		return "none"
	}
	return fmt.Sprint(stars)
}

func cmdConflicts(ctx context.Context, a *App, args []string) int {
	fs := a.flags("conflicts", "SHOOT [--into FOLDER] [--json]")
	into := fs.String("into", "", "the folder you pulled into or pushed from, if you used one")
	asJSON := fs.Bool("json", false, "print the conflicts as JSON")
	pos, code, ok := parseOrExit(fs, args)
	if !ok {
		return code
	}
	if len(pos) != 1 {
		return a.usageError("name one shoot: shootbox conflicts SHOOT")
	}
	c, cfg, err := a.client()
	if err != nil {
		return a.fail(err)
	}
	shoot, err := ResolveShoot(ctx, c, pos[0])
	if err != nil {
		return a.fail(err)
	}
	st, err := state.Load(*into, shoot.ID, cfg.Server)
	if err != nil {
		return a.fail(err)
	}
	if *asJSON {
		out := st.Conflicts
		if out == nil {
			out = []state.Conflict{}
		}
		a.printJSON(out)
	} else if len(st.Conflicts) == 0 {
		fmt.Fprintf(a.Out, "%s: no conflicts.\n", shoot.Name)
	} else {
		fmt.Fprintf(a.Out, "%s: %s.\n", shoot.Name, plural(len(st.Conflicts), "conflict", "conflicts"))
		for _, c := range st.Conflicts {
			fmt.Fprintf(a.Out, "  %s %s: here %s, server %s\n", c.Filename, c.Field, c.Local, c.Remote)
		}
		fmt.Fprintf(a.Out, "Take the server's values: shootbox pull %s --into FOLDER --prefer remote\n", pos[0])
		fmt.Fprintf(a.Out, "Keep yours and send them: shootbox pull %s --into FOLDER --prefer local, then shootbox push %s --from FOLDER\n", pos[0], pos[0])
	}
	return ExitOK
}

func cmdRevise(ctx context.Context, a *App, args []string) int {
	fs := a.flags("revise", "SHOOT FILE... [options]")
	asset := fs.String("asset", "", "the name of the file on the server, for one file with another name")
	matchFlag := fs.String("match", "name", "how files are found on the server: name or stem (IMG_1.png is the revision of IMG_1.jpg)")
	label := fs.String("label", "", "a short name for the revision, for example Retouched")
	note := fs.String("note", "", "what changed. Clients see it")
	noNotify := fs.Bool("no-notify", false, "do not tell the clients about the new revision")
	hidden := fs.Bool("hidden", false, "keep the revision from the clients")
	resolves := fs.String("resolves", "", "ids of comments this revision answers, separated by commas. They are resolved when it is ready")
	dry := fs.Bool("dry-run", false, "show which files would be uploaded and upload nothing")
	asJSON := fs.Bool("json", false, "print the result as JSON")
	pos, code, ok := parseOrExit(fs, args)
	if !ok {
		return code
	}
	if len(pos) < 2 {
		return a.usageError("name the shoot and the files: shootbox revise SHOOT FILE...")
	}
	match, err := syncer.ParseMatch(*matchFlag)
	if err != nil {
		return a.usageError("%v", err)
	}
	var ids []string
	for _, id := range strings.Split(*resolves, ",") {
		if id = strings.TrimSpace(id); id != "" {
			ids = append(ids, id)
		}
	}
	c, _, err := a.client()
	if err != nil {
		return a.fail(err)
	}
	shoot, err := ResolveShoot(ctx, c, pos[0])
	if err != nil {
		return a.fail(err)
	}
	results, err := revise.Revise(ctx, c, revise.Options{
		ShootID: shoot.ID, Files: pos[1:], Asset: *asset, Match: match, Label: *label, Note: *note,
		NoNotify: *noNotify, Hidden: *hidden, Resolves: ids, DryRun: *dry,
		Progress: func(file string, part, parts int) {
			if parts > 1 {
				fmt.Fprintf(a.Err, "\r%s: part %d of %d", file, part, parts)
				if part == parts {
					fmt.Fprintln(a.Err)
				}
			}
		},
	})
	if *asJSON && results != nil {
		a.printJSON(results)
	} else {
		for _, r := range results {
			if r.DryRun {
				fmt.Fprintf(a.Out, "%s would become a new revision of %s.\n", r.File, r.Asset)
			} else {
				fmt.Fprintf(a.Out, "%s is revision %d of %s. The server is making its previews.\n", r.File, r.Revision, r.Asset)
			}
		}
	}
	if err != nil {
		return a.fail(err)
	}
	return ExitOK
}
