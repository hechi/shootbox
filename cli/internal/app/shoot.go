// SPDX-License-Identifier: MIT

package app

import (
	"context"
	"fmt"
	"regexp"
	"strings"
	"unicode"

	"github.com/shootbox/shootbox/cli/internal/api"
)

var uuid = regexp.MustCompile(`^[0-9a-fA-F]{8}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{12}$`)

// Slug turns a name into what is typed on the command line: "Summer campaign" is summer-campaign.
func Slug(name string) string {
	var b strings.Builder
	dash := false
	for _, r := range strings.ToLower(name) {
		if unicode.IsLetter(r) || unicode.IsDigit(r) {
			if dash && b.Len() > 0 {
				b.WriteByte('-')
			}
			dash = false
			b.WriteRune(r)
		} else {
			dash = true
		}
	}
	return b.String()
}

// ResolveShoot finds the shoot a person means: by id, by exact name or by slug.
func ResolveShoot(ctx context.Context, c *api.Client, ref string) (api.Shoot, error) {
	ref = strings.TrimSpace(ref)
	if ref == "" {
		return api.Shoot{}, fmt.Errorf("name the shoot")
	}
	shoots, err := c.Shoots(ctx)
	if err != nil {
		return api.Shoot{}, err
	}
	if uuid.MatchString(ref) {
		for _, s := range shoots {
			if strings.EqualFold(s.ID, ref) {
				return s, nil
			}
		}
		return api.Shoot{}, fmt.Errorf("there is no shoot with the id %s", ref)
	}
	var found []api.Shoot
	for _, s := range shoots {
		if strings.EqualFold(s.Name, ref) || Slug(s.Name) == Slug(ref) {
			found = append(found, s)
		}
	}
	switch len(found) {
	case 1:
		return found[0], nil
	case 0:
		hint := ""
		if len(shoots) > 0 {
			var slugs []string
			for i, s := range shoots {
				if i == 8 {
					slugs = append(slugs, "...")
					break
				}
				slugs = append(slugs, Slug(s.Name))
			}
			hint = " Your shoots: " + strings.Join(slugs, ", ") + "."
		}
		return api.Shoot{}, fmt.Errorf("there is no shoot called %q.%s", ref, hint)
	}
	var lines []string
	for _, s := range found {
		lines = append(lines, fmt.Sprintf("  %s  %s", s.ID, s.Name))
	}
	return api.Shoot{}, fmt.Errorf("%d shoots fit %q. Use the id of one:\n%s", len(found), ref, strings.Join(lines, "\n"))
}
