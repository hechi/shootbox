// SPDX-License-Identifier: MIT

package syncer

import (
	"context"
	"fmt"
	"path/filepath"
	"slices"

	"github.com/shootbox/shootbox/cli/internal/api"
	"github.com/shootbox/shootbox/cli/internal/state"
	"github.com/shootbox/shootbox/cli/internal/xmp"
)

// PullOptions say what to pull and where to put it.
type PullOptions struct {
	ShootID string
	Server  string
	// Dir is the folder with the image files. Without it nothing is written and the pull only reports.
	Dir string
	// Since is empty for everything, "last" for what changed since the last pull, or a cursor.
	Since  string
	Filter api.PullFilter
	Match  Match
	Prefer string
	DryRun bool
}

// Written is a sidecar that was written, or would be.
type Written struct {
	Filename string   `json:"filename"`
	Sidecar  string   `json:"sidecar"`
	Fields   []string `json:"fields"`
}

// RenamedFile is a file that has another name on the server than it has here. The local file keeps its name.
type RenamedFile struct {
	Local  string `json:"local"`
	Server string `json:"server"`
}

// AmbiguousFile is a file name that fits several files.
type AmbiguousFile struct {
	Filename   string   `json:"filename"`
	Candidates []string `json:"candidates"`
}

// PullResult is what a pull did.
type PullResult struct {
	// Items is how many files the server reported. The next four count them by what they say.
	Items    int `json:"items"`
	Yes      int `json:"yes"`
	Hearts   int `json:"hearts"`
	Rated    int `json:"rated"`
	Labelled int `json:"labelled"`

	Written   []Written        `json:"written"`
	UpToDate  int              `json:"upToDate"`
	Missing   []string         `json:"missing"`
	Renamed   []RenamedFile    `json:"renamed"`
	Ambiguous []AmbiguousFile  `json:"ambiguous"`
	Conflicts []state.Conflict `json:"conflicts"`
	// Kept are files whose rating or label was changed here. They wait for a push.
	Kept   []string `json:"kept"`
	Errors []string `json:"errors"`
	Cursor string   `json:"cursor"`
	DryRun bool     `json:"dryRun"`
}

// Pull reads the effective review states of a shoot and writes ratings and color labels into the sidecars.
func Pull(ctx context.Context, c *api.Client, o PullOptions) (*PullResult, error) {
	st, err := state.Load(o.Dir, o.ShootID, o.Server)
	if err != nil {
		return nil, err
	}
	since := o.Since
	if since == "last" {
		since = st.Cursor
	}
	delta, err := c.Pull(ctx, o.ShootID, since, o.Filter)
	if err != nil {
		return nil, err
	}
	res := &PullResult{Items: len(delta.Items), Cursor: delta.NextCursor, DryRun: o.DryRun}
	for _, it := range delta.Items {
		if it.State.Flag != nil && *it.State.Flag == "yes" {
			res.Yes++
		}
		if it.State.Liked {
			res.Hearts++
		}
		if it.State.Stars > 0 {
			res.Rated++
		}
		if len(it.State.Labels) > 0 {
			res.Labelled++
		}
	}
	items := withPending(delta.Items, st, o.Filter)

	if o.Dir != "" {
		ix, err := Scan(o.Dir, o.Match)
		if err != nil {
			return nil, err
		}
		pend := map[string]state.Pending{}
		var conflicts []state.Conflict
		local := localNames(st)
		for _, it := range items {
			serverName := ""
			if name, ok := local[it.AssetID]; ok && name != it.Filename {
				// Renamed on the server: the state still knows the file under its local name.
				// The server repeats an item until the cursor moves on: say it once.
				known := st.Files[name].ServerName
				if known == "" {
					known = st.Pending[name].ServerName
				}
				if known != it.Filename {
					res.Renamed = append(res.Renamed, RenamedFile{Local: name, Server: it.Filename})
				}
				serverName = it.Filename
				it.Filename = name
			}
			p := pullOne(res, st, ix, it, o, &conflicts)
			if p != nil {
				p.ServerName = serverName
				pend[it.Filename] = *p
			}
			if f, ok := st.Files[it.Filename]; ok && f.AssetID == it.AssetID {
				f.ServerName = serverName
				st.Files[it.Filename] = f
			}
		}
		st.Pending = pend
		st.Conflicts = conflicts
		res.Conflicts = conflicts
	}
	if delta.NextCursor != "" {
		st.Cursor = delta.NextCursor
	}
	if !o.DryRun {
		if err := st.Save(o.Dir); err != nil {
			return res, err
		}
	}
	return res, nil
}

// localNames maps an asset id to the name the file has here, from the files in sync and the pending ones.
func localNames(st *state.State) map[string]string {
	out := map[string]string{}
	for name, p := range st.Pending {
		if p.AssetID != "" {
			out[p.AssetID] = name
		}
	}
	for name, f := range st.Files {
		if f.AssetID != "" {
			out[f.AssetID] = name
		}
	}
	return out
}

