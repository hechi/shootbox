// SPDX-License-Identifier: MIT

package syncer

import (
	"context"
	"encoding/json"
	"os"
	"path/filepath"
	"reflect"
	"strings"
	"testing"

	"github.com/shootbox/shootbox/cli/internal/api"
	"github.com/shootbox/shootbox/cli/internal/state"
	"github.com/shootbox/shootbox/cli/internal/testserver"
	"github.com/shootbox/shootbox/cli/internal/xmp"
)

type env struct {
	t   *testing.T
	srv *testserver.Server
	c   *api.Client
	dir string
}

func newEnv(t *testing.T) *env {
	t.Helper()
	srv := testserver.New("Summer campaign")
	t.Cleanup(srv.Close)
	c, err := api.New(srv.URL, testserver.Key)
	if err != nil {
		t.Fatal(err)
	}
	t.Setenv("XDG_CACHE_HOME", t.TempDir())
	return &env{t: t, srv: srv, c: c, dir: t.TempDir()}
}

// file puts an image file in the folder (or a subfolder) and returns its path.
func (e *env) file(rel string) string {
	e.t.Helper()
	p := filepath.Join(e.dir, rel)
	if err := os.MkdirAll(filepath.Dir(p), 0o755); err != nil {
		e.t.Fatal(err)
	}
	if err := os.WriteFile(p, []byte("image"), 0o644); err != nil {
		e.t.Fatal(err)
	}
	return p
}

func (e *env) pull(o PullOptions) *PullResult {
	e.t.Helper()
	o.ShootID, o.Server, o.Dir = e.srv.ShootID, e.srv.URL, firstNonEmpty(o.Dir, e.dir)
	if o.Match == "" {
		o.Match = ByName
	}
	res, err := Pull(context.Background(), e.c, o)
	if err != nil {
		e.t.Fatal(err)
	}
	return res
}

func (e *env) push(o PushOptions) *PushResult {
	e.t.Helper()
	res, err := e.pushErr(o)
	if err != nil {
		e.t.Fatal(err)
	}
	return res
}

func (e *env) pushErr(o PushOptions) (*PushResult, error) {
	o.ShootID, o.Server, o.Dir = e.srv.ShootID, e.srv.URL, firstNonEmpty(o.Dir, e.dir)
	if o.Match == "" {
		o.Match = ByName
	}
	return Push(context.Background(), e.c, o)
}

func firstNonEmpty(a, b string) string {
	if a != "" {
		return a
	}
	return b
}

func (e *env) sidecar(image string) xmp.Info {
	e.t.Helper()
	info, err := xmp.Read(xmp.SidecarPath(filepath.Join(e.dir, image)))
	if err != nil {
		e.t.Fatal(err)
	}
	return info
}

func (e *env) edit(image string, rating *int, labels *[]int) {
	e.t.Helper()
	if _, err := xmp.Write(xmp.SidecarPath(filepath.Join(e.dir, image)), xmp.Edit{Rating: rating, Labels: labels}); err != nil {
		e.t.Fatal(err)
	}
}

func (e *env) state() *state.State {
	e.t.Helper()
	s, err := state.Load(e.dir, e.srv.ShootID, e.srv.URL)
	if err != nil {
		e.t.Fatal(err)
	}
	return s
}

func n(v int) *int { return &v }

func lab(l ...int) *[]int { return &l }

func rating(t *testing.T, info xmp.Info) int {
	t.Helper()
	if info.Rating == nil {
		t.Fatal("no rating")
	}
	return *info.Rating
}

func TestPullWritesRatingsAndLabelsIntoSidecarsAndRemembersThem(t *testing.T) {
	e := newEnv(t)
	a, b, c := e.srv.Add("IMG_0401.jpg"), e.srv.Add("IMG_0402.jpg"), e.srv.Add("IMG_0403.jpg")
	e.srv.Mark(a, 4, "green", "yes", true, true)
	e.srv.Mark(b, 2, "", "maybe", false, false)
	e.srv.Mark(c, 0, "red", "yes", true, false)
	for _, f := range []string{"IMG_0401.jpg", "IMG_0402.jpg", "IMG_0403.jpg"} {
		e.file(f)
	}
	res := e.pull(PullOptions{})
	if res.Items != 3 || res.Yes != 2 || res.Hearts != 2 || res.Rated != 2 || res.Labelled != 2 {
		t.Fatalf("counts: %+v", res)
	}
	if len(res.Written) != 3 || len(res.Conflicts) != 0 || len(res.Missing) != 0 {
		t.Fatalf("%+v", res)
	}
	if i := e.sidecar("IMG_0401.jpg"); rating(t, i) != 4 || !reflect.DeepEqual(i.Labels, []int{2}) {
		t.Fatalf("%+v", i)
	}
	if i := e.sidecar("IMG_0402.jpg"); rating(t, i) != 2 || len(i.Labels) != 0 {
		t.Fatalf("%+v", i)
	}
	if i := e.sidecar("IMG_0403.jpg"); i.Rating != nil || !reflect.DeepEqual(i.Labels, []int{0}) {
		t.Fatalf("a rating of 0 must not be written: %+v", i)
	}
	st := e.state()
	if st.Cursor == "" || st.Files["IMG_0401.jpg"] != (state.File{AssetID: a.ID, Version: 1, Stars: 4, Label: "green"}) {
		t.Fatalf("%+v", st)
	}
	if _, err := os.Stat(filepath.Join(e.dir, ".shootbox", e.srv.ShootID+".json")); err != nil {
		t.Fatal(err)
	}
}

func TestPullSinceLastOnlyBringsWhatChanged(t *testing.T) {
	e := newEnv(t)
	a, b := e.srv.Add("IMG_0401.jpg"), e.srv.Add("IMG_0402.jpg")
	e.file("IMG_0401.jpg")
	e.file("IMG_0402.jpg")
	e.srv.Mark(a, 3, "", "", false, true)
	e.pull(PullOptions{})
	e.srv.Mark(b, 5, "blue", "", false, true)
	res := e.pull(PullOptions{Since: "last"})
	names := []string{}
	for _, w := range res.Written {
		names = append(names, w.Filename)
	}
	// the last item of the earlier pull comes again, and is up to date
	if !reflect.DeepEqual(names, []string{"IMG_0402.jpg"}) || res.UpToDate != 1 {
		t.Fatalf("%+v", res)
	}
	if i := e.sidecar("IMG_0402.jpg"); rating(t, i) != 5 || !reflect.DeepEqual(i.Labels, []int{3}) {
		t.Fatalf("%+v", i)
	}
	calls := e.srv.Calls()
	if !strings.Contains(calls[len(calls)-1], "since=r1-") {
		t.Fatalf("no cursor was sent: %v", calls)
	}
}

