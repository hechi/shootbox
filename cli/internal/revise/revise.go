// SPDX-License-Identifier: MIT

// Package revise uploads edited files as new revisions of files that are already in a shoot.
package revise

import (
	"context"
	"crypto/sha256"
	"encoding/hex"
	"errors"
	"fmt"
	"io"
	"net/url"
	"os"
	"path/filepath"
	"strings"
	"time"

	"github.com/shootbox/shootbox/cli/internal/api"
	"github.com/shootbox/shootbox/cli/internal/syncer"
)

// Options say what to upload and how the revision is described.
type Options struct {
	ShootID string
	Files   []string
	// Asset is the name of the file on the server, for a single file whose name is different.
	Asset string
	Match syncer.Match
	Label string
	Note  string
	// NoNotify keeps the clients from being told, Hidden keeps the revision from them.
	NoNotify bool
	Hidden   bool
	// Resolves are comments this revision answers.
	Resolves []string
	DryRun   bool
	// Progress is told about each part that was sent.
	Progress func(file string, part, parts int)
	// Retries is how often a part is sent again after a failure. The default is 3.
	Retries int
}

// Result is a file that became a revision.
type Result struct {
	File     string `json:"file"`
	Asset    string `json:"asset"`
	Revision int    `json:"revision"`
	Parts    int    `json:"parts"`
	Bytes    int64  `json:"bytes"`
	DryRun   bool   `json:"dryRun"`
}

var contentTypes = map[string]string{
	".jpg": "image/jpeg", ".jpeg": "image/jpeg", ".png": "image/png", ".tif": "image/tiff", ".tiff": "image/tiff",
	".mp4": "video/mp4", ".mov": "video/quicktime",
}

// ContentType is the type to declare for a file, from its extension. The server looks at the content anyway.
func ContentType(name string) (string, bool) {
	t, ok := contentTypes[strings.ToLower(filepath.Ext(name))]
	return t, ok
}

type target struct {
	path  string
	asset api.Asset
	size  int64
	sha   string
	typ   string
}

// Revise uploads each file as a new revision. Everything is checked first, so a wrong file name stops the
// whole run before anything is sent.
func Revise(ctx context.Context, c *api.Client, o Options) ([]Result, error) {
	if len(o.Files) == 0 {
		return nil, errors.New("name the files to upload")
	}
	if o.Asset != "" && len(o.Files) != 1 {
		return nil, errors.New("--asset works with one file")
	}
	assets, err := c.Assets(ctx, o.ShootID)
	if err != nil {
		return nil, err
	}
	targets, err := plan(o, assets)
	if err != nil {
		return nil, err
	}
	var results []Result
	for _, t := range targets {
		r, err := upload(ctx, c, o, t)
		if err != nil {
			return results, fmt.Errorf("%s: %w", filepath.Base(t.path), err)
		}
		results = append(results, r)
	}
	return results, nil
}

func plan(o Options, assets []api.Asset) ([]target, error) {
	byName, byStem := map[string][]api.Asset{}, map[string][]api.Asset{}
	for _, a := range assets {
		n := strings.ToLower(a.Filename)
		byName[n] = append(byName[n], a)
		stem := strings.TrimSuffix(n, filepath.Ext(n))
		byStem[stem] = append(byStem[stem], a)
	}
	var out []target
	var problems []string
	used := map[string]string{}
	for _, f := range o.Files {
		info, err := os.Stat(f)
		if err != nil || !info.Mode().IsRegular() {
			problems = append(problems, fmt.Sprintf("%s: not a file I can read", f))
			continue
		}
		typ, ok := ContentType(f)
		if !ok {
			problems = append(problems, fmt.Sprintf("%s: only jpg, png, tiff, mp4 and mov can be uploaded", f))
			continue
		}
		name := filepath.Base(f)
		if o.Asset != "" {
			name = o.Asset
		}
		lower := strings.ToLower(name)
		found := byName[lower]
		if len(found) == 0 && o.Match == syncer.ByStem && o.Asset == "" {
			found = byStem[strings.TrimSuffix(lower, filepath.Ext(lower))]
		}
		switch len(found) {
		case 0:
			problems = append(problems, fmt.Sprintf("%s: no file of that name in the shoot (use --asset NAME or --match stem)", f))
			continue
		case 1:
		default:
			problems = append(problems, fmt.Sprintf("%s: %d files in the shoot fit (use --asset NAME)", f, len(found)))
			continue
		}
		if other, dup := used[found[0].ID]; dup {
			problems = append(problems, fmt.Sprintf("%s and %s are for the same file (%s)", other, f, found[0].Filename))
			continue
		}
		used[found[0].ID] = f
		out = append(out, target{path: f, asset: found[0], size: info.Size(), typ: typ})
	}
	if len(problems) > 0 {
		return nil, errors.New(strings.Join(problems, "\n"))
	}
	return out, nil
}

