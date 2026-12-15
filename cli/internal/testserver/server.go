// SPDX-License-Identifier: MIT

// Package testserver is a small stand-in for a ShootBox server, for the tests of the CLI. It follows the API of
// api/openapi.yaml for the calls the CLI makes, including versions and conflicts.
package testserver

import (
	"crypto/sha256"
	"encoding/hex"
	"encoding/json"
	"fmt"
	"io"
	"net/http"
	"net/http/httptest"
	"sort"
	"strconv"
	"strings"
	"sync"
)

// Key is the API key the server accepts.
const Key = "sbk_test_key"

// Asset is a file of the shoot with its review state.
type Asset struct {
	ID        string
	Filename  string
	Stars     int
	Label     string // the color labels as one text, "red,blue"; "" is none
	Flag      string
	Liked     bool
	Version   int64
	UpdatedAt int64
	UpdatedBy string
	Hash      string
}

// Revision is an uploaded revision.
type Revision struct {
	AssetID  string
	Number   int
	Request  map[string]any
	Data     []byte
	Complete bool
}

type upload struct {
	revision *Revision
	size     int64
	sha256   string
	parts    map[int][]byte
}

// Server is the stand-in.
type Server struct {
	*httptest.Server
	mu        sync.Mutex
	ShootID   string
	ShootName string
	Assets    []*Asset
	Revisions []*Revision
	PartSize  int
	// Requests lists every call as "METHOD /path?query".
	Requests []string
	// ApplyBodies are the bodies of the calls to reviews:apply.
	ApplyBodies []map[string]any
	// FailParts makes the first n part uploads fail with a server error.
	FailParts int
	clock     int64
	uploads   map[string]*upload
	nextID    int
}

// New starts a server with one shoot.
func New(shootName string) *Server {
	s := &Server{ShootID: "00000000-0000-4000-8000-000000000001", ShootName: shootName, PartSize: 1024, uploads: map[string]*upload{}}
	s.Server = httptest.NewServer(http.HandlerFunc(s.handle))
	return s
}

// Add puts a file in the shoot.
func (s *Server) Add(filename string) *Asset {
	s.mu.Lock()
	defer s.mu.Unlock()
	s.nextID++
	a := &Asset{ID: fmt.Sprintf("00000000-0000-4000-8000-%012d", 1000+s.nextID), Filename: filename, Hash: fmt.Sprintf("%064x", s.nextID)}
	s.Assets = append(s.Assets, a)
	return a
}

// Mark changes a file's review state as somebody on the server would. The team version goes up if team is true.
func (s *Server) Mark(a *Asset, stars int, label, flag string, liked, team bool) {
	s.mu.Lock()
	defer s.mu.Unlock()
	a.Stars, a.Label, a.Flag, a.Liked = stars, label, flag, liked
	if team {
		a.Version++
	}
	s.clock++
	a.UpdatedAt = s.clock
	a.UpdatedBy = "Leia O."
}

// Rename gives a file another name as somebody on the server would. The next pull reports it.
func (s *Server) Rename(a *Asset, filename string) {
	s.mu.Lock()
	defer s.mu.Unlock()
	a.Filename = filename
	s.clock++
	a.UpdatedAt = s.clock
	a.UpdatedBy = "Leia O."
}

// Find returns the file of a name.
func (s *Server) Find(filename string) *Asset {
	s.mu.Lock()
	defer s.mu.Unlock()
	for _, a := range s.Assets {
		if a.Filename == filename {
			return a
		}
	}
	return nil
}

// Calls returns the requests made so far.
func (s *Server) Calls() []string {
	s.mu.Lock()
	defer s.mu.Unlock()
	return append([]string(nil), s.Requests...)
}

func problem(w http.ResponseWriter, status int, code string, fields ...map[string]string) {
	w.Header().Set("Content-Type", "application/problem+json")
	w.WriteHeader(status)
	body := map[string]any{"title": http.StatusText(status), "status": status, "code": code}
	if len(fields) > 0 {
		body["errors"] = fields
	}
	_ = json.NewEncoder(w).Encode(body)
}

func writeJSON(w http.ResponseWriter, status int, v any) {
	w.Header().Set("Content-Type", "application/json")
	w.WriteHeader(status)
	_ = json.NewEncoder(w).Encode(v)
}