func TestPullDoesNotCrushWhatWasChangedHere(t *testing.T) {
	e := newEnv(t)
	a := e.srv.Add("IMG_0401.jpg")
	e.file("IMG_0401.jpg")
	e.srv.Mark(a, 3, "red", "", false, true)
	e.pull(PullOptions{})
	e.edit("IMG_0401.jpg", n(5), lab(3)) // in Darktable
	e.srv.Mark(a, 3, "red", "yes", false, false)
	res := e.pull(PullOptions{})
	if len(res.Written) != 0 || len(res.Conflicts) != 0 || len(res.Kept) != 1 {
		t.Fatalf("%+v", res)
	}
	if i := e.sidecar("IMG_0401.jpg"); rating(t, i) != 5 || !reflect.DeepEqual(i.Labels, []int{3}) {
		t.Fatalf("the local change is gone: %+v", i)
	}
}

func TestPullReportsAConflictAndKeepsTheFile(t *testing.T) {
	e := newEnv(t)
	a := e.srv.Add("IMG_0401.jpg")
	e.file("IMG_0401.jpg")
	e.srv.Mark(a, 3, "red", "", false, true)
	e.pull(PullOptions{})
	e.edit("IMG_0401.jpg", n(5), nil)
	e.srv.Mark(a, 1, "red", "", false, true)
	res := e.pull(PullOptions{})
	want := []state.Conflict{{Filename: "IMG_0401.jpg", AssetID: a.ID, Field: "rating", Local: "5", Remote: "1"}}
	if !reflect.DeepEqual(res.Conflicts, want) || len(res.Written) != 0 {
		t.Fatalf("%+v", res)
	}
	if rating(t, e.sidecar("IMG_0401.jpg")) != 5 {
		t.Fatal("the file was changed")
	}
	st := e.state()
	if st.Files["IMG_0401.jpg"].Version != 1 || st.Files["IMG_0401.jpg"].Stars != 3 {
		t.Fatalf("the baseline moved: %+v", st.Files)
	}
	if !reflect.DeepEqual(st.Conflicts, want) || st.Pending["IMG_0401.jpg"].Reason != "conflict" {
		t.Fatalf("%+v", st)
	}
	// the conflict stays until it is settled, even when the server has nothing new
	res = e.pull(PullOptions{Since: "last"})
	if !reflect.DeepEqual(res.Conflicts, want) {
		t.Fatalf("%+v", res)
	}
	// fixing the file by hand settles it
	e.edit("IMG_0401.jpg", n(1), nil)
	res = e.pull(PullOptions{Since: "last"})
	if len(res.Conflicts) != 0 || len(e.state().Pending) != 0 || len(e.state().Conflicts) != 0 {
		t.Fatalf("%+v %+v", res, e.state())
	}
}

func TestPullPreferRemoteAndPreferLocal(t *testing.T) {
	for _, tc := range []struct {
		prefer         string
		wantRating     int
		wantWritten    int
		wantPushedFrom int64
	}{{PreferRemote, 1, 1, 2}, {PreferLocal, 5, 0, 2}} {
		e := newEnv(t)
		a := e.srv.Add("IMG_0401.jpg")
		e.file("IMG_0401.jpg")
		e.srv.Mark(a, 3, "", "", false, true)
		e.pull(PullOptions{})
		e.edit("IMG_0401.jpg", n(5), nil)
		e.srv.Mark(a, 1, "", "", false, true)
		res := e.pull(PullOptions{Prefer: tc.prefer})
		if len(res.Conflicts) != 0 || len(res.Written) != tc.wantWritten || rating(t, e.sidecar("IMG_0401.jpg")) != tc.wantRating {
			t.Fatalf("%s: %+v", tc.prefer, res)
		}
		if v := e.state().Files["IMG_0401.jpg"].Version; v != tc.wantPushedFrom {
			t.Fatalf("%s: version %d", tc.prefer, v)
		}
	}
}

func TestPullFirstTimeFillsEmptyFilesButDoesNotOverwriteDifferentOnes(t *testing.T) {
	e := newEnv(t)
	a, b := e.srv.Add("IMG_0401.jpg"), e.srv.Add("IMG_0402.jpg")
	e.file("IMG_0401.jpg")
	e.file("IMG_0402.jpg")
	e.edit("IMG_0402.jpg", n(2), nil) // rated before there was a baseline
	e.srv.Mark(a, 4, "", "", false, true)
	e.srv.Mark(b, 5, "", "", false, true)
	res := e.pull(PullOptions{})
	if len(res.Written) != 1 || len(res.Conflicts) != 1 || res.Conflicts[0].Filename != "IMG_0402.jpg" {
		t.Fatalf("%+v", res)
	}
}

func TestPullNothingOnTheServerLeavesLocalValuesAlone(t *testing.T) {
	e := newEnv(t)
	a := e.srv.Add("IMG_0401.jpg")
	e.file("IMG_0401.jpg")
	e.edit("IMG_0401.jpg", n(4), lab(1))
	e.srv.Mark(a, 0, "", "yes", true, false) // only a flag and a heart: no rating, no label
	res := e.pull(PullOptions{})
	if len(res.Written) != 0 || len(res.Conflicts) != 0 || res.UpToDate != 1 {
		t.Fatalf("%+v", res)
	}
	if i := e.sidecar("IMG_0401.jpg"); rating(t, i) != 4 || !reflect.DeepEqual(i.Labels, []int{1}) {
		t.Fatalf("%+v", i)
	}
}

