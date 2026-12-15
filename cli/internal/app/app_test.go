// SPDX-License-Identifier: MIT

package app

import (
	"bytes"
	"context"
	"encoding/json"
	"os"
	"path/filepath"
	"strings"
	"testing"

	"github.com/shootbox/shootbox/cli/internal/config"
	"github.com/shootbox/shootbox/cli/internal/testserver"
	"github.com/shootbox/shootbox/cli/internal/xmp"
)

type cli struct {
	t   *testing.T
	srv *testserver.Server
	dir string
}

func newCLI(t *testing.T) *cli {
	t.Helper()
	srv := testserver.New("Summer campaign")
	t.Cleanup(srv.Close)
	t.Setenv("SHOOTBOX_CONFIG", filepath.Join(t.TempDir(), "config.json"))
	t.Setenv("SHOOTBOX_SERVER", "")
	t.Setenv("SHOOTBOX_API_KEY", "")
	t.Setenv("XDG_CACHE_HOME", t.TempDir())
	return &cli{t: t, srv: srv, dir: t.TempDir()}
}

func (c *cli) run(stdin string, args ...string) (code int, out, errOut string) {
	c.t.Helper()
	var o, e bytes.Buffer
	app := New(IO{In: strings.NewReader(stdin), Out: &o, Err: &e})
	code = app.Run(context.Background(), args)
	return code, o.String(), e.String()
}

func (c *cli) login() {
	c.t.Helper()
	if code, out, errOut := c.run(testserver.Key+"\n", "login", "--server", c.srv.URL, "--key-stdin"); code != 0 {
		c.t.Fatalf("%d %s %s", code, out, errOut)
	}
}

func (c *cli) file(name string) string {
	c.t.Helper()
	p := filepath.Join(c.dir, name)
	if err := os.WriteFile(p, []byte("image"), 0o644); err != nil {
		c.t.Fatal(err)
	}
	return p
}

func TestLoginSavesTheConfigurationForOwnerOnly(t *testing.T) {
	c := newCLI(t)
	code, out, errOut := c.run(testserver.Key+"\n", "login", "--server", c.srv.URL, "--key-stdin")
	if code != 0 || !strings.Contains(out, "as Han Solo") {
		t.Fatalf("%d %q %q", code, out, errOut)
	}
	path, _ := config.Path()
	st, err := os.Stat(path)
	if err != nil || st.Mode().Perm() != 0o600 {
		t.Fatalf("%v %v", st, err)
	}
	cfg, _ := config.Load()
	if cfg.Server != c.srv.URL || cfg.Key != testserver.Key {
		t.Fatalf("%+v", cfg)
	}
	if strings.Contains(out+errOut, testserver.Key) {
		t.Fatal("the key was printed")
	}
}

func TestLoginAsksForTheKeyAndChecksIt(t *testing.T) {
	c := newCLI(t)
	code, _, errOut := c.run("sbk_wrong\n", "login", "--server", c.srv.URL)
	if code != ExitFailure || !strings.Contains(errOut, "API key") {
		t.Fatalf("%d %q", code, errOut)
	}
	if p, _ := config.Path(); fileExists(p) {
		t.Fatal("a wrong key was saved")
	}
	if code, _, errOut := c.run("not-a-key\n", "login", "--server", c.srv.URL); code != ExitUsage || !strings.Contains(errOut, "sbk_") {
		t.Fatalf("%d %q", code, errOut)
	}
	if code, _, _ := c.run("", "login"); code != ExitUsage {
		t.Fatalf("no server: %d", code)
	}
	if code, out, _ := c.run(testserver.Key+"\n", "login", "--server", c.srv.URL); code != 0 || !strings.Contains(out, "Logged in") {
		t.Fatalf("%d %q", code, out)
	}
}

func TestLoginKeyFromTheEnvironment(t *testing.T) {
	c := newCLI(t)
	t.Setenv("SHOOTBOX_API_KEY", testserver.Key)
	if code, _, errOut := c.run("", "login", "--server", c.srv.URL); code != 0 {
		t.Fatalf("%d %q", code, errOut)
	}
}

