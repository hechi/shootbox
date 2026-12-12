// SPDX-License-Identifier: MIT

package revise

import (
	"bytes"
	"context"
	"crypto/sha256"
	"encoding/hex"
	"os"
	"path/filepath"
	"strings"
	"testing"

	"github.com/shootbox/shootbox/cli/internal/api"
	"github.com/shootbox/shootbox/cli/internal/syncer"
	"github.com/shootbox/shootbox/cli/internal/testserver"
)

func setup(t *testing.T) (*testserver.Server, *api.Client, string) {
	t.Helper()
	srv := testserver.New("Summer campaign")
	t.Cleanup(srv.Close)
	c, err := api.New(srv.URL, testserver.Key)
	if err != nil {
		t.Fatal(err)
	}
	return srv, c, t.TempDir()
}

func file(t *testing.T, dir, name string, size int) []byte {
	t.Helper()
	data := make([]byte, size)
	for i := range data {
		data[i] = byte(i*7 + size)
	}
	if err := os.WriteFile(filepath.Join(dir, name), data, 0o644); err != nil {
		t.Fatal(err)
	}
	return data
}

func TestReviseUploadsInPartsWithAChecksumAndDescribesTheRevision(t *testing.T) {
	srv, c, dir := setup(t)
	a := srv.Add("IMG_0406.jpg")
	data := file(t, dir, "IMG_0406.jpg", 2500) // three parts of 1024
	var seen []int
	res, err := Revise(context.Background(), c, Options{
		ShootID: srv.ShootID, Files: []string{filepath.Join(dir, "IMG_0406.jpg")},
		Label: "Retouched", Note: "Skin softened", Hidden: true, NoNotify: true, Resolves: []string{"c1", "c2"},
		Progress: func(_ string, part, parts int) { seen = append(seen, part*10+parts) },
	})
	if err != nil {
		t.Fatal(err)
	}
	if len(res) != 1 || res[0].Revision != 2 || res[0].Parts != 3 || res[0].Bytes != 2500 || res[0].Asset != "IMG_0406.jpg" {
		t.Fatalf("%+v", res)
	}
	if len(seen) != 3 || seen[2] != 33 {
		t.Fatalf("%v", seen)
	}
	rev := srv.Revisions[0]
	if rev.AssetID != a.ID || !rev.Complete || !bytes.Equal(rev.Data, data) {
		t.Fatalf("%+v", rev)
	}
	sum := sha256.Sum256(data)
	up := rev.Request["upload"].(map[string]any)
	if up["sha256"] != hex.EncodeToString(sum[:]) || up["contentType"] != "image/jpeg" || up["filename"] != "IMG_0406.jpg" || up["size"] != float64(2500) {
		t.Fatalf("%v", up)
	}
	r := rev.Request
	if r["label"] != "Retouched" || r["note"] != "Skin softened" || r["notifyClient"] != false || r["visibleToClient"] != false {
		t.Fatalf("%v", r)
	}
	if ids := r["resolvesCommentIds"].([]any); len(ids) != 2 || ids[0] != "c1" {
		t.Fatalf("%v", r)
	}
}

func TestReviseDefaultsTellTheClientAndShowTheRevision(t *testing.T) {
	srv, c, dir := setup(t)
	srv.Add("IMG_0406.jpg")
	file(t, dir, "IMG_0406.jpg", 10)
	if _, err := Revise(context.Background(), c, Options{ShootID: srv.ShootID, Files: []string{filepath.Join(dir, "IMG_0406.jpg")}}); err != nil {
		t.Fatal(err)
	}
	r := srv.Revisions[0].Request
	if r["notifyClient"] != true || r["visibleToClient"] != true {
		t.Fatalf("%v", r)
	}
	for _, k := range []string{"label", "note", "resolvesCommentIds"} {
		if _, has := r[k]; has {
			t.Fatalf("%s should be left out: %v", k, r)
		}
	}
}

func TestReviseSendsAPartAgainWhenTheServerIsBusy(t *testing.T) {
	srv, c, dir := setup(t)
	srv.Add("IMG_0406.jpg")
	data := file(t, dir, "IMG_0406.jpg", 1500)
	srv.FailParts = 2
	if _, err := Revise(context.Background(), c, Options{ShootID: srv.ShootID, Files: []string{filepath.Join(dir, "IMG_0406.jpg")}}); err != nil {
		t.Fatal(err)
	}
	if !bytes.Equal(srv.Revisions[0].Data, data) {
		t.Fatal("the data is wrong")
	}
	srv.FailParts = 10
	_, err := Revise(context.Background(), c, Options{ShootID: srv.ShootID, Files: []string{filepath.Join(dir, "IMG_0406.jpg")}, Retries: 1})
	if err == nil || !strings.Contains(err.Error(), "part 1 of 2") {
		t.Fatalf("%v", err)
	}
}