func TestPullRejectedHereIsAConflictWithARating(t *testing.T) {
	e := newEnv(t)
	a := e.srv.Add("IMG_0401.jpg")
	e.file("IMG_0401.jpg")
	e.edit("IMG_0401.jpg", n(-1), nil)
	e.srv.Mark(a, 4, "", "", false, true)
	res := e.pull(PullOptions{})
	if len(res.Conflicts) != 1 || res.Conflicts[0].Local != "rejected" || res.Conflicts[0].Remote != "4" {
		t.Fatalf("%+v", res)
	}
	res = e.pull(PullOptions{Prefer: PreferRemote})
	if rating(t, e.sidecar("IMG_0401.jpg")) != 4 || len(res.Conflicts) != 0 {
		t.Fatalf("%+v", res)
	}
}

func TestPullLabelsChangedHereAndOnTheServerAreAConflict(t *testing.T) {
	e := newEnv(t)
	a := e.srv.Add("IMG_0401.jpg")
	e.file("IMG_0401.jpg")
	e.edit("IMG_0401.jpg", nil, lab(0, 4))
	e.srv.Mark(a, 0, "green", "", false, true)
	res := e.pull(PullOptions{})
	if len(res.Conflicts) != 1 || res.Conflicts[0].Field != "labels" || res.Conflicts[0].Local != "red, purple" ||
		res.Conflicts[0].Remote != "green" {
		t.Fatalf("%+v", res)
	}
}

func TestPullWritesSeveralLabelsAndKeepsThemAsOneSet(t *testing.T) {
	e := newEnv(t)
	a := e.srv.Add("IMG_0401.jpg")
	e.file("IMG_0401.jpg")
	e.srv.Mark(a, 3, "red,blue", "", false, true)
	res := e.pull(PullOptions{})
	if res.Labelled != 1 || len(res.Written) != 1 || !reflect.DeepEqual(res.Written[0].Fields, []string{"rating", "labels"}) {
		t.Fatalf("%+v", res)
	}
	if i := e.sidecar("IMG_0401.jpg"); !reflect.DeepEqual(i.Labels, []int{0, 3}) {
		t.Fatalf("%v", i.Labels)
	}
	if f := e.state().Files["IMG_0401.jpg"]; f.Label != "red,blue" {
		t.Fatalf("%+v", f)
	}
	// nothing changed anywhere: the next pull has nothing to write
	e.srv.Mark(a, 3, "red,blue", "", false, true)
	if again := e.pull(PullOptions{}); len(again.Written) != 0 || len(again.Conflicts) != 0 {
		t.Fatalf("%+v", again)
	}
	// somebody adds a color on the server, the file follows
	e.srv.Mark(a, 3, "red,green,blue", "", false, true)
	e.pull(PullOptions{})
	if i := e.sidecar("IMG_0401.jpg"); !reflect.DeepEqual(i.Labels, []int{0, 2, 3}) {
		t.Fatalf("%v", i.Labels)
	}
}

func TestPullMissingFilesAreRememberedAndWrittenWhenTheyArrive(t *testing.T) {
	e := newEnv(t)
	a, b := e.srv.Add("IMG_0401.jpg"), e.srv.Add("IMG_0402.jpg")
	e.file("IMG_0401.jpg")
	e.srv.Mark(a, 4, "", "", false, true)
	e.srv.Mark(b, 5, "green", "", false, true)
	res := e.pull(PullOptions{})
	if !reflect.DeepEqual(res.Missing, []string{"IMG_0402.jpg"}) {
		t.Fatalf("%+v", res)
	}
	e.file("IMG_0402.jpg") // imported later
	res = e.pull(PullOptions{Since: "last"})
	if len(res.Missing) != 0 || rating(t, e.sidecar("IMG_0402.jpg")) != 5 || len(e.state().Pending) != 0 {
		t.Fatalf("%+v %+v", res, e.state())
	}
}

func TestPullPendingFilesRespectTheFilters(t *testing.T) {
	e := newEnv(t)
	a := e.srv.Add("IMG_0402.jpg")
	e.srv.Mark(a, 2, "", "", false, true)
	e.pull(PullOptions{}) // missing, pending
	e.file("IMG_0402.jpg")
	res := e.pull(PullOptions{Since: "last", Filter: api.PullFilter{MinStars: 4}})
	if len(res.Written) != 0 {
		t.Fatalf("a file that does not match the filter was written: %+v", res)
	}
	res = e.pull(PullOptions{Since: "last"})
	if len(res.Written) != 1 {
		t.Fatalf("%+v", res)
	}
}

func TestPullFiltersGoToTheServer(t *testing.T) {
	e := newEnv(t)
	a, b := e.srv.Add("IMG_0401.jpg"), e.srv.Add("IMG_0402.jpg")
	e.file("IMG_0401.jpg")
	e.file("IMG_0402.jpg")
	e.srv.Mark(a, 4, "green", "yes", false, true)
	e.srv.Mark(b, 5, "red", "yes", false, true)
	res := e.pull(PullOptions{Filter: api.PullFilter{MinStars: 4, Labels: []string{"green", "blue"}, Flag: "yes"}})
	if res.Items != 1 || res.Written[0].Filename != "IMG_0401.jpg" {
		t.Fatalf("%+v", res)
	}
	last := e.srv.Calls()[len(e.srv.Calls())-1]
	for _, want := range []string{"minStars=4", "labels=green%2Cblue", "flag=yes"} {
		if !strings.Contains(last, want) {
			t.Fatalf("%s is missing from %s", want, last)
		}
	}
}

func TestPullMatchByStemFindsTheRawFile(t *testing.T) {
	e := newEnv(t)
	a := e.srv.Add("IMG_0406.jpg")
	e.srv.Mark(a, 4, "blue", "", false, true)
	e.file("raw/IMG_0406.CR2")
	e.file("raw/IMG_0406.jpg") // the proof next to its RAW file
	e.file("raw/IMG_0407.CR2")
	res := e.pull(PullOptions{Match: ByStem})
	if len(res.Written) != 1 || res.Written[0].Sidecar != filepath.Join("raw", "IMG_0406.CR2.xmp") {
		t.Fatalf("%+v", res)
	}
	if rating(t, e.sidecar("raw/IMG_0406.CR2")) != 4 {
		t.Fatal("not written")
	}
	if _, err := os.Stat(filepath.Join(e.dir, "raw", "IMG_0406.jpg.xmp")); err == nil {
		t.Fatal("the proof got a sidecar although the RAW file was there")
	}
}