func (s *Server) handle(w http.ResponseWriter, r *http.Request) {
	s.mu.Lock()
	defer s.mu.Unlock()
	s.Requests = append(s.Requests, r.Method+" "+r.URL.RequestURI())
	if r.Header.Get("Authorization") != "Bearer "+Key {
		problem(w, 401, "auth.invalid_key")
		return
	}
	path := strings.TrimPrefix(r.URL.Path, "/v1")
	parts := strings.Split(strings.Trim(path, "/"), "/")
	switch {
	case r.Method == "GET" && path == "/me":
		writeJSON(w, 200, map[string]any{"displayName": "Han Solo"})
	case r.Method == "GET" && path == "/shoots":
		writeJSON(w, 200, map[string]any{"items": []map[string]any{{"id": s.ShootID, "name": s.ShootName, "status": "collaborating", "assetCount": len(s.Assets)}}})
	case len(parts) == 3 && parts[0] == "shoots" && parts[2] == "assets" && r.Method == "GET":
		s.listAssets(w, parts[1])
	case len(parts) == 3 && parts[0] == "shoots" && parts[2] == "reviews" && r.Method == "GET":
		s.pull(w, r, parts[1])
	case len(parts) == 3 && parts[0] == "shoots" && parts[2] == "reviews:apply" && r.Method == "POST":
		s.apply(w, r, parts[1])
	case len(parts) == 3 && parts[0] == "assets" && parts[2] == "revisions" && r.Method == "POST":
		s.startRevision(w, r, parts[1])
	case len(parts) == 4 && parts[0] == "uploads" && parts[2] == "parts" && r.Method == "PUT":
		s.putPart(w, r, parts[1], parts[3])
	case len(parts) == 3 && parts[0] == "uploads" && parts[2] == "complete" && r.Method == "POST":
		s.complete(w, parts[1])
	default:
		problem(w, 404, "route.not_found")
	}
}

func (s *Server) shootOK(w http.ResponseWriter, id string) bool {
	if id != s.ShootID {
		problem(w, 404, "shoot.not_found")
		return false
	}
	return true
}

func (s *Server) listAssets(w http.ResponseWriter, shoot string) {
	if !s.shootOK(w, shoot) {
		return
	}
	items := []map[string]any{}
	for _, a := range s.Assets {
		items = append(items, map[string]any{"id": a.ID, "filename": a.Filename, "kind": "photo", "state": "ready", "currentRevision": 1})
	}
	writeJSON(w, 200, map[string]any{"items": items})
}

// anyOf is true when one of the labels of the file ("red,blue") is in the wanted ones ("blue,purple").
func anyOf(have, wanted string) bool {
	for _, h := range strings.Split(have, ",") {
		for _, w := range strings.Split(wanted, ",") {
			if h != "" && h == w {
				return true
			}
		}
	}
	return false
}

func state(a *Asset) map[string]any {
	st := map[string]any{"assetId": a.ID, "stars": a.Stars, "labels": []string{}, "flag": nil, "liked": a.Liked, "version": a.Version, "updatedBy": a.UpdatedBy}
	if a.Label != "" {
		st["labels"] = strings.Split(a.Label, ",")
	}
	if a.Flag != "" {
		st["flag"] = a.Flag
	}
	return st
}

func (s *Server) pull(w http.ResponseWriter, r *http.Request, shoot string) {
	if !s.shootOK(w, shoot) {
		return
	}
	q := r.URL.Query()
	var since int64
	if raw := q.Get("since"); raw != "" {
		n, err := strconv.ParseInt(strings.TrimPrefix(raw, "r1-"), 10, 64)
		if err != nil || !strings.HasPrefix(raw, "r1-") {
			problem(w, 422, "validation", map[string]string{"field": "since", "code": "request.cursor.invalid"})
			return
		}
		since = n
	}
	minStars, _ := strconv.Atoi(q.Get("minStars"))
	items := []map[string]any{}
	cursor := since
	assets := append([]*Asset(nil), s.Assets...)
	sort.SliceStable(assets, func(i, j int) bool { return assets[i].UpdatedAt < assets[j].UpdatedAt })
	for _, a := range assets {
		if a.UpdatedAt == 0 || a.UpdatedAt < since {
			continue
		}
		if a.Stars < minStars || (q.Get("labels") != "" && !anyOf(a.Label, q.Get("labels"))) || (q.Get("flag") != "" && a.Flag != q.Get("flag")) {
			continue
		}
		items = append(items, map[string]any{"assetId": a.ID, "filename": a.Filename, "contentHash": a.Hash, "state": state(a)})
		cursor = max(cursor, a.UpdatedAt)
	}
	writeJSON(w, 200, map[string]any{"items": items, "nextCursor": "r1-" + strconv.FormatInt(cursor, 10)})
}