func TestReviseMatchesByStemOrWithAnExplicitName(t *testing.T) {
	srv, c, dir := setup(t)
	srv.Add("IMG_0406.jpg")
	srv.Add("IMG_0407.jpg")
	file(t, dir, "IMG_0406.png", 10)
	file(t, dir, "edit-final.tif", 10)
	if _, err := Revise(context.Background(), c, Options{ShootID: srv.ShootID, Files: []string{filepath.Join(dir, "IMG_0406.png")}}); err == nil {
		t.Fatal("by name, a png is not the jpg")
	}
	if res, err := Revise(context.Background(), c, Options{ShootID: srv.ShootID, Match: syncer.ByStem, Files: []string{filepath.Join(dir, "IMG_0406.png")}}); err != nil || res[0].Asset != "IMG_0406.jpg" {
		t.Fatalf("%+v %v", res, err)
	}
	if res, err := Revise(context.Background(), c, Options{ShootID: srv.ShootID, Asset: "img_0407.jpg", Files: []string{filepath.Join(dir, "edit-final.tif")}}); err != nil || res[0].Asset != "IMG_0407.jpg" {
		t.Fatalf("%+v %v", res, err)
	}
	if srv.Revisions[1].Request["upload"].(map[string]any)["contentType"] != "image/tiff" {
		t.Fatal("tiff")
	}
}

func TestReviseChecksEverythingBeforeSendingAnything(t *testing.T) {
	srv, c, dir := setup(t)
	srv.Add("IMG_0406.jpg")
	srv.Add("DUP.jpg")
	srv.Add("DUP.jpg")
	file(t, dir, "IMG_0406.jpg", 10)
	file(t, dir, "NOPE.jpg", 10)
	file(t, dir, "DUP.jpg", 10)
	file(t, dir, "notes.txt", 10)
	_, err := Revise(context.Background(), c, Options{ShootID: srv.ShootID, Files: []string{
		filepath.Join(dir, "IMG_0406.jpg"), filepath.Join(dir, "NOPE.jpg"), filepath.Join(dir, "DUP.jpg"),
		filepath.Join(dir, "notes.txt"), filepath.Join(dir, "missing.jpg"),
	}})
	if err == nil {
		t.Fatal("expected an error")
	}
	for _, want := range []string{"NOPE.jpg: no file of that name", "DUP.jpg: 2 files", "notes.txt: only jpg", "missing.jpg: not a file"} {
		if !strings.Contains(err.Error(), want) {
			t.Fatalf("%q is missing from:\n%v", want, err)
		}
	}
	if len(srv.Revisions) != 0 {
		t.Fatal("something was sent")
	}
}

func TestReviseRefusesTwoFilesForTheSameAsset(t *testing.T) {
	srv, c, dir := setup(t)
	srv.Add("IMG_0406.jpg")
	file(t, dir, "IMG_0406.jpg", 10)
	file(t, dir, "IMG_0406.png", 10)
	_, err := Revise(context.Background(), c, Options{ShootID: srv.ShootID, Match: syncer.ByStem, Files: []string{
		filepath.Join(dir, "IMG_0406.jpg"), filepath.Join(dir, "IMG_0406.png"),
	}})
	if err == nil || !strings.Contains(err.Error(), "same file") {
		t.Fatalf("%v", err)
	}
}

func TestReviseOptionsAreChecked(t *testing.T) {
	srv, c, dir := setup(t)
	srv.Add("A.jpg")
	file(t, dir, "A.jpg", 1)
	file(t, dir, "B.jpg", 1)
	if _, err := Revise(context.Background(), c, Options{ShootID: srv.ShootID}); err == nil {
		t.Fatal("no files")
	}
	if _, err := Revise(context.Background(), c, Options{ShootID: srv.ShootID, Asset: "A.jpg", Files: []string{filepath.Join(dir, "A.jpg"), filepath.Join(dir, "B.jpg")}}); err == nil {
		t.Fatal("--asset with two files")
	}
}

func TestReviseDryRunSendsNothing(t *testing.T) {
	srv, c, dir := setup(t)
	srv.Add("IMG_0406.jpg")
	file(t, dir, "IMG_0406.jpg", 10)
	res, err := Revise(context.Background(), c, Options{ShootID: srv.ShootID, DryRun: true, Files: []string{filepath.Join(dir, "IMG_0406.jpg")}})
	if err != nil || len(res) != 1 || !res[0].DryRun || len(srv.Revisions) != 0 {
		t.Fatalf("%+v %v", res, err)
	}
}

func TestContentType(t *testing.T) {
	for name, want := range map[string]string{"a.JPG": "image/jpeg", "a.jpeg": "image/jpeg", "a.png": "image/png", "a.tiff": "image/tiff", "a.mp4": "video/mp4", "a.MOV": "video/quicktime"} {
		if got, ok := ContentType(name); !ok || got != want {
			t.Fatalf("%s: %q %v", name, got, ok)
		}
	}
	if _, ok := ContentType("a.cr2"); ok {
		t.Fatal("cr2")
	}
}
