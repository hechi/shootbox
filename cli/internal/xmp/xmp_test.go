// SPDX-License-Identifier: MIT

package xmp

import (
	"os"
	"path/filepath"
	"reflect"
	"strings"
	"testing"
)

const darktableSidecar = `<?xml version="1.0" encoding="UTF-8"?>
<x:xmpmeta xmlns:x="adobe:ns:meta/" x:xmptk="XMP Core 4.4.0-Exiv2">
 <rdf:RDF xmlns:rdf="http://www.w3.org/1999/02/22-rdf-syntax-ns#">
  <rdf:Description rdf:about=""
    xmlns:exif="http://ns.adobe.com/exif/1.0/"
    xmlns:xmp="http://ns.adobe.com/xap/1.0/"
    xmlns:xmpMM="http://ns.adobe.com/xap/1.0/mm/"
    xmlns:darktable="http://darktable.sf.net/"
   exif:DateTimeOriginal="2026:12:01 10:00:00"
   xmp:Rating="1"
   xmpMM:DerivedFrom="IMG_0406.CR2"
   darktable:xmp_version="5"
   darktable:history_end="1">
   <darktable:history>
    <rdf:Seq>
     <rdf:li
      darktable:num="0"
      darktable:operation="exposure"
      darktable:params="gz12eJxjYGBgkGAAgRNODFCQtGNS1ECAyKSZgA3yIk5hDoCAf8DQRLtYhwEbCkLfgDOCFNQz"
      darktable:multi_priority="0"/>
    </rdf:Seq>
   </darktable:history>
  </rdf:Description>
 </rdf:RDF>
</x:xmpmeta>
`

func write(t *testing.T, content string) string {
	t.Helper()
	p := filepath.Join(t.TempDir(), "IMG_0406.CR2.xmp")
	if err := os.WriteFile(p, []byte(content), 0o640); err != nil {
		t.Fatal(err)
	}
	return p
}

func read(t *testing.T, p string) string {
	t.Helper()
	b, err := os.ReadFile(p)
	if err != nil {
		t.Fatal(err)
	}
	return string(b)
}

func ptr(n int) *int { return &n }

func labels(l ...int) *[]int { return &l }

func TestSidecarPathAddsXmpToTheFileName(t *testing.T) {
	if got := SidecarPath("/p/IMG_1.CR2"); got != "/p/IMG_1.CR2.xmp" {
		t.Fatal(got)
	}
}

func TestLabelNumbersFollowDarktable(t *testing.T) {
	for i, name := range []string{"red", "yellow", "green", "blue", "purple"} {
		if n, ok := LabelIndex(name); !ok || n != i {
			t.Fatalf("%s: %d %v", name, n, ok)
		}
	}
	if _, ok := LabelIndex("orange"); ok {
		t.Fatal("orange is not a label")
	}
	if n, ok := LabelIndex("Green"); !ok || n != 2 {
		t.Fatal("case should not matter")
	}
}

func TestReadMissingFileIsNotAnError(t *testing.T) {
	info, err := Read(filepath.Join(t.TempDir(), "none.xmp"))
	if err != nil || info.Exists || info.Rating != nil || info.Labels != nil {
		t.Fatalf("%+v %v", info, err)
	}
}

func TestReadDarktableSidecar(t *testing.T) {
	info, err := Read(write(t, darktableSidecar))
	if err != nil || !info.Exists || info.Rating == nil || *info.Rating != 1 || len(info.Labels) != 0 {
		t.Fatalf("%+v %v", info, err)
	}
}

func TestReadLabelsRatingAsElementAndSingleQuotes(t *testing.T) {
	doc := `<x:xmpmeta xmlns:x="adobe:ns:meta/"><rdf:RDF xmlns:rdf="r"><rdf:Description rdf:about='' xmlns:xmp='http://ns.adobe.com/xap/1.0/' xmlns:darktable='http://darktable.sf.net/'>
<xmp:Rating>-1</xmp:Rating>
<darktable:colorlabels><rdf:Seq><rdf:li>3</rdf:li><rdf:li>0</rdf:li><rdf:li>3</rdf:li><rdf:li>9</rdf:li></rdf:Seq></darktable:colorlabels>
</rdf:Description></rdf:RDF></x:xmpmeta>`
	info, err := Read(write(t, doc))
	if err != nil || info.Rating == nil || *info.Rating != -1 || !reflect.DeepEqual(info.Labels, []int{0, 3}) {
		t.Fatalf("%+v %v", info, err)
	}
	attr := strings.Replace(darktableSidecar, `xmp:Rating="1"`, `xmp:Rating='4'`, 1)
	info, _ = Read(write(t, attr))
	if info.Rating == nil || *info.Rating != 4 {
		t.Fatalf("%+v", info)
	}
}