func TestPullByNameDoesNotMatchTheRawFile(t *testing.T) {
	e := newEnv(t)
	a := e.srv.Add("IMG_0406.jpg")
	e.srv.Mark(a, 4, "", "", false, true)
	e.file("IMG_0406.CR2")
	res := e.pull(PullOptions{})
	if !reflect.DeepEqual(res.Missing, []string{"IMG_0406.jpg"}) {
		t.Fatalf("%+v", res)
	}
}

func TestPullNameMatchIgnoresCase(t *testing.T) {
	e := newEnv(t)
	a := e.srv.Add("IMG_0406.JPG")
	e.srv.Mark(a, 2, "", "", false, true)
	e.file("img_0406.jpg")
	res := e.pull(PullOptions{})
	if len(res.Written) != 1 {
		t.Fatalf("%+v", res)
	}
}

func TestPullSaysWhenAFileNameFitsSeveralFiles(t *testing.T) {
	e := newEnv(t)
	a := e.srv.Add("IMG_0406.jpg")
	e.srv.Mark(a, 4, "", "", false, true)
	e.file("day1/IMG_0406.jpg")
	e.file("day2/IMG_0406.jpg")
	res := e.pull(PullOptions{})
	if len(res.Ambiguous) != 1 || len(res.Ambiguous[0].Candidates) != 2 || len(res.Written) != 0 {
		t.Fatalf("%+v", res)
	}
	if e.state().Pending["IMG_0406.jpg"].Reason != "ambiguous" {
		t.Fatal("not remembered")
	}
}

func TestPullHiddenFoldersAndSidecarsAreNotImages(t *testing.T) {
	e := newEnv(t)
	a := e.srv.Add("IMG_0406.jpg.xmp")
	b := e.srv.Add("IMG_0407.jpg")
	e.srv.Mark(a, 4, "", "", false, true)
	e.srv.Mark(b, 4, "", "", false, true)
	e.file("IMG_0406.jpg.xmp")
	e.file(".hidden/IMG_0407.jpg")
	res := e.pull(PullOptions{})
	if len(res.Written) != 0 || len(res.Missing) != 2 {
		t.Fatalf("%+v", res)
	}
}

func TestPullDryRunWritesNothing(t *testing.T) {
	e := newEnv(t)
	a := e.srv.Add("IMG_0401.jpg")
	e.file("IMG_0401.jpg")
	e.srv.Mark(a, 4, "green", "", false, true)
	res := e.pull(PullOptions{DryRun: true})
	if len(res.Written) != 1 || !res.DryRun {
		t.Fatalf("%+v", res)
	}
	if _, err := os.Stat(xmp.SidecarPath(filepath.Join(e.dir, "IMG_0401.jpg"))); err == nil {
		t.Fatal("a sidecar was written")
	}
	if _, err := os.Stat(filepath.Join(e.dir, ".shootbox")); err == nil {
		t.Fatal("the state was saved")
	}
}

func TestPullWithoutAFolderOnlyReportsAndKeepsTheCursor(t *testing.T) {
	e := newEnv(t)
	a, b := e.srv.Add("IMG_0401.jpg"), e.srv.Add("IMG_0402.jpg")
	e.srv.Mark(a, 4, "", "yes", true, true)
	e.srv.Mark(b, 2, "", "yes", false, true)
	o := PullOptions{ShootID: e.srv.ShootID, Server: e.srv.URL, Match: ByName}
	res, err := Pull(context.Background(), e.c, o)
	if err != nil || res.Items != 2 || res.Yes != 2 || res.Hearts != 1 || len(res.Written) != 0 {
		t.Fatalf("%+v %v", res, err)
	}
	e.srv.Mark(b, 3, "", "yes", false, true)
	o.Since = "last"
	res, err = Pull(context.Background(), e.c, o)
	if err != nil || res.Items != 1 {
		t.Fatalf("%+v %v", res, err)
	}
	if _, err := os.Stat(filepath.Join(e.dir, ".shootbox")); err == nil {
		t.Fatal("the folder got a state")
	}
}

func TestPullLeavesTheEditHistoryOfASidecarAlone(t *testing.T) {
	e := newEnv(t)
	a := e.srv.Add("IMG_0401.jpg")
	p := e.file("IMG_0401.jpg")
	history := `darktable:params="gz12eJxjYGBgkGAAgRNODFCQtGNS1ECAyKSZgA3yIk5hDoCAf8DQRLtYhwEbCkLfgDOCFNQz"`
	doc := `<x:xmpmeta xmlns:x="adobe:ns:meta/"><rdf:RDF xmlns:rdf="r"><rdf:Description rdf:about="" xmlns:xmp="http://ns.adobe.com/xap/1.0/" xmlns:darktable="http://darktable.sf.net/" xmp:Rating="1">
<darktable:history><rdf:Seq><rdf:li darktable:num="0" ` + history + `/></rdf:Seq></darktable:history>
</rdf:Description></rdf:RDF></x:xmpmeta>`
	if err := os.WriteFile(xmp.SidecarPath(p), []byte(doc), 0o644); err != nil {
		t.Fatal(err)
	}
	e.srv.Mark(a, 5, "", "", false, true)
	e.pull(PullOptions{Prefer: PreferRemote})
	got, _ := os.ReadFile(xmp.SidecarPath(p))
	if !strings.Contains(string(got), history) || !strings.Contains(string(got), `xmp:Rating="5"`) {
		t.Fatalf("%s", got)
	}
}

// ---- push ----

func (e *env) pulled(names ...string) map[string]*testserver.Asset {
	e.t.Helper()
	out := map[string]*testserver.Asset{}
	for _, n := range names {
		out[n] = e.srv.Add(n)
		e.file(n)
	}
	return out
}

