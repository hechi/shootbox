// SPDX-License-Identifier: MIT

// Package xmp reads and changes the rating and color labels in XMP sidecar files, the way Darktable keeps them.
//
// A sidecar can hold a lot more than that: the history of an edit, for example. Nothing but the rating and the
// color labels is touched. The rest of the file stays byte for byte as it was.
package xmp

import (
	"errors"
	"fmt"
	"os"
	"path/filepath"
	"regexp"
	"sort"
	"strconv"
	"strings"
)

// Labels are the color labels in the order Darktable numbers them: red is 0 and purple is 4.
var Labels = []string{"red", "yellow", "green", "blue", "purple"}

// LabelIndex returns the number of a label.
func LabelIndex(name string) (int, bool) {
	for i, l := range Labels {
		if l == strings.ToLower(name) {
			return i, true
		}
	}
	return 0, false
}

// Names are the names of label numbers, in the order of the numbers.
func Names(indexes []int) []string {
	sorted := append([]int(nil), indexes...)
	sort.Ints(sorted)
	var out []string
	for _, i := range sorted {
		if i >= 0 && i < len(Labels) && (len(out) == 0 || out[len(out)-1] != Labels[i]) {
			out = append(out, Labels[i])
		}
	}
	return out
}

// Key is a set of label numbers as one text that can be compared and kept: the names in Darktable's order, separated
// by commas ("red,blue"). No label is "".
func Key(indexes []int) string { return strings.Join(Names(indexes), ",") }

// ParseNames checks a list of color label names and returns them in Darktable's order, each once. Capitals do not
// matter. An empty list is no label.
func ParseNames(names []string) ([]string, error) {
	var idx []int
	for _, n := range names {
		i, ok := LabelIndex(strings.TrimSpace(n))
		if !ok {
			return nil, fmt.Errorf("%q is not a color label (%s)", n, strings.Join(Labels, ", "))
		}
		idx = append(idx, i)
	}
	return Names(idx), nil
}

// SidecarPath is the sidecar of an image: its name with .xmp added, which is what Darktable does.
func SidecarPath(image string) string { return image + ".xmp" }

// Info is what a sidecar says about rating and color labels.
type Info struct {
	// Exists is false when there is no sidecar yet.
	Exists bool
	// Rating is nil when the sidecar has none. Darktable uses -1 for rejected.
	Rating *int
	// Labels are the color label numbers, sorted. Darktable can have several.
	Labels []int
}

var (
	attrRating  = regexp.MustCompile(`\bxmp:Rating=(?:"([^"]*)"|'([^']*)')`)
	elemRating  = regexp.MustCompile(`<xmp:Rating>\s*(-?\d+)\s*</xmp:Rating>`)
	attrLabel   = regexp.MustCompile(`\s+xmp:Label=(?:"([^"]*)"|'([^']*)')`)
	elemLabels  = regexp.MustCompile(`(?s)[ \t]*<darktable:colorlabels\s*/>\n?|[ \t]*<darktable:colorlabels>.*?</darktable:colorlabels>\n?`)
	labelItem   = regexp.MustCompile(`<rdf:li>\s*(\d+)\s*</rdf:li>`)
	descStart   = regexp.MustCompile(`(?s)<rdf:Description\b([^>]*?)(/?)>`)
	descEnd     = "</rdf:Description>"
	nsXMP       = `xmlns:xmp="http://ns.adobe.com/xap/1.0/"`
	nsDarktable = `xmlns:darktable="http://darktable.sf.net/"`
)

// Read reads a sidecar. A missing file is not an error: Exists is false then.
func Read(path string) (Info, error) {
	data, err := os.ReadFile(path)
	if errors.Is(err, os.ErrNotExist) {
		return Info{}, nil
	}
	if err != nil {
		return Info{}, err
	}
	return parse(string(data)), nil
}