func checksum(path string) (string, error) {
	f, err := os.Open(path)
	if err != nil {
		return "", err
	}
	defer f.Close()
	h := sha256.New()
	if _, err := io.Copy(h, f); err != nil {
		return "", err
	}
	return hex.EncodeToString(h.Sum(nil)), nil
}

type started struct {
	Revision struct {
		Number int `json:"number"`
	} `json:"revision"`
	Upload struct {
		ID            string `json:"id"`
		PartSize      int64  `json:"partSize"`
		ReceivedParts []int  `json:"receivedParts"`
	} `json:"upload"`
}

func upload(ctx context.Context, c *api.Client, o Options, t target) (Result, error) {
	res := Result{File: t.path, Asset: t.asset.Filename, Bytes: t.size, DryRun: o.DryRun}
	if o.DryRun {
		return res, nil
	}
	sum, err := checksum(t.path)
	if err != nil {
		return res, err
	}
	body := map[string]any{
		"notifyClient":    !o.NoNotify,
		"visibleToClient": !o.Hidden,
		"upload": map[string]any{
			"filename": filepath.Base(t.path), "size": t.size, "contentType": t.typ, "sha256": sum,
		},
	}
	if o.Label != "" {
		body["label"] = o.Label
	}
	if o.Note != "" {
		body["note"] = o.Note
	}
	if len(o.Resolves) > 0 {
		body["resolvesCommentIds"] = o.Resolves
	}
	var s started
	if err := c.Do(ctx, "POST", "/assets/"+url.PathEscape(t.asset.ID)+"/revisions", nil, body, &s); err != nil {
		return res, err
	}
	res.Revision = s.Revision.Number
	parts, err := send(ctx, c, o, t, s)
	res.Parts = parts
	if err != nil {
		return res, err
	}
	if err := c.Do(ctx, "POST", "/uploads/"+url.PathEscape(s.Upload.ID)+"/complete", nil, nil, nil); err != nil {
		return res, err
	}
	return res, nil
}

func send(ctx context.Context, c *api.Client, o Options, t target, s started) (int, error) {
	f, err := os.Open(t.path)
	if err != nil {
		return 0, err
	}
	defer f.Close()
	size := s.Upload.PartSize
	if size <= 0 {
		return 0, errors.New("the server gave no part size")
	}
	total := int((t.size + size - 1) / size)
	have := map[int]bool{}
	for _, n := range s.Upload.ReceivedParts {
		have[n] = true
	}
	retries := o.Retries
	if retries <= 0 {
		retries = 3
	}
	buf := make([]byte, size)
	for n := 1; n <= total; n++ {
		read, err := io.ReadFull(f, buf)
		if err != nil && !errors.Is(err, io.ErrUnexpectedEOF) && !errors.Is(err, io.EOF) {
			return n - 1, err
		}
		if have[n] {
			continue
		}
		var lastErr error
		for attempt := 0; attempt <= retries; attempt++ {
			if attempt > 0 {
				select {
				case <-ctx.Done():
					return n - 1, ctx.Err()
				case <-time.After(time.Duration(attempt) * 200 * time.Millisecond):
				}
			}
			lastErr = c.Put(ctx, fmt.Sprintf("/uploads/%s/parts/%d", url.PathEscape(s.Upload.ID), n), buf[:read], nil)
			if lastErr == nil || !retryable(lastErr) {
				break
			}
		}
		if lastErr != nil {
			return n - 1, fmt.Errorf("part %d of %d: %w", n, total, lastErr)
		}
		if o.Progress != nil {
			o.Progress(filepath.Base(t.path), n, total)
		}
	}
	return total, nil
}

// retryable says whether sending a part again can help: a lost connection or a server that is busy.
func retryable(err error) bool {
	var e *api.Error
	if errors.As(err, &e) {
		return e.Status >= 500 || e.Status == 429
	}
	return true
}