func TestPushSendsOnlyWhatChangedHere(t *testing.T) {
	e := newEnv(t)
	as := e.pulled("IMG_0401.jpg", "IMG_0402.jpg", "IMG_0403.jpg")
	e.srv.Mark(as["IMG_0401.jpg"], 3, "red", "", false, true)
	e.srv.Mark(as["IMG_0402.jpg"], 4, "green", "", false, true)
	e.srv.Mark(as["IMG_0403.jpg"], 2, "", "", false, true)
	e.pull(PullOptions{})
	e.edit("IMG_0401.jpg", n(5), nil)   // rating only
	e.edit("IMG_0402.jpg", nil, lab(3)) // label only
	e.edit("IMG_0403.jpg", n(2), lab()) // nothing: same values
	res := e.push(PushOptions{})
	if res.Applied != 2 || len(res.Conflicts) != 0 || len(res.Planned) != 2 {
		t.Fatalf("%+v", res)
	}
	body := e.srv.ApplyBodies[0]
	if body["resolution"] != "report" {
		t.Fatalf("%v", body)
	}
	changes := body["changes"].([]any)
	first, second := changes[0].(map[string]any), changes[1].(map[string]any)
	if first["assetId"] != as["IMG_0401.jpg"].ID || first["stars"] != float64(5) || first["baseVersion"] != float64(1) {
		t.Fatalf("%v", first)
	}
	if _, has := first["labels"]; has {
		t.Fatalf("unchanged labels were sent: %v", first)
	}
	if !reflect.DeepEqual(second["labels"], []any{"blue"}) {
		t.Fatalf("%v", second)
	}
	if _, has := second["stars"]; has {
		t.Fatalf("an unchanged rating was sent: %v", second)
	}
	if as["IMG_0401.jpg"].Stars != 5 || as["IMG_0402.jpg"].Label != "blue" || as["IMG_0403.jpg"].Version != 1 {
		t.Fatal("the server did not take it")
	}
	st := e.state()
	if f := st.Files["IMG_0401.jpg"]; f.Stars != 5 || f.Version != 2 || f.Label != "red" {
		t.Fatalf("%+v", f)
	}
	// nothing more to push
	again := e.push(PushOptions{})
	if len(again.Planned) != 0 || len(e.srv.ApplyBodies) != 1 {
		t.Fatalf("%+v", again)
	}
}

func TestPushSendsTheWholeSetOfLabelsAndSettlesIt(t *testing.T) {
	e := newEnv(t)
	as := e.pulled("IMG_0401.jpg")
	e.srv.Mark(as["IMG_0401.jpg"], 3, "red", "", false, true)
	e.pull(PullOptions{})
	e.edit("IMG_0401.jpg", nil, lab(3, 0, 4)) // red, blue and purple
	res := e.push(PushOptions{})
	change := e.srv.ApplyBodies[0]["changes"].([]any)[0].(map[string]any)
	if !reflect.DeepEqual(change["labels"], []any{"red", "blue", "purple"}) || res.Applied != 1 {
		t.Fatalf("%v %+v", change, res)
	}
	if _, has := change["stars"]; has {
		t.Fatalf("an unchanged rating was sent: %v", change)
	}
	if as["IMG_0401.jpg"].Label != "red,blue,purple" || e.state().Files["IMG_0401.jpg"].Label != "red,blue,purple" {
		t.Fatalf("%q %+v", as["IMG_0401.jpg"].Label, e.state().Files["IMG_0401.jpg"])
	}
	if again := e.push(PushOptions{}); len(again.Planned) != 0 {
		t.Fatalf("%+v", again)
	}
}

func TestPushClearsLabelsWithAnEmptyList(t *testing.T) {
	e := newEnv(t)
	as := e.pulled("IMG_0401.jpg")
	e.srv.Mark(as["IMG_0401.jpg"], 3, "red", "", false, true)
	e.pull(PullOptions{})
	e.edit("IMG_0401.jpg", nil, lab())
	res := e.push(PushOptions{})
	change := e.srv.ApplyBodies[0]["changes"].([]any)[0].(map[string]any)
	if v, has := change["labels"]; !has || !reflect.DeepEqual(v, []any{}) || res.Applied != 1 {
		t.Fatalf("%v %+v", change, res)
	}
	if as["IMG_0401.jpg"].Label != "" || e.state().Files["IMG_0401.jpg"].Label != "" {
		t.Fatal("not cleared")
	}
}

func TestPushSkipsRejectedFiles(t *testing.T) {
	e := newEnv(t)
	as := e.pulled("IMG_0401.jpg", "IMG_0402.jpg")
	e.srv.Mark(as["IMG_0401.jpg"], 3, "", "", false, true)
	e.srv.Mark(as["IMG_0402.jpg"], 3, "", "", false, true)
	e.pull(PullOptions{})
	e.edit("IMG_0401.jpg", n(-1), nil)
	e.edit("IMG_0402.jpg", nil, lab(0, 1)) // two colors are sent like any other change
	res := e.push(PushOptions{})
	if len(res.Planned) != 1 || len(res.Skipped) != 1 || len(e.srv.ApplyBodies) != 1 {
		t.Fatalf("%+v", res)
	}
	if !strings.Contains(res.Skipped[0], "rejected") || res.Planned[0].Filename != "IMG_0402.jpg" {
		t.Fatalf("%v %+v", res.Skipped, res.Planned)
	}
	if as["IMG_0402.jpg"].Label != "red,yellow" {
		t.Fatalf("%q", as["IMG_0402.jpg"].Label)
	}
}

func TestPushReportsConflictsAndTheNextPullShowsThemToo(t *testing.T) {
	e := newEnv(t)
	as := e.pulled("IMG_0401.jpg")
	a := as["IMG_0401.jpg"]
	e.srv.Mark(a, 3, "red", "", false, true)
	e.pull(PullOptions{})
	e.edit("IMG_0401.jpg", n(5), nil)
	e.srv.Mark(a, 1, "red", "", false, true) // somebody else on the server
	res := e.push(PushOptions{})
	want := []state.Conflict{{Filename: "IMG_0401.jpg", AssetID: a.ID, Field: "rating", Local: "5", Remote: "1"}}
	if res.Applied != 0 || !reflect.DeepEqual(res.Conflicts, want) || a.Stars != 1 {
		t.Fatalf("%+v", res)
	}
	if !reflect.DeepEqual(e.state().Conflicts, want) || e.state().Files["IMG_0401.jpg"].Stars != 3 {
		t.Fatalf("%+v", e.state())
	}
}

