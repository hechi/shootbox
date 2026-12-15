// SPDX-License-Identifier: MIT

package syncer

import (
	"bytes"
	"context"
	"encoding/json"
	"errors"
	"fmt"
	"os"
	"strings"

	"github.com/shootbox/shootbox/cli/internal/api"
	"github.com/shootbox/shootbox/cli/internal/state"
	"github.com/shootbox/shootbox/cli/internal/xmp"
)

// PushOptions say what to push.
type PushOptions struct {
	ShootID string
	Server  string
	// Dir is the folder with the sidecars. The files pulled earlier are looked at for changes.
	Dir string
	// RatingsFile is a JSON file with changes. It is used instead of the folder.
	RatingsFile string
	Match       Match
	Prefer      string
	DryRun      bool
	// ChunkSize is how many changes go in one request. The server takes up to 1000.
	ChunkSize int
}

// Planned is one change that is pushed.
type Planned struct {
	Filename string `json:"filename"`
	Stars    *int   `json:"stars,omitempty"`
	// Labels is the whole set of color labels. An empty list clears them.
	Labels *[]string `json:"labels,omitempty"`
}

// PushResult is what a push did.
type PushResult struct {
	Planned   []Planned        `json:"planned"`
	Applied   int              `json:"applied"`
	Conflicts []state.Conflict `json:"conflicts"`
	// RemoteKept are files where the server's value won because of --prefer remote.
	RemoteKept []string `json:"remoteKept"`
	Skipped    []string `json:"skipped"`
	DryRun     bool     `json:"dryRun"`
}

type ratingEntry struct {
	Filename string    `json:"filename"`
	Stars    *int      `json:"stars"`
	Labels   *[]string `json:"labels"` // nil leaves the labels as they are, an empty list clears them
}

// readRatings reads the file of --ratings. "labels" is the whole set of color labels, and [] clears it. Without
// "labels" the labels stay as they are.
func readRatings(path string) ([]ratingEntry, error) {
	data, err := os.ReadFile(path)
	if err != nil {
		return nil, err
	}
	var raw []map[string]json.RawMessage
	dec := json.NewDecoder(bytes.NewReader(data))
	if err := dec.Decode(&raw); err != nil {
		return nil, fmt.Errorf("%s must be a list of {\"filename\", \"stars\", \"labels\"}: %w", path, err)
	}
	var out []ratingEntry
	seen := map[string]bool{}
	for i, r := range raw {
		var e ratingEntry
		for k, v := range r {
			switch k {
			case "filename":
				if err := json.Unmarshal(v, &e.Filename); err != nil {
					return nil, fmt.Errorf("entry %d: filename must be text", i+1)
				}
			case "stars":
				if err := json.Unmarshal(v, &e.Stars); err != nil || e.Stars == nil || *e.Stars < 0 || *e.Stars > 5 {
					return nil, fmt.Errorf("entry %d: stars must be a number from 0 to 5", i+1)
				}
			case "labels":
				var names []string
				if err := json.Unmarshal(v, &names); err != nil || names == nil {
					return nil, fmt.Errorf("entry %d: labels must be a list of color names, for example [\"red\", \"blue\"], or [] for none", i+1)
				}
				known, err := xmp.ParseNames(names)
				if err != nil {
					return nil, fmt.Errorf("entry %d: %w", i+1, err)
				}
				if known == nil {
					known = []string{}
				}
				e.Labels = &known
			default:
				return nil, fmt.Errorf("entry %d: %q is not a known field (filename, stars, labels)", i+1, k)
			}
		}
		if e.Filename == "" {
			return nil, fmt.Errorf("entry %d has no filename", i+1)
		}
		if e.Stars == nil && e.Labels == nil {
			return nil, fmt.Errorf("entry %d (%s) changes nothing: give stars or labels", i+1, e.Filename)
		}
		if seen[strings.ToLower(e.Filename)] {
			return nil, fmt.Errorf("%s is listed twice", e.Filename)
		}
		seen[strings.ToLower(e.Filename)] = true
		out = append(out, e)
	}
	return out, nil
}