func fileExists(p string) bool {
	_, err := os.Stat(p)
	return err == nil
}

func TestLogoutForgetsTheKey(t *testing.T) {
	c := newCLI(t)
	c.login()
	if code, _, _ := c.run("", "logout"); code != 0 {
		t.Fatal(code)
	}
	if code, _, errOut := c.run("", "shoots"); code != ExitFailure || !strings.Contains(errOut, "shootbox login") {
		t.Fatalf("%d %q", code, errOut)
	}
	if code, _, _ := c.run("", "logout"); code != 0 {
		t.Fatal("logging out twice should be fine")
	}
}

func TestWithoutLoginTheCommandsSayWhatToDo(t *testing.T) {
	c := newCLI(t)
	for _, args := range [][]string{{"shoots"}, {"pull", "summer-campaign"}, {"push", "x", "--from", "."}, {"conflicts", "x"}} {
		code, _, errOut := c.run("", args...)
		if code != ExitFailure || !strings.Contains(errOut, "not logged in") {
			t.Fatalf("%v: %d %q", args, code, errOut)
		}
	}
}

func TestEnvironmentWinsOverTheSavedFile(t *testing.T) {
	c := newCLI(t)
	c.login()
	t.Setenv("SHOOTBOX_API_KEY", "sbk_other")
	code, _, errOut := c.run("", "shoots")
	if code != ExitFailure || !strings.Contains(errOut, "did not accept the API key") {
		t.Fatalf("%d %q", code, errOut)
	}
}

func TestShootsListsWithSlugs(t *testing.T) {
	c := newCLI(t)
	c.login()
	c.srv.Add("IMG_1.jpg")
	code, out, _ := c.run("", "shoots")
	if code != 0 || !strings.Contains(out, "summer-campaign") || !strings.Contains(out, "1 files") || !strings.Contains(out, c.srv.ShootID) {
		t.Fatalf("%d %q", code, out)
	}
	code, out, _ = c.run("", "shoots", "--json")
	var list []map[string]any
	if code != 0 || json.Unmarshal([]byte(out), &list) != nil || list[0]["slug"] != "summer-campaign" || list[0]["files"] != float64(1) {
		t.Fatalf("%d %q", code, out)
	}
}

func TestSlugs(t *testing.T) {
	for in, want := range map[string]string{
		"Summer campaign":      "summer-campaign",
		"  Skywalker wedding ": "skywalker-wedding",
		"Food truck festival!": "food-truck-festival",
		"Café  Müller / 2026":  "café-müller-2026",
		"---":                  "",
	} {
		if got := Slug(in); got != want {
			t.Errorf("%q: %q", in, got)
		}
	}
}

func TestShootCanBeNamedBySlugNameOrId(t *testing.T) {
	c := newCLI(t)
	c.login()
	for _, ref := range []string{"summer-campaign", "Summer campaign", "SUMMER-CAMPAIGN", "summer campaign", c.srv.ShootID} {
		if code, out, errOut := c.run("", "pull", ref); code != 0 || !strings.Contains(out, "Summer campaign") {
			t.Fatalf("%s: %d %q %q", ref, code, out, errOut)
		}
	}
	code, _, errOut := c.run("", "pull", "autumn-lookbook")
	if code != ExitFailure || !strings.Contains(errOut, "no shoot called") || !strings.Contains(errOut, "summer-campaign") {
		t.Fatalf("%d %q", code, errOut)
	}
	if code, _, errOut := c.run("", "pull", "00000000-0000-4000-8000-0000000000ff"); code != ExitFailure || !strings.Contains(errOut, "no shoot with the id") {
		t.Fatalf("%d %q", code, errOut)
	}
}

