// SPDX-License-Identifier: MIT

// Package app is the command line of ShootBox: it reads the arguments, runs a command and prints the result.
package app

import (
	"bufio"
	"bytes"
	"context"
	"encoding/json"
	"errors"
	"flag"
	"fmt"
	"io"
	"os"
	"strings"

	"github.com/shootbox/shootbox/cli/internal/api"
	"github.com/shootbox/shootbox/cli/internal/config"
)

// Exit codes.
const (
	ExitOK       = 0
	ExitFailure  = 1
	ExitUsage    = 2
	ExitConflict = 3 // the command worked, and there are conflicts to settle
)

// IO is what a command reads from and writes to.
type IO struct {
	In  io.Reader
	Out io.Writer
	Err io.Writer
}

type command struct {
	name    string
	summary string
	run     func(ctx context.Context, a *App, args []string) int
}

// App runs commands.
type App struct {
	IO
	// NewClient makes the client for the saved server. Tests replace it.
	NewClient func(config.Config) (*api.Client, error)
}

// New makes an App that works on the real configuration.
func New(io IO) *App {
	return &App{IO: io, NewClient: func(c config.Config) (*api.Client, error) { return api.New(c.Server, c.Key) }}
}

func commands() []command {
	return []command{
		{"login", "save the server address and an API key", cmdLogin},
		{"logout", "forget the server address and the API key", cmdLogout},
		{"shoots", "list your shoots", cmdShoots},
		{"pull", "bring ratings and color labels from a shoot into your sidecar files", cmdPull},
		{"push", "send ratings and color labels you changed to a shoot", cmdPush},
		{"revise", "upload edited files as new revisions", cmdRevise},
		{"conflicts", "show what could not be merged", cmdConflicts},
		{"version", "show the version", cmdVersion},
	}
}

const usage = `shootbox sends ratings, color labels and revisions between your editor and a ShootBox server.

Usage: shootbox <command> [options]

Commands:
%s
Run "shootbox <command> -h" for the options of a command.
A shoot is its name as a slug (summer-campaign), its exact name, or its id.

Exit codes: 0 done, 1 failed, 2 wrong use, 3 done, but there are conflicts to settle.
`

// Run runs the command in args (without the program name) and returns the exit code.
func (a *App) Run(ctx context.Context, args []string) int {
	if len(args) == 0 || args[0] == "-h" || args[0] == "--help" || args[0] == "help" {
		var b strings.Builder
		for _, c := range commands() {
			fmt.Fprintf(&b, "  %-10s %s\n", c.name, c.summary)
		}
		fmt.Fprintf(a.Err, usage, b.String())
		if len(args) == 0 {
			return ExitUsage
		}
		return ExitOK
	}
	for _, c := range commands() {
		if c.name == args[0] {
			return c.run(ctx, a, args[1:])
		}
	}
	fmt.Fprintf(a.Err, "shootbox: %q is not a command. Run shootbox help.\n", args[0])
	return ExitUsage
}

// flags makes a flag set that reports to the app's error output and accepts flags after the positional arguments.
func (a *App) flags(name, synopsis string) *flag.FlagSet {
	fs := flag.NewFlagSet("shootbox "+name, flag.ContinueOnError)
	fs.SetOutput(a.Err)
	fs.Usage = func() {
		fmt.Fprintf(a.Err, "Usage: shootbox %s %s\n\nOptions:\n", name, synopsis)
		var b bytes.Buffer
		fs.SetOutput(&b)
		fs.PrintDefaults()
		fs.SetOutput(a.Err)
		// the flag package prints -name, and every option also works as --name, which is what the help shows
		for _, line := range strings.Split(strings.TrimRight(b.String(), "\n"), "\n") {
			if strings.HasPrefix(line, "  -") {
				line = "  --" + strings.TrimPrefix(line, "  -")
			}
			fmt.Fprintln(a.Err, line)
		}
	}
	return fs
}

// parse reads flags and positional arguments in any order. It returns the positional ones.
func parse(fs *flag.FlagSet, args []string) ([]string, error) {
	var positional []string
	for {
		if err := fs.Parse(args); err != nil {
			return nil, err
		}
		args = fs.Args()
		if len(args) == 0 {
			return positional, nil
		}
		positional = append(positional, args[0])
		args = args[1:]
	}
}

// parseOrExit wraps parse for the commands: it returns false (and an exit code) when the command should stop.
func parseOrExit(fs *flag.FlagSet, args []string) ([]string, int, bool) {
	pos, err := parse(fs, args)
	switch {
	case errors.Is(err, flag.ErrHelp):
		return nil, ExitOK, false
	case err != nil:
		return nil, ExitUsage, false
	}
	return pos, 0, true
}

func (a *App) fail(err error) int {
	var e *api.Error
	if errors.As(err, &e) && e.Status == 401 {
		fmt.Fprintf(a.Err, "shootbox: %v\nThe server did not accept the API key. Run shootbox login.\n", err)
		return ExitFailure
	}
	fmt.Fprintf(a.Err, "shootbox: %v\n", err)
	return ExitFailure
}

func (a *App) usageError(format string, args ...any) int {
	fmt.Fprintf(a.Err, "shootbox: "+format+"\n", args...)
	return ExitUsage
}

// client makes the client for the saved configuration.
func (a *App) client() (*api.Client, config.Config, error) {
	cfg, err := config.Load()
	if err != nil {
		return nil, cfg, err
	}
	if cfg.Server == "" || cfg.Key == "" {
		return nil, cfg, errors.New("not logged in. Run: shootbox login --server https://your-server")
	}
	c, err := a.NewClient(cfg)
	return c, cfg, err
}

func (a *App) printJSON(v any) {
	enc := json.NewEncoder(a.Out)
	enc.SetIndent("", "  ")
	_ = enc.Encode(v)
}

func (a *App) readLine(prompt string) (string, error) {
	fmt.Fprint(a.Err, prompt)
	line, err := bufio.NewReader(a.In).ReadString('\n')
	if err != nil && (!errors.Is(err, io.EOF) || line == "") {
		return "", err
	}
	return strings.TrimSpace(line), nil
}

func envOr(name, fallback string) string {
	if v := os.Getenv(name); v != "" {
		return v
	}
	return fallback
}