func TestPushPreferLocalOverwritesAndPreferRemoteKeepsTheServer(t *testing.T) {
	for _, prefer := range []string{PreferLocal, PreferRemote} {
		e := newEnv(t)
		as := e.pulled("IMG_0401.jpg")
		a := as["IMG_0401.jpg"]
		e.srv.Mark(a, 3, "", "", false, true)
		e.pull(PullOptions{})
		e.edit("IMG_0401.jpg", n(5), nil)
		e.srv.Mark(a, 1, "", "", false, true)
		res := e.push(PushOptions{Prefer: prefer})
		if len(res.Conflicts) != 0 {
			t.Fatalf("%s: %+v", prefer, res)
		}
		switch prefer {
		case PreferLocal:
			if a.Stars != 5 || res.Applied != 1 || e.state().Files["IMG_0401.jpg"].Stars != 5 {
				t.Fatalf("%+v", res)
			}
		case PreferRemote:
			if a.Stars != 1 || res.Applied != 0 || !reflect.DeepEqual(res.RemoteKept, []string{"IMG_0401.jpg"}) {
				t.Fatalf("%+v", res)
			}
			if rating(t, e.sidecar("IMG_0401.jpg")) != 5 {
				t.Fatal("the local file was changed")
			}
			if e.state().Files["IMG_0401.jpg"].Stars != 3 {
				t.Fatal("the baseline moved although the change was not taken")
			}
		}
		if got := e.srv.ApplyBodies[0]["resolution"]; got != "prefer-"+prefer {
			t.Fatalf("%v", got)
		}
	}
}

func TestPushDryRunAsksNothing(t *testing.T) {
	e := newEnv(t)
	as := e.pulled("IMG_0401.jpg")
	e.srv.Mark(as["IMG_0401.jpg"], 3, "", "", false, true)
	e.pull(PullOptions{})
	e.edit("IMG_0401.jpg", n(5), nil)
	res := e.push(PushOptions{DryRun: true})
	if len(res.Planned) != 1 || len(e.srv.ApplyBodies) != 0 || !res.DryRun {
		t.Fatalf("%+v", res)
	}
}

func TestPushSplitsLargeChangesIntoRequests(t *testing.T) {
	e := newEnv(t)
	var names []string
	for i := 1; i <= 5; i++ {
		names = append(names, "IMG_040"+string(rune('0'+i))+".jpg")
	}
	as := e.pulled(names...)
	for _, name := range names {
		e.srv.Mark(as[name], 1, "", "", false, true)
	}
	e.pull(PullOptions{})
	for _, name := range names {
		e.edit(name, n(4), nil)
	}
	res := e.push(PushOptions{ChunkSize: 2})
	if res.Applied != 5 || len(e.srv.ApplyBodies) != 3 {
		t.Fatalf("%+v %d", res, len(e.srv.ApplyBodies))
	}
}

func TestPushIgnoresFilesThatWereNeverPulled(t *testing.T) {
	e := newEnv(t)
	e.pulled("IMG_0401.jpg")
	e.edit("IMG_0401.jpg", n(5), nil)
	res := e.push(PushOptions{})
	if len(res.Planned) != 0 {
		t.Fatalf("%+v", res)
	}
}

func TestPushNeedsAFolderOrAFile(t *testing.T) {
	e := newEnv(t)
	_, err := Push(context.Background(), e.c, PushOptions{ShootID: e.srv.ShootID, Server: e.srv.URL})
	if err == nil || !strings.Contains(err.Error(), "--from") {
		t.Fatalf("%v", err)
	}
}

func writeJSON(t *testing.T, v any) string {
	t.Helper()
	p := filepath.Join(t.TempDir(), "edit.json")
	data, _ := json.Marshal(v)
	if err := os.WriteFile(p, data, 0o644); err != nil {
		t.Fatal(err)
	}
	return p
}

func TestPushRatingsFileUsesStateAndLooksUpOtherFiles(t *testing.T) {
	e := newEnv(t)
	as := e.pulled("IMG_0401.jpg", "IMG_0402.jpg")
	e.srv.Mark(as["IMG_0401.jpg"], 3, "", "", false, true)
	e.pull(PullOptions{}) // IMG_0401 is known with version 1
	file := writeJSON(t, []map[string]any{
		{"filename": "IMG_0401.jpg", "stars": 5},
		{"filename": "img_0402.JPG", "stars": 4, "labels": []string{"purple", "Red"}},
	})
	res := e.push(PushOptions{RatingsFile: file})
	if res.Applied != 2 {
		t.Fatalf("%+v", res)
	}
	changes := e.srv.ApplyBodies[0]["changes"].([]any)
	if changes[0].(map[string]any)["baseVersion"] != float64(1) || changes[1].(map[string]any)["baseVersion"] != float64(0) {
		t.Fatalf("%v", changes)
	}
	if as["IMG_0401.jpg"].Stars != 5 || as["IMG_0402.jpg"].Label != "red,purple" {
		t.Fatal("not applied")
	}
	if !contains(e.srv.Calls(), "GET /v1/shoots/"+e.srv.ShootID+"/assets?limit=200") {
		t.Fatalf("the assets were not listed: %v", e.srv.Calls())
	}
	if e.state().Files["img_0402.JPG"].Label != "red,purple" && e.state().Files["IMG_0402.jpg"].Label != "red,purple" {
		t.Fatalf("%+v", e.state().Files)
	}
}

func contains(list []string, s string) bool {
	for _, x := range list {
		if x == s {
			return true
		}
	}
	return false
}

func TestPushRatingsFileClearsLabelsWithAnEmptyList(t *testing.T) {
	e := newEnv(t)
	as := e.pulled("IMG_0401.jpg")
	e.srv.Mark(as["IMG_0401.jpg"], 3, "red", "", false, true)
	file := writeJSON(t, []map[string]any{{"filename": "IMG_0401.jpg", "labels": []string{}}})
	e.push(PushOptions{RatingsFile: file})
	change := e.srv.ApplyBodies[0]["changes"].([]any)[0].(map[string]any)
	if v, has := change["labels"]; !has || !reflect.DeepEqual(v, []any{}) {
		t.Fatalf("%v", change)
	}
	if _, has := change["stars"]; has {
		t.Fatalf("%v", change)
	}
}

