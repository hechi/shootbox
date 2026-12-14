// SPDX-License-Identifier: MIT

package syncer

import (
	"sort"
	"strconv"
	"strings"

	"github.com/shootbox/shootbox/cli/internal/xmp"
)

// Prefer says who wins when a rating or label was changed here and on the server.
const (
	PreferReport = "report"
	PreferLocal  = "local"
	PreferRemote = "remote"
)

type outcome int

const (
	keep     outcome = iota // leave the file as it is
	write                   // the server's value goes into the file
	conflict                // changed on both sides
)

// merge decides one value (a rating or a label) with the three values at hand: what the file says now, what both
// sides agreed on last time, and what the server says now. hasOpinion is false when the server has nothing to say,
// for example no rating: it cannot tell "nobody rated" from "cleared", so the file stays as it is.
// newBase is what both sides agree on afterwards.
func merge[T comparable](local, base, remote T, hasOpinion bool, prefer string) (out outcome, newBase T) {
	switch {
	case !hasOpinion:
		return keep, base
	case local == remote:
		return keep, remote
	case local == base:
		return write, remote
	case remote == base:
		return keep, base // changed here only: it waits for the next push
	}
	switch prefer {
	case PreferRemote:
		return write, remote
	case PreferLocal:
		return keep, base
	}
	return conflict, base
}

// localStars is the rating in a sidecar as one number: -1 is rejected, 0 is none.
func localStars(info xmp.Info) int {
	if info.Rating == nil {
		return 0
	}
	if *info.Rating < -1 {
		return -1
	}
	if *info.Rating > 5 {
		return 5
	}
	return *info.Rating
}

// localLabel is the set of color labels in a sidecar as one text, "red,blue" (see xmp.Key). None is "".
func localLabel(info xmp.Info) string { return xmp.Key(info.Labels) }

// labelKey is a list of label names from the server as one text, in the same form.
func labelKey(names []string) string {
	known, err := xmp.ParseNames(names)
	if err != nil {
		return strings.Join(names, ",")
	}
	return strings.Join(known, ",")
}

// labelNames is the other way round: the names in a text such as "red,blue".
func labelNames(key string) []string {
	if key == "" {
		return nil
	}
	return strings.Split(key, ",")
}

func describeStars(n int) string {
	switch {
	case n < 0:
		return "rejected"
	case n == 0:
		return "none"
	}
	return strconv.Itoa(n)
}

// describeLabel tells a set of labels for people: "none", "red", "red, blue".
func describeLabel(l string) string {
	if l == "" {
		return "none"
	}
	return strings.ReplaceAll(l, ",", ", ")
}

func sortedKeys[V any](m map[string]V) []string {
	keys := make([]string, 0, len(m))
	for k := range m {
		keys = append(keys, k)
	}
	sort.Strings(keys)
	return keys
}