func TestPullTakesSeveralColorsAndWritesAllLabelsOfAFile(t *testing.T) {
	c := newCLI(t)
	c.login()
	a, b := c.srv.Add("IMG_1.jpg"), c.srv.Add("IMG_2.jpg")
	c.file("IMG_1.jpg")
	c.file("IMG_2.jpg")
	c.srv.Mark(a, 4, "red,blue", "", false, true)
	c.srv.Mark(b, 3, "green", "", false, true)
	// any of the colors: IMG_1 has blue, IMG_2 has neither
	code, out, errOut := c.run("", "pull", "summer-campaign", "--into", c.dir, "--label", "Blue,purple")
	if code != 0 || errOut != "" || !strings.Contains(out, "1 file updated") || !strings.Contains(out, "IMG_1.jpg: rating and labels") {
		t.Fatalf("%d %q %q", code, out, errOut)
	}
	info, _ := xmp.Read(filepath.Join(c.dir, "IMG_1.jpg.xmp"))
	if len(info.Labels) != 2 || info.Labels[0] != 0 || info.Labels[1] != 3 {
		t.Fatalf("%+v", info)
	}
	if _, err := os.Stat(filepath.Join(c.dir, "IMG_2.jpg.xmp")); err == nil {
		t.Fatal("a file that does not match was written")
	}
	// a push from the folder says what it would send
	e := []int{0, 2, 3}
	if _, err := xmp.Write(filepath.Join(c.dir, "IMG_1.jpg.xmp"), xmp.Edit{Labels: &e}); err != nil {
		t.Fatal(err)
	}
	code, out, _ = c.run("", "push", "summer-campaign", "--from", c.dir, "--dry-run")
	if code != 0 || !strings.Contains(out, "IMG_1.jpg: labels red, green, blue") {
		t.Fatalf("%d %q", code, out)
	}
}

func TestPullReportsWithoutAFolder(t *testing.T) {
	c := newCLI(t)
	c.login()
	a, b := c.srv.Add("IMG_1.jpg"), c.srv.Add("IMG_2.jpg")
	c.srv.Mark(a, 4, "green", "yes", true, true)
	c.srv.Mark(b, 0, "", "yes", false, true)
	code, out, _ := c.run("", "pull", "summer-campaign")
	if code != 0 || !strings.Contains(out, "2 files reported. 2 yes, 1 heart, 1 rated, 1 with a color label.") || !strings.Contains(out, "--into") {
		t.Fatalf("%d %q", code, out)
	}
	c.srv.Mark(b, 3, "", "yes", false, true)
	code, out, _ = c.run("", "pull", "summer-campaign", "--since", "last")
	if code != 0 || !strings.Contains(out, "1 file reported") {
		t.Fatalf("%d %q", code, out)
	}
}

func TestPullWritesSidecarsAndTellsWhatHappened(t *testing.T) {
	c := newCLI(t)
	c.login()
	a, b := c.srv.Add("IMG_1.jpg"), c.srv.Add("IMG_2.jpg")
	c.srv.Add("IMG_3.jpg")
	c.file("IMG_1.jpg")
	c.file("IMG_2.jpg")
	c.srv.Mark(a, 4, "green", "yes", true, true)
	c.srv.Mark(b, 5, "", "", false, true)
	code, out, errOut := c.run("", "pull", "summer-campaign", "--into", c.dir, "--min-stars", "4")
	if code != 0 || errOut != "" {
		t.Fatalf("%d %q %q", code, out, errOut)
	}
	for _, want := range []string{"Summer campaign: 2 files updated.", "IMG_1.jpg: rating and label", "IMG_2.jpg: rating", "reload the sidecar files"} {
		if !strings.Contains(out, want) {
			t.Fatalf("%q is missing from:\n%s", want, out)
		}
	}
	info, _ := xmp.Read(filepath.Join(c.dir, "IMG_1.jpg.xmp"))
	if info.Rating == nil || *info.Rating != 4 || len(info.Labels) != 1 || info.Labels[0] != 2 {
		t.Fatalf("%+v", info)
	}
	// the same again: nothing to write
	code, out, _ = c.run("", "pull", "summer-campaign", "--into", c.dir)
	if code != 0 || !strings.Contains(out, "0 files updated") || !strings.Contains(out, "2 files are already up to date") {
		t.Fatalf("%d %q", code, out)
	}
}

