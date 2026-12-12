// SPDX-License-Identifier: MIT

// Package config keeps the server address and the API key of the person using the CLI.
package config

import (
	"encoding/json"
	"errors"
	"fmt"
	"os"
	"path/filepath"
)

// Config is what login saves.
type Config struct {
	Server string `json:"server"`
	Key    string `json:"key"`
}

// Path is where the configuration lives. SHOOTBOX_CONFIG overrides it.
func Path() (string, error) {
	if p := os.Getenv("SHOOTBOX_CONFIG"); p != "" {
		return p, nil
	}
	dir, err := os.UserConfigDir()
	if err != nil {
		return "", fmt.Errorf("cannot find a place for the configuration: %w", err)
	}
	return filepath.Join(dir, "shootbox", "config.json"), nil
}

// Load reads the saved configuration. SHOOTBOX_SERVER and SHOOTBOX_API_KEY take precedence over the file.
func Load() (Config, error) {
	var c Config
	path, err := Path()
	if err != nil {
		return c, err
	}
	data, err := os.ReadFile(path)
	switch {
	case err == nil:
		if err := json.Unmarshal(data, &c); err != nil {
			return c, fmt.Errorf("%s is not valid: %w", path, err)
		}
	case !errors.Is(err, os.ErrNotExist):
		return c, err
	}
	if v := os.Getenv("SHOOTBOX_SERVER"); v != "" {
		c.Server = v
	}
	if v := os.Getenv("SHOOTBOX_API_KEY"); v != "" {
		c.Key = v
	}
	return c, nil
}

// Save writes the configuration so that only its owner can read it.
func Save(c Config) error {
	path, err := Path()
	if err != nil {
		return err
	}
	if err := os.MkdirAll(filepath.Dir(path), 0o700); err != nil {
		return err
	}
	data, err := json.MarshalIndent(c, "", "  ")
	if err != nil {
		return err
	}
	tmp, err := os.CreateTemp(filepath.Dir(path), ".config-*")
	if err != nil {
		return err
	}
	defer os.Remove(tmp.Name())
	if err := tmp.Chmod(0o600); err != nil {
		tmp.Close()
		return err
	}
	if _, err := tmp.Write(data); err != nil {
		tmp.Close()
		return err
	}
	if err := tmp.Close(); err != nil {
		return err
	}
	return os.Rename(tmp.Name(), path)
}

// Remove deletes the saved configuration. It is fine if there is none.
func Remove() error {
	path, err := Path()
	if err != nil {
		return err
	}
	if err := os.Remove(path); err != nil && !errors.Is(err, os.ErrNotExist) {
		return err
	}
	return nil
}
