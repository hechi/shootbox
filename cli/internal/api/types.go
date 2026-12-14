// SPDX-License-Identifier: MIT

package api

import (
	"context"
	"net/url"
	"strconv"
	"strings"
)

// Shoot is a shoot as listed by the server.
type Shoot struct {
	ID         string `json:"id"`
	Name       string `json:"name"`
	ClientName string `json:"clientName"`
	Status     string `json:"status"`
	AssetCount int64  `json:"assetCount"`
}

// Asset is a photo or clip of a shoot.
type Asset struct {
	ID              string `json:"id"`
	Filename        string `json:"filename"`
	Kind            string `json:"kind"`
	State           string `json:"state"`
	CurrentRevision int    `json:"currentRevision"`
}

// ReviewState is the review state of one asset. Labels is empty and Flag is nil when not set.
type ReviewState struct {
	AssetID   string   `json:"assetId"`
	Stars     int      `json:"stars"`
	Labels    []string `json:"labels"`
	Flag      *string  `json:"flag"`
	Liked     bool     `json:"liked"`
	Version   int64    `json:"version"`
	UpdatedAt string   `json:"updatedAt"`
	UpdatedBy string   `json:"updatedBy"`
}

// DeltaItem is a marked asset in a pull, with its file name so files can be matched.
type DeltaItem struct {
	AssetID     string      `json:"assetId"`
	Filename    string      `json:"filename"`
	ContentHash string      `json:"contentHash"`
	State       ReviewState `json:"state"`
}

// Delta is one page of a pull.
type Delta struct {
	Items      []DeltaItem `json:"items"`
	NextCursor string      `json:"nextCursor"`
}

// PullFilter limits a pull to what is wanted. Zero values leave a filter off.
type PullFilter struct {
	MinStars int
	// Labels are color labels. A file with any of them matches.
	Labels []string
	Flag   string
}

// Pull reads the effective review states of a shoot that changed since the cursor.
func (c *Client) Pull(ctx context.Context, shootID, since string, f PullFilter) (*Delta, error) {
	q := url.Values{}
	if since != "" {
		q.Set("since", since)
	}
	if f.MinStars > 0 {
		q.Set("minStars", strconv.Itoa(f.MinStars))
	}
	if len(f.Labels) > 0 {
		q.Set("labels", strings.Join(f.Labels, ","))
	}
	if f.Flag != "" {
		q.Set("flag", f.Flag)
	}
	var d Delta
	if err := c.Do(ctx, "GET", "/shoots/"+shootID+"/reviews", q, nil, &d); err != nil {
		return nil, err
	}
	return &d, nil
}

// Change is one change for apply. Fields that are left out stay as they are, a null flag or an empty list of labels clears it.
type Change map[string]any

// ApplyResult is what the server did with a push.
type ApplyResult struct {
	Applied   []ReviewState `json:"applied"`
	Conflicts []struct {
		AssetID string         `json:"assetId"`
		Local   map[string]any `json:"local"`
		Remote  ReviewState    `json:"remote"`
	} `json:"conflicts"`
}

// Apply pushes changes. resolution is report, prefer-local or prefer-remote.
func (c *Client) Apply(ctx context.Context, shootID, resolution string, changes []Change) (*ApplyResult, error) {
	var r ApplyResult
	body := map[string]any{"resolution": resolution, "changes": changes}
	if err := c.Do(ctx, "POST", "/shoots/"+shootID+"/reviews:apply", nil, body, &r); err != nil {
		return nil, err
	}
	return &r, nil
}

// Shoots lists all shoots the key may see.
func (c *Client) Shoots(ctx context.Context) ([]Shoot, error) {
	var all []Shoot
	cursor := ""
	for page := 0; page < 100; page++ {
		q := url.Values{"limit": {"200"}}
		if cursor != "" {
			q.Set("cursor", cursor)
		}
		var p struct {
			Items      []Shoot `json:"items"`
			NextCursor string  `json:"nextCursor"`
		}
		if err := c.Do(ctx, "GET", "/shoots", q, nil, &p); err != nil {
			return nil, err
		}
		all = append(all, p.Items...)
		if p.NextCursor == "" {
			break
		}
		cursor = p.NextCursor
	}
	return all, nil
}

// Assets lists all assets of a shoot.
func (c *Client) Assets(ctx context.Context, shootID string) ([]Asset, error) {
	var all []Asset
	cursor := ""
	for page := 0; page < 1000; page++ {
		q := url.Values{"limit": {"200"}}
		if cursor != "" {
			q.Set("cursor", cursor)
		}
		var p struct {
			Items      []Asset `json:"items"`
			NextCursor string  `json:"nextCursor"`
		}
		if err := c.Do(ctx, "GET", "/shoots/"+shootID+"/assets", q, nil, &p); err != nil {
			return nil, err
		}
		all = append(all, p.Items...)
		if p.NextCursor == "" {
			break
		}
		cursor = p.NextCursor
	}
	return all, nil
}

// Me checks that the key works and returns the name of its owner.
func (c *Client) Me(ctx context.Context) (string, error) {
	var u struct {
		DisplayName string `json:"displayName"`
	}
	err := c.Do(ctx, "GET", "/me", nil, nil, &u)
	return u.DisplayName, err
}