func TestPushRatingsFileIsCheckedBeforeAnythingIsSent(t *testing.T) {
	e := newEnv(t)
	e.pulled("IMG_0401.jpg")
	for name, tc := range map[string]struct {
		content any
		want    string
	}{
		"unknown file":  {[]map[string]any{{"filename": "IMG_0401.jpg", "stars": 3}, {"filename": "NOPE.jpg", "stars": 3}}, "NOPE.jpg"},
		"stars range":   {[]map[string]any{{"filename": "IMG_0401.jpg", "stars": 6}}, "stars"},
		"bad label":     {[]map[string]any{{"filename": "IMG_0401.jpg", "labels": []string{"red", "orange"}}}, "orange"},
		"old label":     {[]map[string]any{{"filename": "IMG_0401.jpg", "label": "red"}}, "labels"},
		"labels text":   {[]map[string]any{{"filename": "IMG_0401.jpg", "labels": "red"}}, "list of color names"},
		"labels null":   {[]map[string]any{{"filename": "IMG_0401.jpg", "labels": nil}}, "list of color names"},
		"typo":          {[]map[string]any{{"filename": "IMG_0401.jpg", "star": 3}}, "star"},
		"nothing":       {[]map[string]any{{"filename": "IMG_0401.jpg"}}, "changes nothing"},
		"no filename":   {[]map[string]any{{"stars": 3}}, "filename"},
		"twice":         {[]map[string]any{{"filename": "IMG_0401.jpg", "stars": 3}, {"filename": "img_0401.jpg", "stars": 4}}, "twice"},
		"not a list":    {map[string]any{"filename": "IMG_0401.jpg"}, "list"},
		"stars as text": {[]map[string]any{{"filename": "IMG_0401.jpg", "stars": "3"}}, "stars"},
	} {
		_, err := e.pushErr(PushOptions{RatingsFile: writeJSON(t, tc.content)})
		if err == nil || !strings.Contains(err.Error(), tc.want) {
			t.Fatalf("%s: %v", name, err)
		}
	}
	if len(e.srv.ApplyBodies) != 0 {
		t.Fatal("something was sent")
	}
}

func TestPushSeveralFilesWithTheSameNameOnTheServerIsAnError(t *testing.T) {
	e := newEnv(t)
	e.srv.Add("IMG_0401.jpg")
	e.srv.Add("IMG_0401.jpg")
	_, err := e.pushErr(PushOptions{RatingsFile: writeJSON(t, []map[string]any{{"filename": "IMG_0401.jpg", "stars": 3}})})
	if err == nil || !strings.Contains(err.Error(), "2 files") {
		t.Fatalf("%v", err)
	}
}

func TestStateOfAnotherShootOrServerIsRefused(t *testing.T) {
	e := newEnv(t)
	st := &state.State{Shoot: e.srv.ShootID, Server: "https://other.example/v1", Files: map[string]state.File{}}
	if err := st.Save(e.dir); err != nil {
		t.Fatal(err)
	}
	if _, err := state.Load(e.dir, e.srv.ShootID, e.srv.URL); err == nil {
		t.Fatal("expected an error")
	}
	os.WriteFile(filepath.Join(e.dir, ".shootbox", e.srv.ShootID+".json"), []byte("{broken"), 0o644)
	if _, err := state.Load(e.dir, e.srv.ShootID, e.srv.URL); err == nil || !strings.Contains(err.Error(), "damaged") {
		t.Fatalf("%v", err)
	}
}

func TestParseMatch(t *testing.T) {
	for in, want := range map[string]Match{"": ByName, "name": ByName, "stem": ByStem} {
		if got, err := ParseMatch(in); err != nil || got != want {
			t.Fatalf("%q: %v %v", in, got, err)
		}
	}
	if _, err := ParseMatch("path"); err == nil {
		t.Fatal("expected an error")
	}
}

func TestPullFollowsARenameOnTheServer(t *testing.T) {
	tests := []struct {
		name  string
		setup func(e *env, a *testserver.Asset) // after the first pull, before the second
		check func(t *testing.T, e *env, res *PullResult)
	}{
		{
			name: "server change after the rename goes into the old sidecar",
			setup: func(e *env, a *testserver.Asset) {
				e.srv.Rename(a, "pier.jpg")
				e.srv.Mark(a, 5, "blue", "", false, true)
			},
			check: func(t *testing.T, e *env, res *PullResult) {
				want := []RenamedFile{{Local: "IMG_0401.jpg", Server: "pier.jpg"}}
				if !reflect.DeepEqual(res.Renamed, want) || len(res.Missing) != 0 || len(res.Written) != 1 || res.Written[0].Filename != "IMG_0401.jpg" {
					t.Fatalf("%+v", res)
				}
				if i := e.sidecar("IMG_0401.jpg"); rating(t, i) != 5 || !reflect.DeepEqual(i.Labels, []int{3}) {
					t.Fatalf("%+v", i)
				}
				if _, err := os.Stat(xmp.SidecarPath(filepath.Join(e.dir, "pier.jpg"))); err == nil {
					t.Fatal("a sidecar was made under the server's name")
				}
				st := e.state()
				if _, ok := st.Files["pier.jpg"]; ok || st.Files["IMG_0401.jpg"].Stars != 5 || len(st.Pending) != 0 {
					t.Fatalf("%+v", st)
				}
				if res := e.pull(PullOptions{Since: "last"}); len(res.Renamed) != 0 || len(res.Written) != 0 || len(res.Missing) != 0 {
					t.Fatalf("second pull: %+v", res)
				}
			},
		},
		{
			name:  "a rename alone is reported and writes nothing",
			setup: func(e *env, a *testserver.Asset) { e.srv.Rename(a, "pier.jpg") },
			check: func(t *testing.T, e *env, res *PullResult) {
				if len(res.Renamed) != 1 || len(res.Written) != 0 || res.UpToDate != 1 || len(res.Missing) != 0 {
					t.Fatalf("%+v", res)
				}
			},
		},
		{
			name: "rename and a change here is a change like any other: kept",
			setup: func(e *env, a *testserver.Asset) {
				e.edit("IMG_0401.jpg", n(1), nil)
				e.srv.Rename(a, "pier.jpg")
			},
			check: func(t *testing.T, e *env, res *PullResult) {
				if len(res.Renamed) != 1 || len(res.Written) != 0 || len(res.Conflicts) != 0 || !reflect.DeepEqual(res.Kept, []string{"IMG_0401.jpg"}) {
					t.Fatalf("%+v", res)
				}
				if rating(t, e.sidecar("IMG_0401.jpg")) != 1 {
					t.Fatal("the local change is gone")
				}
			},
		},
		{
			name: "rename and a change on both sides is a conflict under the local name",
			setup: func(e *env, a *testserver.Asset) {
				e.edit("IMG_0401.jpg", n(1), nil)
				e.srv.Rename(a, "pier.jpg")
				e.srv.Mark(a, 5, "red", "", false, true)
			},
			check: func(t *testing.T, e *env, res *PullResult) {
				if len(res.Renamed) != 1 || len(res.Conflicts) != 1 || res.Conflicts[0].Filename != "IMG_0401.jpg" || len(res.Written) != 0 {
					t.Fatalf("%+v", res)
				}
				if p, ok := e.state().Pending["IMG_0401.jpg"]; !ok || p.Reason != "conflict" {
					t.Fatalf("%+v", e.state().Pending)
				}
				if rating(t, e.sidecar("IMG_0401.jpg")) != 1 {
					t.Fatal("the file was touched")
				}
			},
		},
	}
	for _, tc := range tests {
		t.Run(tc.name, func(t *testing.T) {
			e := newEnv(t)
			a := e.srv.Add("IMG_0401.jpg")
			e.file("IMG_0401.jpg")
			e.srv.Mark(a, 3, "red", "", false, true)
			e.pull(PullOptions{})
			tc.setup(e, a)
			tc.check(t, e, e.pull(PullOptions{Since: "last"}))
		})
	}
}