// withPending adds the files that could not be written last time to the ones the server reported now.
func withPending(items []api.DeltaItem, st *state.State, f api.PullFilter) []api.DeltaItem {
	seen := map[string]bool{}
	local := localNames(st)
	for _, it := range items {
		seen[it.Filename] = true
		if name, ok := local[it.AssetID]; ok {
			seen[name] = true // reported under its new name
		}
	}
	out := append([]api.DeltaItem(nil), items...)
	for _, name := range sortedKeys(st.Pending) {
		p := st.Pending[name]
		if seen[name] {
			continue
		}
		it := api.DeltaItem{AssetID: p.AssetID, Filename: p.Filename, State: api.ReviewState{
			AssetID: p.AssetID, Stars: p.Stars, Liked: p.Liked, Version: p.Version,
		}}
		it.State.Labels = labelNames(p.Label)
		if p.Flag != "" {
			fl := p.Flag
			it.State.Flag = &fl
		}
		if matches(it, f) {
			out = append(out, it)
		}
	}
	return out
}

func matches(it api.DeltaItem, f api.PullFilter) bool {
	if f.MinStars > 0 && it.State.Stars < f.MinStars {
		return false
	}
	if len(f.Labels) > 0 && !slices.ContainsFunc(it.State.Labels, func(l string) bool { return slices.Contains(f.Labels, l) }) {
		return false
	}
	if f.Flag != "" && (it.State.Flag == nil || *it.State.Flag != f.Flag) {
		return false
	}
	return true
}

func pending(it api.DeltaItem, reason string) *state.Pending {
	p := &state.Pending{
		AssetID: it.AssetID, Filename: it.Filename, Stars: it.State.Stars, Liked: it.State.Liked,
		Version: it.State.Version, Reason: reason,
	}
	p.Label = labelKey(it.State.Labels)
	if it.State.Flag != nil {
		p.Flag = *it.State.Flag
	}
	return p
}

// pullOne handles one file. It returns what to look at again next time, or nil.
func pullOne(res *PullResult, st *state.State, ix *Index, it api.DeltaItem, o PullOptions, conflicts *[]state.Conflict) *state.Pending {
	path, found, candidates := ix.Find(it.Filename)
	switch found {
	case Missing:
		res.Missing = append(res.Missing, it.Filename)
		return pending(it, "missing")
	case Ambiguous:
		rel := make([]string, len(candidates))
		for i, c := range candidates {
			rel[i], _ = filepath.Rel(o.Dir, c)
		}
		res.Ambiguous = append(res.Ambiguous, AmbiguousFile{it.Filename, rel})
		return pending(it, "ambiguous")
	}
	sidecar := xmp.SidecarPath(path)
	info, err := xmp.Read(sidecar)
	if err != nil {
		res.Errors = append(res.Errors, fmt.Sprintf("%s: %v", it.Filename, err))
		return pending(it, "error")
	}
	base := st.Files[it.Filename]
	remoteLabel := labelKey(it.State.Labels)
	local, localLbl := localStars(info), localLabel(info)

	ratingOut, ratingBase := merge(local, base.Stars, it.State.Stars, it.State.Stars > 0, o.Prefer)
	labelOut, labelBase := merge(localLbl, base.Label, remoteLabel, remoteLabel != "", o.Prefer)

	var e xmp.Edit
	var fields []string
	if ratingOut == write {
		r := it.State.Stars
		e.Rating = &r
		fields = append(fields, "rating")
	}
	if labelOut == write {
		var l []int
		for _, name := range labelNames(remoteLabel) {
			if idx, ok := xmp.LabelIndex(name); ok {
				l = append(l, idx)
			}
		}
		e.Labels = &l
		fields = append(fields, "labels")
	}
	conflicted := false
	if ratingOut == conflict {
		conflicted = true
		*conflicts = append(*conflicts, state.Conflict{Filename: it.Filename, AssetID: it.AssetID, Field: "rating",
			Local: describeStars(local), Remote: describeStars(it.State.Stars)})
	}
	if labelOut == conflict {
		conflicted = true
		*conflicts = append(*conflicts, state.Conflict{Filename: it.Filename, AssetID: it.AssetID, Field: "labels",
			Local: describeLabel(localLbl), Remote: describeLabel(remoteLabel)})
	}
	if ratingOut == keep && local != ratingBase || labelOut == keep && localLbl != labelBase {
		res.Kept = append(res.Kept, it.Filename) // changed here, waits for the next push
	}

	if len(fields) > 0 {
		if !o.DryRun {
			if _, err := xmp.Write(sidecar, e); err != nil {
				res.Errors = append(res.Errors, fmt.Sprintf("%s: %v", it.Filename, err))
				return pending(it, "error")
			}
		}
		rel, _ := filepath.Rel(o.Dir, sidecar)
		res.Written = append(res.Written, Written{it.Filename, rel, fields})
	} else if !conflicted {
		res.UpToDate++
	}

	file := state.File{AssetID: it.AssetID, Version: it.State.Version, Stars: ratingBase, Label: labelBase}
	if conflicted {
		file.Version = base.Version // a push must still see the difference
	}
	st.Files[it.Filename] = file
	if conflicted {
		return pending(it, "conflict")
	}
	return nil
}
