// SPDX-License-Identifier: MIT

package config

import (
	"os"
	"path/filepath"
	"testing"
)

func TestSaveAndLoadKeepTheKeyPrivate(t *testing.T) {
	t.Setenv("SHOOTBOX_CONFIG", filepath.Join(t.TempDir(), "sub", "config.json"))
	t.Setenv("SHOOTBOX_SERVER", "")
	t.Setenv("SHOOTBOX_API_KEY", "")
	if c, err := Load(); err != nil || c != (Config{}) {
		t.Fatalf("%+v %v", c, err)
	}
	if err := Save(Config{Server: "https://pics.example.com", Key: "sbk_1"}); err != nil {
		t.Fatal(err)
	}
	p, _ := Path()
	if st, _ := os.Stat(p); st.Mode().Perm() != 0o600 {
		t.Fatalf("%v", st.Mode())
	}
	if st, _ := os.Stat(filepath.Dir(p)); st.Mode().Perm() != 0o700 {
		t.Fatalf("%v", st.Mode())
	}
	if c, _ := Load(); c.Key != "sbk_1" || c.Server != "https://pics.example.com" {
		t.Fatalf("%+v", c)
	}
	t.Setenv("SHOOTBOX_API_KEY", "sbk_env")
	t.Setenv("SHOOTBOX_SERVER", "https://other.example.com")
	if c, _ := Load(); c.Key != "sbk_env" || c.Server != "https://other.example.com" {
		t.Fatalf("%+v", c)
	}
	if err := Remove(); err != nil {
		t.Fatal(err)
	}
	if err := Remove(); err != nil {
		t.Fatal("removing twice should be fine")
	}
	entries, _ := os.ReadDir(filepath.Dir(p))
	if len(entries) != 0 {
		t.Fatalf("%d files left", len(entries))
	}
}

func TestADamagedFileIsReported(t *testing.T) {
	p := filepath.Join(t.TempDir(), "config.json")
	t.Setenv("SHOOTBOX_CONFIG", p)
	os.WriteFile(p, []byte("{nope"), 0o600)
	if _, err := Load(); err == nil {
		t.Fatal("expected an error")
	}
}
