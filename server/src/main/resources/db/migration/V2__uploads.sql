-- SPDX-License-Identifier: AGPL-3.0-only
ALTER TABLE assets ADD COLUMN original_key VARCHAR(255);
ALTER TABLE assets ADD COLUMN sha256 VARCHAR(64);
ALTER TABLE assets ADD COLUMN created_by VARCHAR(100);

CREATE TABLE uploads (
    id              VARCHAR(36) NOT NULL PRIMARY KEY,
    asset_id        VARCHAR(36) NOT NULL,
    shoot_id        VARCHAR(36) NOT NULL,
    size            BIGINT      NOT NULL,
    part_size       BIGINT      NOT NULL,
    expected_sha256 VARCHAR(64),
    state           VARCHAR(20) NOT NULL,
    created_at      BIGINT      NOT NULL,
    completed_at    BIGINT,
    CONSTRAINT fk_uploads_asset FOREIGN KEY (asset_id) REFERENCES assets (id)
);
CREATE INDEX ix_uploads_asset ON uploads (asset_id);

CREATE TABLE upload_parts (
    upload_id   VARCHAR(36) NOT NULL,
    part_number INTEGER     NOT NULL,
    size        BIGINT      NOT NULL,
    sha256      VARCHAR(64) NOT NULL,
    PRIMARY KEY (upload_id, part_number),
    CONSTRAINT fk_parts_upload FOREIGN KEY (upload_id) REFERENCES uploads (id)
);