func TestWriteChangesOnlyRatingAndLabelsOfADarktableSidecar(t *testing.T) {
	p := write(t, darktableSidecar)
	changed, err := Write(p, Edit{Rating: ptr(4), Labels: labels(2)})
	if err != nil || !changed {
		t.Fatalf("%v %v", changed, err)
	}
	got := read(t, p)
	info, _ := Read(p)
	if *info.Rating != 4 || !reflect.DeepEqual(info.Labels, []int{2}) {
		t.Fatalf("%+v\n%s", info, got)
	}
	if !strings.Contains(got, `xmp:Label="Green"`) {
		t.Fatalf("no text label:\n%s", got)
	}
	// taking the same things away again gives back exactly what was there
	if _, err := Write(p, Edit{Rating: ptr(1), Labels: labels()}); err != nil {
		t.Fatal(err)
	}
	if read(t, p) != darktableSidecar {
		t.Fatalf("something else changed:\n%s", read(t, p))
	}
	Write(p, Edit{Rating: ptr(4), Labels: labels(2)})
	if !strings.Contains(got, `darktable:params="gz12eJxjYGBgkGAAgRNODFCQtGNS1ECAyKSZgA3yIk5hDoCAf8DQRLtYhwEbCkLfgDOCFNQz"`) {
		t.Fatal("the history was touched")
	}
	if st, _ := os.Stat(p); st.Mode().Perm() != 0o640 {
		t.Fatalf("the mode changed: %v", st.Mode())
	}
}

func TestWriteSameValuesDoesNotTouchTheFile(t *testing.T) {
	p := write(t, darktableSidecar)
	if _, err := Write(p, Edit{Rating: ptr(3), Labels: labels(1)}); err != nil {
		t.Fatal(err)
	}
	before := read(t, p)
	st1, _ := os.Stat(p)
	changed, err := Write(p, Edit{Rating: ptr(3), Labels: labels(1)})
	if err != nil || changed || read(t, p) != before {
		t.Fatalf("%v %v", changed, err)
	}
	st2, _ := os.Stat(p)
	if !st1.ModTime().Equal(st2.ModTime()) {
		t.Fatal("the file was rewritten")
	}
}

func TestWriteReplacesLabelsAndCanRemoveThem(t *testing.T) {
	p := write(t, darktableSidecar)
	Write(p, Edit{Labels: labels(0, 4)})
	if info, _ := Read(p); !reflect.DeepEqual(info.Labels, []int{0, 4}) {
		t.Fatalf("%+v", info)
	}
	if strings.Contains(read(t, p), "xmp:Label=") {
		t.Fatal("two labels have no single text")
	}
	Write(p, Edit{Labels: labels(1)})
	if info, _ := Read(p); !reflect.DeepEqual(info.Labels, []int{1}) {
		t.Fatalf("%+v", info)
	}
	Write(p, Edit{Labels: labels()})
	got := read(t, p)
	if info, _ := Read(p); len(info.Labels) != 0 || strings.Contains(got, "colorlabels") || strings.Contains(got, "xmp:Label") {
		t.Fatalf("%+v\n%s", info, got)
	}
	if *mustRead(t, p).Rating != 1 {
		t.Fatal("the rating changed")
	}
}

func mustRead(t *testing.T, p string) Info {
	t.Helper()
	i, err := Read(p)
	if err != nil {
		t.Fatal(err)
	}
	return i
}

func TestWriteLeavesAnotherToolsLabelText(t *testing.T) {
	doc := strings.Replace(darktableSidecar, `xmp:Rating="1"`, "xmp:Rating=\"1\"\n   xmp:Label=\"Approved\"", 1)
	p := write(t, doc)
	Write(p, Edit{Labels: labels()})
	if !strings.Contains(read(t, p), `xmp:Label="Approved"`) {
		t.Fatal("a label of another tool was removed")
	}
}

func TestWriteCreatesASidecar(t *testing.T) {
	p := filepath.Join(t.TempDir(), "IMG_1.jpg.xmp")
	changed, err := Write(p, Edit{Rating: ptr(5), Labels: labels(3)})
	if err != nil || !changed {
		t.Fatalf("%v %v", changed, err)
	}
	info := mustRead(t, p)
	if *info.Rating != 5 || !reflect.DeepEqual(info.Labels, []int{3}) {
		t.Fatalf("%+v", info)
	}
	got := read(t, p)
	for _, want := range []string{`xmlns:xmp="http://ns.adobe.com/xap/1.0/"`, `xmlns:darktable="http://darktable.sf.net/"`, `xmp:Label="Blue"`, "<x:xmpmeta", "</x:xmpmeta>"} {
		if !strings.Contains(got, want) {
			t.Fatalf("missing %s:\n%s", want, got)
		}
	}
}

