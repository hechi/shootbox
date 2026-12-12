// SPDX-License-Identifier: MIT

// Command shootbox sends ratings, color labels and revisions between an editor such as Darktable and a ShootBox
// server.
package main

import (
	"context"
	"os"
	"os/signal"

	"github.com/shootbox/shootbox/cli/internal/api"
	"github.com/shootbox/shootbox/cli/internal/app"
)

// version is set when building: go build -ldflags "-X main.version=1.2.3".
var version = "dev"

func main() {
	api.Version = version
	ctx, stop := signal.NotifyContext(context.Background(), os.Interrupt)
	defer stop()
	code := app.New(app.IO{In: os.Stdin, Out: os.Stdout, Err: os.Stderr}).Run(ctx, os.Args[1:])
	stop()
	os.Exit(code)
}