func (s *Server) apply(w http.ResponseWriter, r *http.Request, shoot string) {
	if !s.shootOK(w, shoot) {
		return
	}
	var body map[string]any
	data, _ := io.ReadAll(r.Body)
	if err := json.Unmarshal(data, &body); err != nil {
		problem(w, 400, "request.invalid")
		return
	}
	s.ApplyBodies = append(s.ApplyBodies, body)
	changes, _ := body["changes"].([]any)
	if len(changes) > 1000 {
		problem(w, 422, "validation", map[string]string{"field": "changes", "code": "review.changes.too_many"})
		return
	}
	resolution, _ := body["resolution"].(string)
	byID := map[string]*Asset{}
	for _, a := range s.Assets {
		byID[a.ID] = a
	}
	applied, conflicts := []any{}, []any{}
	for i, raw := range changes {
		c, _ := raw.(map[string]any)
		id, _ := c["assetId"].(string)
		a := byID[id]
		if a == nil {
			problem(w, 422, "validation", map[string]string{"field": fmt.Sprintf("changes[%d].assetId", i), "code": "review.asset.unknown"})
			return
		}
		base, _ := c["baseVersion"].(float64)
		if int64(base) < a.Version && resolution != "prefer-local" {
			if resolution == "prefer-remote" {
				applied = append(applied, state(a))
			} else {
				conflicts = append(conflicts, map[string]any{"assetId": id, "local": c, "remote": state(a)})
			}
			continue
		}
		changed := false
		if v, ok := c["stars"].(float64); ok && int(v) != a.Stars {
			a.Stars, changed = int(v), true
		}
		if v, ok := c["labels"]; ok {
			var names []string
			list, _ := v.([]any)
			for _, x := range list {
				s, _ := x.(string)
				names = append(names, s)
			}
			if l := strings.Join(names, ","); l != a.Label {
				a.Label, changed = l, true
			}
		}
		if changed {
			a.Version++
			s.clock++
			a.UpdatedAt = s.clock
			a.UpdatedBy = "Han Solo"
		}
		applied = append(applied, state(a))
	}
	writeJSON(w, 200, map[string]any{"applied": applied, "conflicts": conflicts})
}

func (s *Server) startRevision(w http.ResponseWriter, r *http.Request, assetID string) {
	var asset *Asset
	for _, a := range s.Assets {
		if a.ID == assetID {
			asset = a
		}
	}
	if asset == nil {
		problem(w, 404, "asset.not_found")
		return
	}
	var body map[string]any
	data, _ := io.ReadAll(r.Body)
	if json.Unmarshal(data, &body) != nil {
		problem(w, 400, "request.invalid")
		return
	}
	up, _ := body["upload"].(map[string]any)
	size, _ := up["size"].(float64)
	hash, _ := up["sha256"].(string)
	n := 2
	for _, rev := range s.Revisions {
		if rev.AssetID == assetID {
			n++
		}
	}
	rev := &Revision{AssetID: assetID, Number: n, Request: body}
	s.Revisions = append(s.Revisions, rev)
	s.nextID++
	id := fmt.Sprintf("00000000-0000-4000-8000-%012d", 5000+s.nextID)
	s.uploads[id] = &upload{revision: rev, size: int64(size), sha256: hash, parts: map[int][]byte{}}
	writeJSON(w, 201, map[string]any{
		"revision": map[string]any{"number": n, "state": "uploading"},
		"upload":   map[string]any{"id": id, "assetId": assetID, "partSize": s.PartSize, "receivedParts": []int{}, "state": "open"},
	})
}

func (s *Server) putPart(w http.ResponseWriter, r *http.Request, id, num string) {
	u := s.uploads[id]
	n, err := strconv.Atoi(num)
	if u == nil || err != nil {
		problem(w, 404, "upload.not_found")
		return
	}
	if s.FailParts > 0 {
		s.FailParts--
		problem(w, 503, "server.busy")
		return
	}
	data, _ := io.ReadAll(r.Body)
	if len(data) > s.PartSize {
		problem(w, 413, "upload.part.too_large")
		return
	}
	u.parts[n] = data
	sum := sha256.Sum256(data)
	writeJSON(w, 200, map[string]any{"partNumber": n, "size": len(data), "sha256": hex.EncodeToString(sum[:])})
}

func (s *Server) complete(w http.ResponseWriter, id string) {
	u := s.uploads[id]
	if u == nil {
		problem(w, 404, "upload.not_found")
		return
	}
	want := int((u.size + int64(s.PartSize) - 1) / int64(s.PartSize))
	var all []byte
	for i := 1; i <= want; i++ {
		p, ok := u.parts[i]
		if !ok {
			problem(w, 409, "upload.incomplete")
			return
		}
		all = append(all, p...)
	}
	sum := sha256.Sum256(all)
	if int64(len(all)) != u.size || (u.sha256 != "" && u.sha256 != hex.EncodeToString(sum[:])) {
		problem(w, 409, "upload.checksum_mismatch")
		return
	}
	u.revision.Data, u.revision.Complete = all, true
	writeJSON(w, 202, map[string]any{"id": u.revision.AssetID, "state": "ready"})
}
