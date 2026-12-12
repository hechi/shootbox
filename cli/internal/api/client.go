// SPDX-License-Identifier: MIT

// Package api talks to a ShootBox server. It uses only the standard library.
package api

import (
	"bytes"
	"context"
	"encoding/json"
	"errors"
	"fmt"
	"io"
	"net/http"
	"net/url"
	"strings"
	"time"
)

// Version is sent as part of the User-Agent. The build can set it.
var Version = "dev"

// Client calls the API with an API key.
type Client struct {
	// Base is the address of the API, for example https://pics.example.com/v1.
	Base string
	Key  string
	HTTP *http.Client
}

// New makes a client for a server address. The address may or may not end in /v1.
func New(server, key string) (*Client, error) {
	base, err := BaseURL(server)
	if err != nil {
		return nil, err
	}
	return &Client{Base: base, Key: key, HTTP: &http.Client{Timeout: 2 * time.Minute}}, nil
}

// BaseURL turns what a person types into the address of the API.
func BaseURL(server string) (string, error) {
	s := strings.TrimSpace(server)
	if s == "" {
		return "", errors.New("the server address is empty")
	}
	if !strings.Contains(s, "://") {
		s = "https://" + s
	}
	u, err := url.Parse(s)
	if err != nil || u.Host == "" {
		return "", fmt.Errorf("%q is not a server address", server)
	}
	if u.Scheme != "http" && u.Scheme != "https" {
		return "", fmt.Errorf("the server address must start with http:// or https://, not %s://", u.Scheme)
	}
	u.RawQuery, u.Fragment = "", ""
	path := strings.TrimRight(u.Path, "/")
	if !strings.HasSuffix(path, "/v1") {
		path += "/v1"
	}
	u.Path = path
	return u.String(), nil
}

// Error is what the server answered when it did not succeed (problem+json).
type Error struct {
	Status int
	Title  string
	Code   string
	Fields []FieldError
}

// FieldError names a field of the request that was refused.
type FieldError struct {
	Field string `json:"field"`
	Code  string `json:"code"`
}

func (e *Error) Error() string {
	var b strings.Builder
	b.WriteString(e.Title)
	if b.Len() == 0 {
		fmt.Fprintf(&b, "HTTP %d", e.Status)
	}
	if e.Code != "" {
		fmt.Fprintf(&b, " (%s)", e.Code)
	}
	for _, f := range e.Fields {
		fmt.Fprintf(&b, "\n  %s: %s", f.Field, f.Code)
	}
	return b.String()
}

// IsStatus reports whether err is a server error with the given status.
func IsStatus(err error, status int) bool {
	var e *Error
	return errors.As(err, &e) && e.Status == status
}

// Do sends a request. A body is sent as JSON. The answer is decoded into out if out is not nil.
func (c *Client) Do(ctx context.Context, method, path string, query url.Values, body, out any) error {
	var reader io.Reader
	if body != nil {
		data, err := json.Marshal(body)
		if err != nil {
			return err
		}
		reader = bytes.NewReader(data)
	}
	return c.send(ctx, method, path, query, reader, "application/json", out)
}

// Put sends raw bytes, as for the parts of an upload.
func (c *Client) Put(ctx context.Context, path string, data []byte, out any) error {
	return c.send(ctx, http.MethodPut, path, nil, bytes.NewReader(data), "application/octet-stream", out)
}

func (c *Client) send(ctx context.Context, method, path string, query url.Values, body io.Reader, contentType string, out any) error {
	target := c.Base + path
	if len(query) > 0 {
		target += "?" + query.Encode()
	}
	req, err := http.NewRequestWithContext(ctx, method, target, body)
	if err != nil {
		return err
	}
	req.Header.Set("Authorization", "Bearer "+c.Key)
	req.Header.Set("Accept", "application/json")
	req.Header.Set("User-Agent", "shootbox-cli/"+Version)
	if body != nil {
		req.Header.Set("Content-Type", contentType)
	}
	resp, err := c.HTTP.Do(req)
	if err != nil {
		return fmt.Errorf("cannot reach the server: %w", err)
	}
	defer resp.Body.Close()
	data, err := io.ReadAll(io.LimitReader(resp.Body, 64<<20))
	if err != nil {
		return err
	}
	if resp.StatusCode >= 300 {
		return parseError(resp.StatusCode, data)
	}
	if out == nil || len(data) == 0 {
		return nil
	}
	if err := json.Unmarshal(data, out); err != nil {
		return fmt.Errorf("the server sent something unexpected: %w", err)
	}
	return nil
}

func parseError(status int, data []byte) error {
	e := &Error{Status: status}
	var p struct {
		Title  string       `json:"title"`
		Code   string       `json:"code"`
		Errors []FieldError `json:"errors"`
	}
	if json.Unmarshal(data, &p) == nil {
		e.Title, e.Code, e.Fields = p.Title, p.Code, p.Errors
	}
	return e
}
