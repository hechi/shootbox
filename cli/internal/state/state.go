// SPDX-License-Identifier: MIT

// Package state remembers what the last pull and push left on this computer, so the next one can tell what
// changed here and what changed on the server.
package state

import (
	"encoding/json"
	"errors"
	"fmt"
	"os"
	"path/filepath"
)

// File is what was last in sync for one file. Stars 0 and an empty Label mean "nothing". Label is the set of color
// labels as one text, "red,blue" (see xmp.Key). Files written before there could be several hold one name.
type File struct {
	AssetID string `json:"assetId"`
	// Version is the team's version of the file's review state, to send as baseVersion when pushing.
	Version int64  `json:"version"`
	Stars   int    `json:"stars"`
	Label   string `json:"label"`
	// ServerName is the name the server had at the last pull, when it differs from the local one (a rename).
	ServerName string `json:"serverName,omitempty"`
}

// Value is a rating or a label on one side of a conflict. Exactly one of the fields is set.
type Value struct {
	Stars *int    `json:"stars,omitempty"`
	Label *string `json:"label,omitempty"`
}

// Conflict is a file whose rating or label was changed here and on the server.
type Conflict struct {
	Filename string `json:"filename"`
	AssetID  string `json:"assetId"`
	Field    string `json:"field"` // rating or label
	Local    string `json:"local"` // as text, for people
	Remote   string `json:"remote"`
}

// Pending is something the server said that could not be written yet, because the file is not here, is not clear,
// or is in conflict. It is looked at again by the next pull.
type Pending struct {
	AssetID  string `json:"assetId"`
	Filename string `json:"filename"`
	Stars    int    `json:"stars"`
	Label    string `json:"label"`
	Flag     string `json:"flag"`
	Liked    bool   `json:"liked"`
	Version  int64  `json:"version"`
	Reason   string `json:"reason"`
	// ServerName is as in File.
	ServerName string `json:"serverName,omitempty"`
}

// State is kept per shoot and per folder.
type State struct {
	Shoot     string             `json:"shoot"`
	Server    string             `json:"server"`
	Cursor    string             `json:"cursor,omitempty"`
	Files     map[string]File    `json:"files"`
	Pending   map[string]Pending `json:"pending,omitempty"`
	Conflicts []Conflict         `json:"conflicts,omitempty"`
}

// Dir is where the state of a folder lives. Without a folder it lives in the user's cache.
func Dir(folder string) (string, error) {
	if folder != "" {
		return filepath.Join(folder, ".shootbox"), nil
	}
	cache, err := os.UserCacheDir()
	if err != nil {
		return "", fmt.Errorf("cannot find a place for the state: %w", err)
	}
	return filepath.Join(cache, "shootbox"), nil
}

func path(folder, shootID string) (string, error) {
	dir, err := Dir(folder)
	if err != nil {
		return "", err
	}
	return filepath.Join(dir, shootID+".json"), nil
}

// Load reads the state of a shoot in a folder. There is an empty one if nothing was saved yet.
func Load(folder, shootID, server string) (*State, error) {
	p, err := path(folder, shootID)
	if err != nil {
		return nil, err
	}
	s := &State{Shoot: shootID, Server: server, Files: map[string]File{}}
	data, err := os.ReadFile(p)
	if errors.Is(err, os.ErrNotExist) {
		return s, nil
	}
	if err != nil {
		return nil, err
	}
	if err := json.Unmarshal(data, s); err != nil {
		return nil, fmt.Errorf("%s is damaged (%w). Delete it to start over", p, err)
	}
	if s.Files == nil {
		s.Files = map[string]File{}
	}
	if s.Shoot != shootID {
		return nil, fmt.Errorf("%s belongs to another shoot", p)
	}
	if s.Server != "" && server != "" && s.Server != server {
		return nil, fmt.Errorf("%s was made with another server (%s)", p, s.Server)
	}
	s.Server = server
	return s, nil
}

// Save writes the state in one step.
func (s *State) Save(folder string) error {
	p, err := path(folder, s.Shoot)
	if err != nil {
		return err
	}
	if err := os.MkdirAll(filepath.Dir(p), 0o755); err != nil {
		return err
	}
	data, err := json.MarshalIndent(s, "", "  ")
	if err != nil {
		return err
	}
	tmp, err := os.CreateTemp(filepath.Dir(p), ".state-*")
	if err != nil {
		return err
	}
	defer os.Remove(tmp.Name())
	if _, err := tmp.Write(data); err != nil {
		tmp.Close()
		return err
	}
	if err := tmp.Close(); err != nil {
		return err
	}
	return os.Rename(tmp.Name(), p)
}
