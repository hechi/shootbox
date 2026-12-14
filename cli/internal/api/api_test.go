// SPDX-License-Identifier: MIT

package api

import (
	"context"
	"net/http"
	"net/http/httptest"
	"strings"
	"testing"
)

func TestBaseURL(t *testing.T) {
	for in, want := range map[string]string{
		"https://pics.example.com":          "https://pics.example.com/v1",
		"https://pics.example.com/":         "https://pics.example.com/v1",
		"https://pics.example.com/v1":       "https://pics.example.com/v1",
		"https://pics.example.com/v1/":      "https://pics.example.com/v1",
		"pics.example.com":                  "https://pics.example.com/v1",
		"http://localhost:8080":             "http://localhost:8080/v1",
		"https://example.com/shootbox":      "https://example.com/shootbox/v1",
		"  https://pics.example.com?x=1#y ": "https://pics.example.com/v1",
	} {
		got, err := BaseURL(in)
		if err != nil || got != want {
			t.Errorf("%q: %q %v", in, got, err)
		}
	}
	for _, bad := range []string{"", "   ", "ftp://example.com", "http://", "://x"} {
		if _, err := BaseURL(bad); err == nil {
			t.Errorf("%q should be refused", bad)
		}
	}
}

func TestClientSendsTheKeyAndReadsProblems(t *testing.T) {
	var got *http.Request
	srv := httptest.NewServer(http.HandlerFunc(func(w http.ResponseWriter, r *http.Request) {
		got = r
		if r.URL.Path == "/v1/fail" {
			w.Header().Set("Content-Type", "application/problem+json")
			w.WriteHeader(422)
			w.Write([]byte(`{"title":"Unprocessable Entity","status":422,"code":"validation","errors":[{"field":"since","code":"request.cursor.invalid"}]}`))
			return
		}
		w.Write([]byte(`{"displayName":"Han Solo"}`))
	}))
	defer srv.Close()
	c, _ := New(srv.URL, "sbk_abc")
	name, err := c.Me(context.Background())
	if err != nil || name != "Han Solo" {
		t.Fatalf("%q %v", name, err)
	}
	if got.Header.Get("Authorization") != "Bearer sbk_abc" || !strings.HasPrefix(got.Header.Get("User-Agent"), "shootbox-cli/") {
		t.Fatalf("%v", got.Header)
	}
	err = c.Do(context.Background(), "GET", "/fail", nil, nil, nil)
	var e *Error
	if !IsStatus(err, 422) || err == nil {
		t.Fatalf("%v", err)
	}
	e = err.(*Error)
	if e.Code != "validation" || len(e.Fields) != 1 || e.Fields[0].Field != "since" {
		t.Fatalf("%+v", e)
	}
	if msg := e.Error(); !strings.Contains(msg, "validation") || !strings.Contains(msg, "since: request.cursor.invalid") {
		t.Fatal(msg)
	}
}

func TestClientHandlesAnswersThatAreNotProblems(t *testing.T) {
	srv := httptest.NewServer(http.HandlerFunc(func(w http.ResponseWriter, r *http.Request) {
		if r.URL.Path == "/v1/html" {
			w.WriteHeader(502)
			w.Write([]byte("<html>bad gateway</html>"))
			return
		}
		w.Write([]byte("not json"))
	}))
	defer srv.Close()
	c, _ := New(srv.URL, "k")
	err := c.Do(context.Background(), "GET", "/html", nil, nil, nil)
	if !IsStatus(err, 502) || !strings.Contains(err.Error(), "HTTP 502") {
		t.Fatalf("%v", err)
	}
	var out map[string]any
	if err := c.Do(context.Background(), "GET", "/x", nil, nil, &out); err == nil || !strings.Contains(err.Error(), "unexpected") {
		t.Fatalf("%v", err)
	}
	if err := New0("http://127.0.0.1:1").Do(context.Background(), "GET", "/x", nil, nil, nil); err == nil || !strings.Contains(err.Error(), "cannot reach") {
		t.Fatalf("%v", err)
	}
}

func New0(addr string) *Client {
	c, _ := New(addr, "k")
	return c
}

func TestPagedListsAreReadToTheEnd(t *testing.T) {
	calls := 0
	srv := httptest.NewServer(http.HandlerFunc(func(w http.ResponseWriter, r *http.Request) {
		calls++
		if r.URL.Query().Get("cursor") == "" {
			w.Write([]byte(`{"items":[{"id":"1","name":"A"}],"nextCursor":"next"}`))
			return
		}
		w.Write([]byte(`{"items":[{"id":"2","name":"B"}]}`))
	}))
	defer srv.Close()
	c, _ := New(srv.URL, "k")
	shoots, err := c.Shoots(context.Background())
	if err != nil || len(shoots) != 2 || calls != 2 || shoots[1].Name != "B" {
		t.Fatalf("%+v %d %v", shoots, calls, err)
	}
}

func TestPullSendsTheLabelsAsOneListAndReadsAllOfThem(t *testing.T) {
	var query string
	srv := httptest.NewServer(http.HandlerFunc(func(w http.ResponseWriter, r *http.Request) {
		query = r.URL.RawQuery
		w.Write([]byte(`{"items":[{"assetId":"a","filename":"IMG_1.jpg","state":{"assetId":"a","stars":4,"labels":["red","blue"],"flag":null}}],"nextCursor":"r1-5"}`))
	}))
	defer srv.Close()
	c, _ := New(srv.URL, "sbk_abc")
	d, err := c.Pull(context.Background(), "s1", "", PullFilter{Labels: []string{"red", "blue"}})
	if err != nil {
		t.Fatal(err)
	}
	if !strings.Contains(query, "labels=red%2Cblue") || strings.Contains(query, "label=") {
		t.Fatalf("%s", query)
	}
	if got := d.Items[0].State.Labels; len(got) != 2 || got[0] != "red" || got[1] != "blue" {
		t.Fatalf("%v", got)
	}
	// no filter, no parameter
	if _, err := c.Pull(context.Background(), "s1", "", PullFilter{}); err != nil || strings.Contains(query, "labels") {
		t.Fatalf("%v %s", err, query)
	}
}