func TestPullSaysWhenAFileWasRenamedOnTheServer(t *testing.T) {
	c := newCLI(t)
	c.login()
	a := c.srv.Add("IMG_0401.jpg")
	c.file("IMG_0401.jpg")
	c.srv.Mark(a, 3, "", "", false, true)
	if code, out, errOut := c.run("", "pull", "summer-campaign", "--into", c.dir); code != 0 {
		t.Fatalf("%d %q %q", code, out, errOut)
	}
	c.srv.Rename(a, "pier.jpg")
	c.srv.Mark(a, 5, "", "", false, true)
	code, out, errOut := c.run("", "pull", "summer-campaign", "--into", c.dir, "--since", "last")
	want := "IMG_0401.jpg is now called pier.jpg on the server; the local file keeps its name."
	if code != 0 || errOut != "" || !strings.Contains(out, want) || !strings.Contains(out, "IMG_0401.jpg: rating") {
		t.Fatalf("%d %q %q", code, out, errOut)
	}
	info, _ := xmp.Read(filepath.Join(c.dir, "IMG_0401.jpg.xmp"))
	if info.Rating == nil || *info.Rating != 5 || fileExists(filepath.Join(c.dir, "pier.jpg.xmp")) {
		t.Fatalf("%+v", info)
	}
	code, out, _ = c.run("", "pull", "summer-campaign", "--into", c.dir, "--since", "last", "--json")
	if code != 0 || !strings.Contains(out, `"renamed": null`) {
		t.Fatalf("%d %q", code, out)
	}
}

func TestPullConflictsGiveExitCodeThreeAndAHint(t *testing.T) {
	c := newCLI(t)
	c.login()
	a := c.srv.Add("IMG_1.jpg")
	c.file("IMG_1.jpg")
	c.srv.Mark(a, 3, "", "", false, true)
	c.run("", "pull", "summer-campaign", "--into", c.dir)
	five := 5
	if _, err := xmp.Write(filepath.Join(c.dir, "IMG_1.jpg.xmp"), xmp.Edit{Rating: &five}); err != nil {
		t.Fatal(err)
	}
	c.srv.Mark(a, 1, "", "", false, true)
	code, out, _ := c.run("", "pull", "summer-campaign", "--into", c.dir)
	if code != ExitConflict || !strings.Contains(out, "1 conflict") || !strings.Contains(out, "shootbox conflicts summer-campaign --into "+c.dir) {
		t.Fatalf("%d %q", code, out)
	}
	code, out, _ = c.run("", "conflicts", "summer-campaign", "--into", c.dir)
	if code != 0 || !strings.Contains(out, "IMG_1.jpg rating: here 5, server 1") || !strings.Contains(out, "--prefer remote") {
		t.Fatalf("%d %q", code, out)
	}
	code, out, _ = c.run("", "conflicts", "summer-campaign", "--into", c.dir, "--json")
	var cs []map[string]string
	if code != 0 || json.Unmarshal([]byte(out), &cs) != nil || len(cs) != 1 || cs[0]["local"] != "5" {
		t.Fatalf("%d %q", code, out)
	}
	code, out, _ = c.run("", "pull", "summer-campaign", "--into", c.dir, "--prefer", "remote")
	if code != 0 || !strings.Contains(out, "1 file updated") {
		t.Fatalf("%d %q", code, out)
	}
	if code, out, _ = c.run("", "conflicts", "summer-campaign", "--into", c.dir); code != 0 || !strings.Contains(out, "no conflicts") {
		t.Fatalf("%d %q", code, out)
	}
}