func TestPullRenameWhileTheFileIsMissingKeepsTheLocalName(t *testing.T) {
	e := newEnv(t)
	a := e.srv.Add("IMG_0402.jpg")
	e.srv.Mark(a, 2, "", "", false, true)
	if res := e.pull(PullOptions{}); !reflect.DeepEqual(res.Missing, []string{"IMG_0402.jpg"}) {
		t.Fatalf("%+v", res)
	}
	e.srv.Rename(a, "pier.jpg")
	e.srv.Mark(a, 4, "", "", false, true)
	res := e.pull(PullOptions{Since: "last"})
	if !reflect.DeepEqual(res.Renamed, []RenamedFile{{Local: "IMG_0402.jpg", Server: "pier.jpg"}}) ||
		!reflect.DeepEqual(res.Missing, []string{"IMG_0402.jpg"}) || res.Items != 1 {
		t.Fatalf("%+v", res)
	}
	if p := e.state().Pending; len(p) != 1 || p["IMG_0402.jpg"].Stars != 4 {
		t.Fatalf("%+v", p)
	}
	e.file("IMG_0402.jpg") // imported later, under its old name
	res = e.pull(PullOptions{Since: "last"})
	if len(res.Missing) != 0 || len(res.Renamed) != 0 || len(res.Written) != 1 || rating(t, e.sidecar("IMG_0402.jpg")) != 4 || len(e.state().Pending) != 0 {
		t.Fatalf("%+v %+v", res, e.state())
	}
}

func TestPullRenamedToANameFoundHereStillFollowsTheId(t *testing.T) {
	e := newEnv(t)
	a := e.srv.Add("IMG_0401.jpg")
	e.file("IMG_0401.jpg")
	e.file("pier.jpg") // an unrelated local file that has the new name
	e.srv.Mark(a, 3, "", "", false, true)
	e.pull(PullOptions{})
	e.srv.Rename(a, "pier.jpg")
	e.srv.Mark(a, 4, "", "", false, true)
	e.pull(PullOptions{Since: "last"})
	if rating(t, e.sidecar("IMG_0401.jpg")) != 4 {
		t.Fatal("the linked file was not updated")
	}
	if _, err := os.Stat(xmp.SidecarPath(filepath.Join(e.dir, "pier.jpg"))); err == nil {
		t.Fatal("the unrelated file was written")
	}
}

func TestPushAfterARenameSendsTheChangeForTheRightAsset(t *testing.T) {
	e := newEnv(t)
	as := e.pulled("IMG_0401.jpg", "IMG_0402.jpg")
	e.srv.Mark(as["IMG_0401.jpg"], 3, "", "", false, true)
	e.pull(PullOptions{})
	e.srv.Rename(as["IMG_0401.jpg"], "pier.jpg")
	e.pull(PullOptions{Since: "last"})
	e.edit("IMG_0401.jpg", n(5), nil)
	res := e.push(PushOptions{})
	if res.Applied != 1 || len(res.Conflicts) != 0 || len(res.Planned) != 1 || res.Planned[0].Filename != "IMG_0401.jpg" {
		t.Fatalf("%+v", res)
	}
	changes := e.srv.ApplyBodies[0]["changes"].([]any)
	c := changes[0].(map[string]any)
	if len(changes) != 1 || c["assetId"] != as["IMG_0401.jpg"].ID || c["stars"] != float64(5) {
		t.Fatalf("%v", changes)
	}
	if as["IMG_0401.jpg"].Stars != 5 || as["IMG_0401.jpg"].Filename != "pier.jpg" {
		t.Fatal("not applied")
	}
	if f := e.state().Files["IMG_0401.jpg"]; f.Stars != 5 || f.AssetID != as["IMG_0401.jpg"].ID {
		t.Fatalf("%+v", e.state().Files)
	}
	if again := e.push(PushOptions{}); len(again.Planned) != 0 {
		t.Fatalf("%+v", again)
	}
}

func TestPushRatingsFileAcceptsLocalAndServerNameAfterARename(t *testing.T) {
	tests := []struct {
		name, filename string
	}{
		{"local name from the state", "IMG_0401.jpg"},
		{"current server name", "pier.jpg"},
	}
	for _, tc := range tests {
		t.Run(tc.name, func(t *testing.T) {
			e := newEnv(t)
			a := e.srv.Add("IMG_0401.jpg")
			e.file("IMG_0401.jpg")
			e.srv.Mark(a, 3, "", "", false, true)
			e.pull(PullOptions{})
			e.srv.Rename(a, "pier.jpg")
			file := writeJSON(t, []map[string]any{{"filename": tc.filename, "stars": 5}})
			if res := e.push(PushOptions{RatingsFile: file}); res.Applied != 1 {
				t.Fatalf("%+v", res)
			}
			c := e.srv.ApplyBodies[0]["changes"].([]any)[0].(map[string]any)
			if c["assetId"] != a.ID || a.Stars != 5 {
				t.Fatalf("%v", c)
			}
		})
	}
}