func TestWriteDoesNotCreateAnEmptySidecar(t *testing.T) {
	p := filepath.Join(t.TempDir(), "IMG_1.jpg.xmp")
	for _, e := range []Edit{{}, {Labels: labels()}} {
		changed, err := Write(p, e)
		if err != nil || changed {
			t.Fatalf("%v %v", changed, err)
		}
	}
	if _, err := os.Stat(p); err == nil {
		t.Fatal("a file was created")
	}
}

func TestWriteHandlesRatingAsElementAndSelfClosingDescription(t *testing.T) {
	elem := `<x:xmpmeta xmlns:x="adobe:ns:meta/"><rdf:RDF xmlns:rdf="r"><rdf:Description rdf:about="" xmlns:xmp="http://ns.adobe.com/xap/1.0/"><xmp:Rating>2</xmp:Rating></rdf:Description></rdf:RDF></x:xmpmeta>`
	p := write(t, elem)
	Write(p, Edit{Rating: ptr(5)})
	if got := read(t, p); !strings.Contains(got, "<xmp:Rating>5</xmp:Rating>") || strings.Contains(got, `xmp:Rating="`) {
		t.Fatal(got)
	}
	closed := `<x:xmpmeta xmlns:x="adobe:ns:meta/"><rdf:RDF xmlns:rdf="r"><rdf:Description rdf:about=""/></rdf:RDF></x:xmpmeta>`
	p = write(t, closed)
	if _, err := Write(p, Edit{Rating: ptr(3), Labels: labels(0)}); err != nil {
		t.Fatal(err)
	}
	info := mustRead(t, p)
	if *info.Rating != 3 || !reflect.DeepEqual(info.Labels, []int{0}) {
		t.Fatalf("%+v\n%s", info, read(t, p))
	}
	got := read(t, p)
	if !strings.Contains(got, `xmlns:xmp=`) || !strings.Contains(got, `xmlns:darktable=`) || !strings.Contains(got, "</rdf:Description>") {
		t.Fatal(got)
	}
}

func TestWriteRefusesWhatIsNotASidecarAndBadValues(t *testing.T) {
	p := write(t, "this is not xml")
	if _, err := Write(p, Edit{Rating: ptr(3)}); err == nil {
		t.Fatal("expected an error")
	}
	if read(t, p) != "this is not xml" {
		t.Fatal("the file was changed")
	}
	good := write(t, darktableSidecar)
	if _, err := Write(good, Edit{Rating: ptr(6)}); err == nil {
		t.Fatal("rating 6")
	}
	if _, err := Write(good, Edit{Labels: labels(5)}); err == nil {
		t.Fatal("label 5")
	}
	if read(t, good) != darktableSidecar {
		t.Fatal("the file was changed")
	}
}

func TestRejectedRatingCanBeWritten(t *testing.T) {
	p := write(t, darktableSidecar)
	Write(p, Edit{Rating: ptr(-1)})
	if *mustRead(t, p).Rating != -1 {
		t.Fatal("not rejected")
	}
}

func TestNoTemporaryFilesAreLeftBehind(t *testing.T) {
	p := write(t, darktableSidecar)
	Write(p, Edit{Rating: ptr(2)})
	entries, _ := os.ReadDir(filepath.Dir(p))
	if len(entries) != 1 {
		t.Fatalf("%d files", len(entries))
	}
}

func TestLabelSetsAreNamedInDarktablesOrder(t *testing.T) {
	if got := Key([]int{3, 0, 3}); got != "red,blue" {
		t.Fatalf("%q", got)
	}
	if got := Key(nil); got != "" {
		t.Fatalf("%q", got)
	}
	if got := Names([]int{4, 9, -1, 2}); !reflect.DeepEqual(got, []string{"green", "purple"}) {
		t.Fatalf("%v", got)
	}
	got, err := ParseNames([]string{"Blue", " red ", "blue"})
	if err != nil || !reflect.DeepEqual(got, []string{"red", "blue"}) {
		t.Fatalf("%v %v", got, err)
	}
	if got, err := ParseNames(nil); err != nil || got != nil {
		t.Fatalf("%v %v", got, err)
	}
	if _, err := ParseNames([]string{"red", "orange"}); err == nil || !strings.Contains(err.Error(), "orange") {
		t.Fatalf("%v", err)
	}
}