func parse(doc string) Info {
	info := Info{Exists: true}
	if m := attrRating.FindStringSubmatch(doc); m != nil {
		if n, err := strconv.Atoi(strings.TrimSpace(m[1] + m[2])); err == nil {
			info.Rating = &n
		}
	} else if m := elemRating.FindStringSubmatch(doc); m != nil {
		if n, err := strconv.Atoi(m[1]); err == nil {
			info.Rating = &n
		}
	}
	if el := elemLabels.FindString(doc); el != "" {
		seen := map[int]bool{}
		for _, m := range labelItem.FindAllStringSubmatch(el, -1) {
			if n, err := strconv.Atoi(m[1]); err == nil && n >= 0 && n < len(Labels) && !seen[n] {
				seen[n] = true
				info.Labels = append(info.Labels, n)
			}
		}
		sort.Ints(info.Labels)
	}
	return info
}

// Edit says what to change. A nil field is left as it is. An empty, non-nil Labels removes all labels.
type Edit struct {
	Rating *int
	Labels *[]int
}

// Write applies an edit to a sidecar and creates it if it does not exist. It returns whether the file changed.
// The file is replaced in one step, so a crash cannot leave half a sidecar.
func Write(path string, e Edit) (bool, error) {
	if e.Rating == nil && e.Labels == nil {
		return false, nil
	}
	if e.Rating != nil && (*e.Rating < -1 || *e.Rating > 5) {
		return false, fmt.Errorf("rating %d is not from -1 to 5", *e.Rating)
	}
	if e.Labels != nil {
		for _, l := range *e.Labels {
			if l < 0 || l >= len(Labels) {
				return false, fmt.Errorf("color label %d does not exist", l)
			}
		}
	}
	old, err := os.ReadFile(path)
	mode := os.FileMode(0o644)
	var doc string
	switch {
	case errors.Is(err, os.ErrNotExist):
		doc = ""
	case err != nil:
		return false, err
	default:
		doc = string(old)
		if st, err := os.Stat(path); err == nil {
			mode = st.Mode().Perm()
		}
	}
	var next string
	if doc == "" {
		if e.Rating == nil && (e.Labels == nil || len(*e.Labels) == 0) {
			return false, nil
		}
		next = newDocument(e)
	} else {
		next, err = edit(doc, e)
		if err != nil {
			return false, fmt.Errorf("%s: %w", path, err)
		}
	}
	if next == doc {
		return false, nil
	}
	return true, replaceFile(path, []byte(next), mode)
}

func replaceFile(path string, data []byte, mode os.FileMode) error {
	tmp, err := os.CreateTemp(filepath.Dir(path), ".shootbox-*.xmp")
	if err != nil {
		return err
	}
	defer os.Remove(tmp.Name())
	if _, err := tmp.Write(data); err != nil {
		tmp.Close()
		return err
	}
	if err := tmp.Chmod(mode); err != nil {
		tmp.Close()
		return err
	}
	if err := tmp.Close(); err != nil {
		return err
	}
	return os.Rename(tmp.Name(), path)
}

func newDocument(e Edit) string {
	var attrs strings.Builder
	if e.Rating != nil {
		fmt.Fprintf(&attrs, "\n   xmp:Rating=\"%d\"", *e.Rating)
	}
	var body string
	if e.Labels != nil && len(*e.Labels) > 0 {
		attrs.WriteString(fmt.Sprintf("\n   xmp:Label=\"%s\"", labelText(*e.Labels)))
		body = "\n" + labelElement(*e.Labels)
	}
	return `<?xpacket begin="` + "\ufeff" + `" id="W5M0MpCehiHzreSzNTczkc9d"?>
<x:xmpmeta xmlns:x="adobe:ns:meta/" x:xmptk="shootbox">
 <rdf:RDF xmlns:rdf="http://www.w3.org/1999/02/22-rdf-syntax-ns#">
  <rdf:Description rdf:about=""
    ` + nsXMP + `
    ` + nsDarktable + attrs.String() + `>` + body + `
  </rdf:Description>
 </rdf:RDF>
</x:xmpmeta>
<?xpacket end="w"?>
`
}

func labelText(labels []int) string {
	if len(labels) != 1 {
		return ""
	}
	n := Labels[labels[0]]
	return strings.ToUpper(n[:1]) + n[1:]
}

