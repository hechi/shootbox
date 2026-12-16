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
    "PUT /assets/{assetId}/labels",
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

test("an asset has a set of color labels, not one", () => {
  const set = spec.components.schemas.ColorLabelSet;
  assert.equal(set.type, "array");
  assert.equal(set.uniqueItems, true);
  assert.equal(set.maxItems, 5);
  assert.equal(set.items.$ref, "#/components/schemas/ColorLabel");
  const ref = (schema) => schema.properties.labels.$ref;
  for (const name of ["ReviewState", "ReviewSummary", "ReviewChange"]) {
    assert.equal(ref(spec.components.schemas[name]), "#/components/schemas/ColorLabelSet", name);
    assert.equal(spec.components.schemas[name].properties.label, undefined, `${name} has no single label`);
  }
  const put = spec.paths["/assets/{assetId}/labels"].put;
  assert.equal(spec.paths["/assets/{assetId}/label"], undefined);
  const body = put.requestBody.content["application/json"].schema;
  assert.deepEqual(body.required, ["labels"]);
  assert.equal(ref(body), "#/components/schemas/ColorLabelSet");
});

test("the label filters take a comma separated list and match any of them", () => {
  for (const path of ["/shoots/{shootId}/assets", "/shoots/{shootId}/reviews"]) {
    const params = spec.paths[path].get.parameters;
    assert.equal(params.find((p) => p.name === "label"), undefined, `${path} has no label filter`);
    const filter = params.find((p) => p.name === "labels");
    assert.ok(filter, `${path} has the labels filter`);
    assert.equal(filter.schema.type, "array");
    assert.equal(filter.explode, false);
  }
});

test("a file can be renamed and given a caption and tags by the team", () => {
  const asset = spec.components.schemas.Asset.properties;
  assert.equal(asset.caption.type, "string");
  assert.equal(asset.tags.type, "array");
  assert.equal(asset.tags.maxItems, 20);
  const patch = spec.paths["/assets/{assetId}"].patch.requestBody.content["application/json"].schema;
  assert.equal(patch.required, undefined, "no field is required on its own");
  assert.equal(patch.minProperties, 1);
  for (const key of ["filename", "caption", "tags", "earlierVersionsVisible"]) assert.ok(patch.properties[key], key);
  assert.ok(spec.paths["/assets/{assetId}"].delete.description.includes("Permanent"));
});

test("a guest can change their own name", () => {
  const op = spec.paths["/share/{token}/me"].patch;
  assert.equal(op.operationId, "renameShareGuest");
  assert.deepEqual(op.security, [{ shareSession: [] }]);
  assert.deepEqual(op.requestBody.content["application/json"].schema.required, ["displayName"]);
  assert.ok(op.description.includes("share.session_is_account"));
});

test("each link has a name, a mode and a count of the people who opened it", () => {
  const link = spec.components.schemas.ShareLink;
  for (const k of ["label", "mode"]) assert.ok(link.required.includes(k), k);
  assert.equal(link.properties.peopleCount.type, "integer");
  for (const s of ["ShareLinkCreate", "ShareLinkUpdate"]) {
    assert.ok(spec.components.schemas[s].properties.label, s);
    assert.ok(spec.components.schemas[s].properties.mode, s);
  }
  assert.ok(spec.components.schemas.Member.properties.linkLabel);
});

test("a gallery can have a look of its own on top of the studio's", () => {
  const path = spec.paths["/shoots/{shootId}/look"];
  assert.equal(path.get.operationId, "getShootLook");
  assert.equal(path.put.operationId, "setShootLook");
  const look = spec.components.schemas.ShootLook.properties;
  for (const k of ["galleryTitle", "studioName", "theme", "accentColor", "proofingCanvasBrightness", "showColorProfile"]) {
    assert.ok(look[k].oneOf.some((o) => o.type === "null"), k);
  }
  assert.deepEqual(spec.components.schemas.ShootLookView.required, ["shootName", "look", "studio"]);
});

test("error responses use problem+json with a message code", () => {
  const err = spec.components.responses.Error.content["application/problem+json"].schema;
  assert.equal(err.$ref, "#/components/schemas/Problem");
  assert.ok(spec.components.schemas.Problem.required.includes("code"));
});