func TestPullJSONAndDryRun(t *testing.T) {
	c := newCLI(t)
	c.login()
	a := c.srv.Add("IMG_1.jpg")
	c.file("IMG_1.jpg")
	c.srv.Mark(a, 4, "", "", false, true)
	code, out, _ := c.run("", "pull", "summer-campaign", "--into", c.dir, "--dry-run", "--json")
	var r map[string]any
	if code != 0 || json.Unmarshal([]byte(out), &r) != nil || r["dryRun"] != true || len(r["written"].([]any)) != 1 {
		t.Fatalf("%d %q", code, out)
	}
	if fileExists(filepath.Join(c.dir, "IMG_1.jpg.xmp")) {
		t.Fatal("a dry run wrote a file")
	}
	code, out, _ = c.run("", "pull", "summer-campaign", "--into", c.dir, "--dry-run")
	if code != 0 || !strings.Contains(out, "would be updated") || strings.Contains(out, "reload the sidecar") {
		t.Fatalf("%d %q", code, out)
	}
}

func TestPullChecksItsOptions(t *testing.T) {
	c := newCLI(t)
	c.login()
	for _, args := range [][]string{
		{"pull"}, {"pull", "a", "b"}, {"pull", "x", "--min-stars", "9"}, {"pull", "x", "--label", "orange"}, {"pull", "x", "--label", "red,"}, {"pull", "x", "--label", "red,orange"},
		{"pull", "x", "--flag", "maybe-not"}, {"pull", "x", "--match", "path"}, {"pull", "x", "--prefer", "both"}, {"pull", "x", "--bogus"},
	} {
		if code, _, _ := c.run("", args...); code != ExitUsage {
			t.Fatalf("%v: %d", args, code)
		}
	}
	if code, _, errOut := c.run("", "pull", "-h"); code != ExitOK || !strings.Contains(errOut, "  --into string") {
		t.Fatalf("%d %q", code, errOut)
	}
	if code, _, _ := c.run("", "frobnicate"); code != ExitUsage {
		t.Fatal("unknown command")
	}
	if code, _, errOut := c.run("", "help"); code != ExitOK || !strings.Contains(errOut, "pull") {
		t.Fatalf("%d %q", code, errOut)
	}
	if code, _, _ := c.run(""); code != ExitUsage {
		t.Fatal("no command")
	}
}

func TestPushFromFolderSendsWhatYouChanged(t *testing.T) {
	c := newCLI(t)
	c.login()
	a := c.srv.Add("IMG_1.jpg")
	c.file("IMG_1.jpg")
	c.srv.Mark(a, 3, "red", "", false, true)
	c.run("", "pull", "summer-campaign", "--into", c.dir)
	five := 5
	xmp.Write(filepath.Join(c.dir, "IMG_1.jpg.xmp"), xmp.Edit{Rating: &five})
	code, out, _ := c.run("", "push", "summer-campaign", "--from", c.dir, "--dry-run")
	if code != 0 || !strings.Contains(out, "1 change would be sent") || !strings.Contains(out, "IMG_1.jpg: rating 5") || a.Stars != 3 {
		t.Fatalf("%d %q", code, out)
	}
	code, out, _ = c.run("", "push", "summer-campaign", "--from", c.dir)
	if code != 0 || !strings.Contains(out, "1 change sent.") || a.Stars != 5 {
		t.Fatalf("%d %q", code, out)
	}
	code, out, _ = c.run("", "push", "summer-campaign", "--from", c.dir)
	if code != 0 || !strings.Contains(out, "nothing to send") {
		t.Fatalf("%d %q", code, out)
	}
}

func TestPushConflictsAndHowToResolveThem(t *testing.T) {
	c := newCLI(t)
	c.login()
	a := c.srv.Add("IMG_1.jpg")
	c.file("IMG_1.jpg")
	c.srv.Mark(a, 3, "", "", false, true)
	c.run("", "pull", "summer-campaign", "--into", c.dir)
	five := 5
	xmp.Write(filepath.Join(c.dir, "IMG_1.jpg.xmp"), xmp.Edit{Rating: &five})
	c.srv.Mark(a, 1, "", "", false, true)
	code, out, _ := c.run("", "push", "summer-campaign", "--from", c.dir)
	if code != ExitConflict || !strings.Contains(out, "1 conflict") || !strings.Contains(out, "IMG_1.jpg rating: here 5, server 1") || !strings.Contains(out, "--prefer remote or --prefer local") {
		t.Fatalf("%d %q", code, out)
	}
	code, out, _ = c.run("", "push", "summer-campaign", "--from", c.dir, "--prefer", "remote")
	if code != 0 || !strings.Contains(out, "kept the server's value") || a.Stars != 1 {
		t.Fatalf("%d %q", code, out)
	}
	code, out, _ = c.run("", "push", "summer-campaign", "--from", c.dir, "--prefer", "local")
	if code != 0 || a.Stars != 5 {
		t.Fatalf("%d %q", code, out)
	}
}

