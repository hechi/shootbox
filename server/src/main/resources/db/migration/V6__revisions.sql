-- SPDX-License-Identifier: AGPL-3.0-only
CREATE TABLE revisions (
    asset_id          VARCHAR(36)  NOT NULL,
    revision          INTEGER      NOT NULL,
    label             VARCHAR(100),
    note              VARCHAR(1000),
    filename          VARCHAR(255) NOT NULL,
    state             VARCHAR(20)  NOT NULL,
    approved          BOOLEAN      NOT NULL,
    approved_at       BIGINT,
    approved_by       VARCHAR(100),
    created_by        VARCHAR(100) NOT NULL,
    created_at        BIGINT       NOT NULL,
    visible_to_client BOOLEAN      NOT NULL,
    notify_client     BOOLEAN      NOT NULL,
    resolves          TEXT         NOT NULL,
    original_key      VARCHAR(255),
    mime_type         VARCHAR(100),
    size              BIGINT,
    sha256            VARCHAR(64),
    width             INTEGER,
    height            INTEGER,
    duration_ms       BIGINT,
    color_profile     VARCHAR(200),
    PRIMARY KEY (asset_id, revision),
    CONSTRAINT fk_revisions_asset FOREIGN KEY (asset_id) REFERENCES assets (id)
);

-- Every asset that already has a file gets its revision 1.
INSERT INTO revisions (asset_id, revision, label, note, filename, state, approved, created_by, created_at,
                       visible_to_client, notify_client, resolves, original_key, mime_type, size, sha256,
                       width, height, duration_ms, color_profile)
SELECT id, 1, NULL, NULL, filename,
       CASE state WHEN 'ready' THEN 'ready' WHEN 'failed' THEN 'failed' ELSE 'processing' END,
       FALSE, 'system', created_at, TRUE, FALSE, '[]', original_key, mime_type, size, sha256,
       width, height, duration_ms, color_profile
FROM assets
WHERE original_key IS NOT NULL;

ALTER TABLE uploads ADD COLUMN revision INTEGER NOT NULL DEFAULT 1;
ALTER TABLE jobs ADD COLUMN revision INTEGER NOT NULL DEFAULT 1;
ALTER TABLE comments ADD COLUMN resolved_in_revision INTEGER;
