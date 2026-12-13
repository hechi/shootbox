// SPDX-License-Identifier: AGPL-3.0-only
// Makes src/api/schema.ts from ../api/openapi.yaml and puts the SPDX line on top: pnpm api:types
import { execFileSync } from "node:child_process";
import { readFileSync, writeFileSync } from "node:fs";

const out = "src/api/schema.ts";
execFileSync("pnpm", ["exec", "openapi-typescript", "../api/openapi.yaml", "-o", out], {
  stdio: "inherit",
});
const header = "// SPDX-License-Identifier: AGPL-3.0-only\n";
const text = readFileSync(out, "utf8");
if (!text.startsWith(header)) writeFileSync(out, header + text);