func TestPushRatingsFile(t *testing.T) {
	c := newCLI(t)
	c.login()
	a := c.srv.Add("IMG_1.jpg")
	p := filepath.Join(t.TempDir(), "edit.json")
	os.WriteFile(p, []byte(`[{"filename":"IMG_1.jpg","stars":4,"labels":["blue","Red"]}]`), 0o644)
	code, out, _ := c.run("", "push", "summer-campaign", "--ratings", p, "--json")
	var r map[string]any
	if code != 0 || json.Unmarshal([]byte(out), &r) != nil || r["applied"] != float64(1) || a.Stars != 4 || a.Label != "red,blue" {
		t.Fatalf("%d %q", code, out)
	}
	os.WriteFile(p, []byte(`[{"filename":"IMG_9.jpg","stars":4}]`), 0o644)
	code, _, errOut := c.run("", "push", "summer-campaign", "--ratings", p)
	if code != ExitFailure || !strings.Contains(errOut, "IMG_9.jpg") {
		t.Fatalf("%d %q", code, errOut)
	}
}

func TestPushChecksItsOptions(t *testing.T) {
	c := newCLI(t)
	c.login()
	for _, args := range [][]string{{"push"}, {"push", "x"}, {"push", "x", "--from", ".", "--prefer", "x"}, {"push", "x", "--from", ".", "--match", "x"}} {
		if code, _, _ := c.run("", args...); code != ExitUsage {
			t.Fatalf("%v: %d", args, code)
		}
	}
}

func TestReviseUploadsAndSaysSo(t *testing.T) {
	c := newCLI(t)
	c.login()
	c.srv.Add("IMG_1.jpg")
	p := c.file("IMG_1.jpg")
	code, out, errOut := c.run("", "revise", "summer-campaign", p, "--label", "Retouched", "--note", "Skin softened", "--no-notify")
	if code != 0 || !strings.Contains(out, "is revision 2 of IMG_1.jpg") {
		t.Fatalf("%d %q %q", code, out, errOut)
	}
	r := c.srv.Revisions[0].Request
	if r["label"] != "Retouched" || r["notifyClient"] != false {
		t.Fatalf("%v", r)
	}
	code, out, _ = c.run("", "revise", "summer-campaign", p, "--dry-run")
	if code != 0 || !strings.Contains(out, "would become a new revision of IMG_1.jpg") || len(c.srv.Revisions) != 1 {
		t.Fatalf("%d %q", code, out)
	}
	code, _, errOut = c.run("", "revise", "summer-campaign", filepath.Join(c.dir, "nope.jpg"))
	if code != ExitFailure || !strings.Contains(errOut, "not a file") {
		t.Fatalf("%d %q", code, errOut)
	}
	for _, args := range [][]string{{"revise"}, {"revise", "summer-campaign"}, {"revise", "x", "f.jpg", "--match", "x"}} {
		if code, _, _ := c.run("", args...); code != ExitUsage {
			t.Fatalf("%v: %d", args, code)
		}
	}
}

func TestVersion(t *testing.T) {
	c := newCLI(t)
	if code, out, _ := c.run("", "version"); code != 0 || !strings.HasPrefix(out, "shootbox ") {
		t.Fatalf("%d %q", code, out)
	}
}

func TestAnUnreachableServerIsSaidSo(t *testing.T) {
	c := newCLI(t)
	c.login()
	c.srv.Close()
	code, _, errOut := c.run("", "shoots")
	if code != ExitFailure || !strings.Contains(errOut, "cannot reach the server") {
		t.Fatalf("%d %q", code, errOut)
	}
}
