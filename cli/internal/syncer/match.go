// SPDX-License-Identifier: MIT

// Package syncer moves ratings and color labels between a ShootBox shoot and the sidecar files of a folder.
package syncer

import (
	"fmt"
	"io/fs"
	"path/filepath"
	"sort"
	"strings"
)

// Match says how a file on the server is found among the files of a folder.
type Match string

const (
	// ByName needs the same file name. It fits a folder of the same JPG files that were uploaded.
	ByName Match = "name"
	// ByStem needs the same name without the extension. It fits a folder of RAW files whose exported JPG files
	// were uploaded: IMG_0406.CR2 is the file of IMG_0406.jpg.
	ByStem Match = "stem"
)

// ParseMatch reads the value of --match.
func ParseMatch(s string) (Match, error) {
	switch Match(s) {
	case "", ByName:
		return ByName, nil
	case ByStem:
		return ByStem, nil
	}
	return "", fmt.Errorf("--match is name or stem, not %q", s)
}

// imageExtensions are the files that count as images when matching by stem. Sidecars and other files do not.
var imageExtensions = map[string]bool{
	".jpg": true, ".jpeg": true, ".png": true, ".tif": true, ".tiff": true, ".heic": true, ".webp": true,
	".dng": true, ".cr2": true, ".cr3": true, ".crw": true, ".nef": true, ".nrw": true, ".arw": true, ".orf": true,
	".rw2": true, ".raf": true, ".pef": true, ".srw": true, ".mp4": true, ".mov": true,
}

// Index is the files of a folder, ready for lookup.
type Index struct {
	mode   Match
	byName map[string][]string
	byStem map[string][]string
}

// Scan reads a folder with everything below it. Hidden folders and files are left out.
func Scan(root string, mode Match) (*Index, error) {
	ix := &Index{mode: mode, byName: map[string][]string{}, byStem: map[string][]string{}}
	err := filepath.WalkDir(root, func(p string, d fs.DirEntry, err error) error {
		if err != nil {
			return err
		}
		name := d.Name()
		if p != root && strings.HasPrefix(name, ".") {
			if d.IsDir() {
				return filepath.SkipDir
			}
			return nil
		}
		if d.IsDir() {
			return nil
		}
		ext := strings.ToLower(filepath.Ext(name))
		if ext == ".xmp" {
			return nil
		}
		ix.byName[strings.ToLower(name)] = append(ix.byName[strings.ToLower(name)], p)
		if imageExtensions[ext] {
			stem := strings.ToLower(strings.TrimSuffix(name, filepath.Ext(name)))
			ix.byStem[stem] = append(ix.byStem[stem], p)
		}
		return nil
	})
	if err != nil {
		return nil, err
	}
	for _, m := range []map[string][]string{ix.byName, ix.byStem} {
		for _, paths := range m {
			sort.Strings(paths)
		}
	}
	return ix, nil
}

// Result of looking for a file.
type Result int

const (
	Found Result = iota
	Missing
	Ambiguous
)

// Find looks for the file that belongs to a file name on the server. It returns the paths it found when the
// answer is Ambiguous.
func (ix *Index) Find(filename string) (string, Result, []string) {
	lower := strings.ToLower(filename)
	candidates := ix.byName[lower]
	if ix.mode == ByStem {
		stem := strings.TrimSuffix(lower, filepath.Ext(lower))
		candidates = ix.byStem[stem]
		if len(candidates) > 1 {
			// the proof itself and its RAW file: the RAW file is the one with the edit
			var others []string
			for _, c := range candidates {
				if strings.ToLower(filepath.Ext(c)) != filepath.Ext(lower) {
					others = append(others, c)
				}
			}
			if len(others) > 0 {
				candidates = others
			}
		}
	}
	switch len(candidates) {
	case 0:
		return "", Missing, nil
	case 1:
		return candidates[0], Found, nil
	}
	return "", Ambiguous, candidates
}
