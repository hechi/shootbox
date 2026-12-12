// SPDX-License-Identifier: MIT

package app

import (
	"context"
	"fmt"
	"strings"

	"github.com/shootbox/shootbox/cli/internal/api"
	"github.com/shootbox/shootbox/cli/internal/config"
)

func cmdVersion(_ context.Context, a *App, _ []string) int {
	fmt.Fprintf(a.Out, "shootbox %s\n", api.Version)
	return ExitOK
}

func cmdLogin(ctx context.Context, a *App, args []string) int {
	fs := a.flags("login", "--server URL [--key-stdin]")
	server := fs.String("server", "", "address of your ShootBox server, for example https://pics.example.com")
	keyStdin := fs.Bool("key-stdin", false, "read the API key from the input instead of asking for it")
	pos, code, ok := parseOrExit(fs, args)
	if !ok {
		return code
	}
	if len(pos) > 0 {
		return a.usageError("login takes no arguments, only options")
	}
	saved, _ := config.Load()
	addr := envOr("SHOOTBOX_SERVER", *server)
	if *server != "" {
		addr = *server
	}
	if addr == "" {
		addr = saved.Server
	}
	if addr == "" {
		return a.usageError("give the address of your server: shootbox login --server https://pics.example.com")
	}
	key := ""
	switch {
	case *keyStdin:
		line, err := a.readLine("")
		if err != nil || line == "" {
			return a.usageError("no API key on the input")
		}
		key = line
	case envOr("SHOOTBOX_API_KEY", "") != "":
		key = envOr("SHOOTBOX_API_KEY", "")
	default:
		fmt.Fprintln(a.Err, "Create an API key in ShootBox under Integrations. It is shown once.")
		line, err := a.readLine("API key (what you type is shown): ")
		if err != nil || line == "" {
			return a.usageError("no API key given")
		}
		key = line
	}
	if !strings.HasPrefix(key, "sbk_") {
		return a.usageError("that does not look like an API key: they start with sbk_")
	}
	cfg := config.Config{Server: addr, Key: key}
	client, err := a.NewClient(cfg)
	if err != nil {
		return a.fail(err)
	}
	name, err := client.Me(ctx)
	switch {
	case err == nil:
		fmt.Fprintf(a.Out, "Logged in to %s as %s.\n", addr, name)
	case api.IsStatus(err, 403):
		fmt.Fprintf(a.Out, "Logged in to %s. The key may not read your account, which is fine for syncing.\n", addr)
	default:
		return a.fail(err)
	}
	if err := config.Save(cfg); err != nil {
		return a.fail(err)
	}
	return ExitOK
}

func cmdLogout(_ context.Context, a *App, _ []string) int {
	if err := config.Remove(); err != nil {
		return a.fail(err)
	}
	fmt.Fprintln(a.Out, "Forgot the server address and the API key. The key still works until you revoke it in ShootBox.")
	return ExitOK
}

func cmdShoots(ctx context.Context, a *App, args []string) int {
	fs := a.flags("shoots", "[--json]")
	asJSON := fs.Bool("json", false, "print the list as JSON")
	if _, code, ok := parseOrExit(fs, args); !ok {
		return code
	}
	c, _, err := a.client()
	if err != nil {
		return a.fail(err)
	}
	shoots, err := c.Shoots(ctx)
	if err != nil {
		return a.fail(err)
	}
	if *asJSON {
		type item struct {
			ID     string `json:"id"`
			Name   string `json:"name"`
			Slug   string `json:"slug"`
			Status string `json:"status"`
			Files  int64  `json:"files"`
		}
		out := make([]item, 0, len(shoots))
		for _, s := range shoots {
			out = append(out, item{s.ID, s.Name, Slug(s.Name), s.Status, s.AssetCount})
		}
		a.printJSON(out)
		return ExitOK
	}
	if len(shoots) == 0 {
		fmt.Fprintln(a.Out, "There are no shoots yet.")
		return ExitOK
	}
	for _, s := range shoots {
		fmt.Fprintf(a.Out, "%-32s %-14s %5d files  %s\n", Slug(s.Name), s.Status, s.AssetCount, s.ID)
	}
	return ExitOK
}
