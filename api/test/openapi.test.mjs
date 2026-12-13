// SPDX-License-Identifier: AGPL-3.0-only
import { test } from "node:test";
import assert from "node:assert/strict";
import { spawnSync } from "node:child_process";
import { readFileSync } from "node:fs";
import { parse } from "yaml";

const file = new URL("../openapi.yaml", import.meta.url).pathname;
const spec = parse(readFileSync(file, "utf8"));
const METHODS = ["get", "put", "post", "delete", "patch"];
const operations = Object.entries(spec.paths).flatMap(([path, item]) =>
  METHODS.filter((m) => item[m]).map((m) => ({ path, method: m, op: item[m] })),
);

test("redocly lint passes with no errors and no warnings", () => {
  const r = spawnSync("npx", ["redocly", "lint", file], {
    cwd: new URL("..", import.meta.url).pathname,
    encoding: "utf8",
  });
  const out = `${r.stdout}${r.stderr}`;
  assert.equal(r.status, 0, out);
  assert.match(out, /valid/);
  assert.doesNotMatch(out, /\d+ warnings?/, out);
});

test("every operation has a unique operationId", () => {
  const ids = operations.map((o) => o.op.operationId);
  assert.ok(ids.every(Boolean), "missing operationId");
  assert.equal(new Set(ids).size, ids.length, "duplicate operationId");
});

test("every operation has a tag from the tag list", () => {
  const tags = new Set(spec.tags.map((t) => t.name));
  for (const { path, method, op } of operations) {
    assert.ok(op.tags?.length, `${method} ${path} has no tag`);
    for (const t of op.tags) assert.ok(tags.has(t), `${method} ${path}: unknown tag ${t}`);
  }
});

test("the MVP surface from PROJECT.md is present", () => {
  const have = new Set(operations.map((o) => `${o.method.toUpperCase()} ${o.path}`));
  const required = [
    "POST /shoots",
    "GET /shoots/{shootId}",
    "PATCH /shoots/{shootId}",
    "POST /shoots/{shootId}/assets",
    "GET /assets/{assetId}/renditions",
    "POST /assets/{assetId}/revisions",
    "PUT /assets/{assetId}/rating",
    "PUT /assets/{assetId}/label",
    "PUT /assets/{assetId}/flag",
    "PUT /assets/{assetId}/like",
    "POST /shoots/{shootId}/shares",
    "POST /assets/{assetId}/comments",
    "POST /assets/{assetId}/annotations",
    "GET /shoots/{shootId}/events",
    "GET /shoots/{shootId}/reviews",
    "POST /shoots/{shootId}/reviews:apply",
    "POST /api-keys",
    "POST /webhooks",
    "GET /health",
    "POST /share/{token}/session",
  ];
  for (const r of required) assert.ok(have.has(r), `missing ${r}`);
});

test("public endpoints are limited to health, metrics, login, share entry, invitation pages and signed media links", () => {
  const open = operations.filter((o) => Array.isArray(o.op.security) && o.op.security.length === 0);
  const allowed = /^\/(health|metrics|auth\/login|share\/\{token\}|invitations\/\{token\}|team-invitations\/\{token\}|media\/)/;
  for (const { path, method } of open) assert.match(path, allowed, `${method} ${path} is public`);
});

test("color labels are the five Darktable colors and stars are 0-5", () => {
  assert.deepEqual(spec.components.schemas.ColorLabel.enum, ["red", "yellow", "green", "blue", "purple"]);
  const stars = spec.paths["/assets/{assetId}/rating"].put.requestBody.content["application/json"].schema.properties.stars;
  assert.equal(stars.minimum, 0);
  assert.equal(stars.maximum, 5);
});

test("error responses use problem+json with a message code", () => {
  const err = spec.components.responses.Error.content["application/problem+json"].schema;
  assert.equal(err.$ref, "#/components/schemas/Problem");
  assert.ok(spec.components.schemas.Problem.required.includes("code"));
});