func labelElement(labels []int) string {
	sorted := append([]int(nil), labels...)
	sort.Ints(sorted)
	var b strings.Builder
	b.WriteString("   <darktable:colorlabels>\n    <rdf:Seq>\n")
	for _, l := range sorted {
		fmt.Fprintf(&b, "     <rdf:li>%d</rdf:li>\n", l)
	}
	b.WriteString("    </rdf:Seq>\n   </darktable:colorlabels>")
	return b.String()
}

func edit(doc string, e Edit) (string, error) {
	loc := descStart.FindStringSubmatchIndex(doc)
	if loc == nil {
		return "", errors.New("this does not look like an XMP sidecar: there is no rdf:Description")
	}
	// loc: whole match, attributes, self-closing slash
	attrs := doc[loc[2]:loc[3]]
	selfClosing := loc[5] > loc[4]
	if e.Rating != nil {
		attrs = setRating(doc, attrs, *e.Rating)
	}
	if e.Labels != nil {
		attrs = setLabelText(attrs, *e.Labels)
	}
	if (e.Rating != nil && !strings.Contains(doc, nsXMP) && !strings.Contains(attrs, "xmlns:xmp=")) ||
		(e.Labels != nil && len(*e.Labels) > 0 && !strings.Contains(doc, nsXMP) && !strings.Contains(attrs, "xmlns:xmp=")) {
		attrs += "\n    " + nsXMP
	}
	if e.Labels != nil && len(*e.Labels) > 0 && !strings.Contains(doc, nsDarktable) && !strings.Contains(attrs, "xmlns:darktable=") {
		attrs += "\n    " + nsDarktable
	}
	head := "<rdf:Description" + attrs
	rest := doc[loc[1]:]
	before := doc[:loc[0]]
	if selfClosing {
		head += ">"
		rest = "\n" + descEnd + rest
	} else {
		head += ">"
	}
	out := before + head + rest
	if e.Rating != nil && elemRating.MatchString(out) {
		out = elemRating.ReplaceAllString(out, fmt.Sprintf("<xmp:Rating>%d</xmp:Rating>", *e.Rating))
	}
	if e.Labels != nil {
		out = setLabelElement(out, *e.Labels)
	}
	return out, nil
}

func setRating(doc, attrs string, rating int) string {
	value := fmt.Sprintf(`xmp:Rating="%d"`, rating)
	if attrRating.MatchString(attrs) {
		return attrRating.ReplaceAllString(attrs, value)
	}
	if elemRating.MatchString(doc) {
		return attrs // the element form is changed afterwards
	}
	return attrs + "\n   " + value
}

func setLabelText(attrs string, labels []int) string {
	text := labelText(labels)
	switch {
	case text != "" && attrLabel.MatchString(attrs):
		return attrLabel.ReplaceAllString(attrs, "\n   xmp:Label=\""+text+"\"")
	case text != "":
		return attrs + "\n   xmp:Label=\"" + text + "\""
	default:
		return attrLabel.ReplaceAllStringFunc(attrs, func(m string) string {
			sub := attrLabel.FindStringSubmatch(m)
			if _, ok := LabelIndex(sub[1] + sub[2]); ok {
				return ""
			}
			return m // a label of another tool: leave it
		})
	}
}

func setLabelElement(doc string, labels []int) string {
	if len(labels) == 0 {
		return elemLabels.ReplaceAllString(doc, "")
	}
	el := labelElement(labels) + "\n"
	if elemLabels.MatchString(doc) {
		return elemLabels.ReplaceAllLiteralString(doc, el)
	}
	i := strings.Index(doc, descEnd)
	if i < 0 {
		return doc
	}
	lineStart := strings.LastIndex(doc[:i], "\n") + 1
	if strings.TrimSpace(doc[lineStart:i]) != "" {
		// </rdf:Description> is on a line with other things: put the element right before it
		return doc[:i] + el + doc[i:]
	}
	return doc[:lineStart] + el + doc[lineStart:]
}