type plan struct {
	changes []api.Change
	shown   []Planned
	names   map[string]string // asset id to file name
	skipped []string
}

func (p *plan) add(filename, assetID string, version int64, stars *int, labels *[]string) {
	c := api.Change{"assetId": assetID, "baseVersion": version}
	pl := Planned{Filename: filename}
	if stars != nil {
		c["stars"] = *stars
		pl.Stars = stars
	}
	if labels != nil {
		c["labels"] = *labels
		pl.Labels = labels
	}
	p.changes = append(p.changes, c)
	p.shown = append(p.shown, pl)
	p.names[assetID] = filename
}

// planFromFolder compares the sidecars of the files pulled earlier with what was agreed last time.
func planFromFolder(st *state.State, o PushOptions) (*plan, error) {
	if o.Dir == "" {
		return nil, errors.New("give the folder with --from, or a file of changes with --ratings")
	}
	ix, err := Scan(o.Dir, o.Match)
	if err != nil {
		return nil, err
	}
	p := &plan{names: map[string]string{}}
	for _, name := range sortedKeys(st.Files) {
		base := st.Files[name]
		path, found, _ := ix.Find(name)
		if found != Found {
			continue
		}
		info, err := xmp.Read(xmp.SidecarPath(path))
		if err != nil {
			return nil, fmt.Errorf("%s: %w", name, err)
		}
		var stars *int
		var labels *[]string
		ls, ll := localStars(info), localLabel(info)
		switch {
		case ls == -1:
			p.skipped = append(p.skipped, name+": rejected here, ShootBox has no reject")
		case ls != base.Stars:
			stars = &ls
		}
		if ll != base.Label {
			names := labelNames(ll)
			if names == nil {
				names = []string{}
			}
			labels = &names
		}
		if stars != nil || labels != nil {
			p.add(name, base.AssetID, base.Version, stars, labels)
		}
	}
	return p, nil
}

// planFromFile turns a file of changes into a plan. The asset of a file name comes from the state, or else from
// the list of assets on the server.
func planFromFile(ctx context.Context, c *api.Client, st *state.State, o PushOptions) (*plan, error) {
	entries, err := readRatings(o.RatingsFile)
	if err != nil {
		return nil, err
	}
	p := &plan{names: map[string]string{}}
	byAsset := localNames(st) // a file renamed on the server is still known here under its local name
	var assets map[string][]api.Asset
	var unknown []string
	for _, e := range entries {
		id, version := "", int64(0)
		if f, ok := st.Files[e.Filename]; ok {
			id, version = f.AssetID, f.Version
		} else {
			if assets == nil {
				list, err := c.Assets(ctx, o.ShootID)
				if err != nil {
					return nil, err
				}
				assets = map[string][]api.Asset{}
				for _, a := range list {
					assets[strings.ToLower(a.Filename)] = append(assets[strings.ToLower(a.Filename)], a)
				}
			}
			found := assets[strings.ToLower(e.Filename)]
			switch len(found) {
			case 0:
				unknown = append(unknown, e.Filename)
				continue
			case 1:
				id = found[0].ID
			default:
				return nil, fmt.Errorf("%s is the name of %d files in this shoot", e.Filename, len(found))
			}
		}
		name := e.Filename
		if local, ok := byAsset[id]; ok {
			if f, ok := st.Files[local]; ok {
				name, version = local, f.Version
			}
		}
		p.add(name, id, version, e.Stars, e.Labels)
	}
	if len(unknown) > 0 {
		return nil, fmt.Errorf("these files are not in the shoot: %s", strings.Join(unknown, ", "))
	}
	return p, nil
}

func resolution(prefer string) string {
	switch prefer {
	case PreferLocal:
		return "prefer-local"
	case PreferRemote:
		return "prefer-remote"
	}
	return "report"
}

// Push sends changes made here to the server.
func Push(ctx context.Context, c *api.Client, o PushOptions) (*PushResult, error) {
	st, err := state.Load(o.Dir, o.ShootID, o.Server)
	if err != nil {
		return nil, err
	}
	var p *plan
	if o.RatingsFile != "" {
		p, err = planFromFile(ctx, c, st, o)
	} else {
		p, err = planFromFolder(st, o)
	}
	if err != nil {
		return nil, err
	}
	res := &PushResult{Planned: p.shown, Skipped: p.skipped, DryRun: o.DryRun}
	if o.DryRun || len(p.changes) == 0 {
		return res, nil
	}
	chunk := o.ChunkSize
	if chunk <= 0 {
		chunk = 1000
	}
	conflictedFiles := map[string]bool{}
	var conflicts []state.Conflict
	var pushErr error
	for from := 0; from < len(p.changes) && pushErr == nil; from += chunk {
		to := min(from+chunk, len(p.changes))
		out, err := c.Apply(ctx, o.ShootID, resolution(o.Prefer), p.changes[from:to])
		if err != nil {
			pushErr = err
			break
		}
		for _, applied := range out.Applied {
			settle(st, p, applied, res)
		}
		for _, cf := range out.Conflicts {
			name := p.names[cf.AssetID]
			conflictedFiles[name] = true
			conflicts = append(conflicts, conflictsOf(name, cf.AssetID, cf.Local, cf.Remote)...)
		}
	}
	var kept []state.Conflict
	for _, old := range st.Conflicts {
		if !conflictedFiles[old.Filename] && !pushed(res, old.Filename) {
			kept = append(kept, old)
		}
	}
	st.Conflicts = append(kept, conflicts...)
	res.Conflicts = conflicts
	if err := st.Save(o.Dir); err != nil && pushErr == nil {
		pushErr = err
	}
	return res, pushErr
}

func pushed(res *PushResult, filename string) bool {
	for _, pl := range res.Planned {
		if pl.Filename == filename {
			return true
		}
	}
	return false
}

// settle records that the server took a change, and what the server holds now.
func settle(st *state.State, p *plan, applied api.ReviewState, res *PushResult) {
	name := p.names[applied.AssetID]
	var pl Planned
	for _, x := range res.Planned {
		if x.Filename == name {
			pl = x
		}
	}
	f := st.Files[name]
	f.AssetID, f.Version = applied.AssetID, applied.Version
	remoteWon := false
	if pl.Stars != nil {
		if applied.Stars == *pl.Stars {
			f.Stars = *pl.Stars
		} else {
			remoteWon = true
		}
	}
	if pl.Labels != nil {
		want := labelKey(*pl.Labels)
		if labelKey(applied.Labels) == want {
			f.Label = want
		} else {
			remoteWon = true
		}
	}
	st.Files[name] = f
	if remoteWon {
		res.RemoteKept = append(res.RemoteKept, name)
		return
	}
	res.Applied++
	delete(st.Pending, name)
}

func conflictsOf(name, assetID string, local map[string]any, remote api.ReviewState) []state.Conflict {
	var out []state.Conflict
	if v, ok := local["stars"]; ok {
		n, _ := v.(float64)
		out = append(out, state.Conflict{Filename: name, AssetID: assetID, Field: "rating",
			Local: describeStars(int(n)), Remote: describeStars(remote.Stars)})
	}
	if v, ok := local["labels"]; ok {
		var names []string
		if list, ok := v.([]any); ok {
			for _, x := range list {
				if s, ok := x.(string); ok {
					names = append(names, s)
				}
			}
		}
		out = append(out, state.Conflict{Filename: name, AssetID: assetID, Field: "labels",
			Local: describeLabel(labelKey(names)), Remote: describeLabel(labelKey(remote.Labels))})
	}
	return out
}
