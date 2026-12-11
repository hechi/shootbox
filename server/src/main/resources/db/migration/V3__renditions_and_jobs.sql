-- SPDX-License-Identifier: AGPL-3.0-only
CREATE TABLE renditions (
    asset_id      VARCHAR(36)  NOT NULL,
    revision      INTEGER      NOT NULL,
    kind          VARCHAR(30)  NOT NULL,
    storage_key   VARCHAR(255) NOT NULL,
    width         INTEGER      NOT NULL,
    height        INTEGER      NOT NULL,
    mime_type     VARCHAR(100) NOT NULL,
    size          BIGINT       NOT NULL,
    color_profile VARCHAR(200),
    created_at    BIGINT       NOT NULL,
    PRIMARY KEY (asset_id, revision, kind),
    CONSTRAINT fk_renditions_asset FOREIGN KEY (asset_id) REFERENCES assets (id)
);

CREATE TABLE jobs (
    id         VARCHAR(36)  NOT NULL PRIMARY KEY,
    type       VARCHAR(30)  NOT NULL,
    asset_id   VARCHAR(36)  NOT NULL,
    state      VARCHAR(20)  NOT NULL,
    attempts   INTEGER      NOT NULL,
    last_error VARCHAR(500),
    run_after  BIGINT       NOT NULL,
    created_at BIGINT       NOT NULL,
    updated_at BIGINT       NOT NULL
);
CREATE INDEX ix_jobs_state_run ON jobs (state, run_after);
CREATE INDEX ix_jobs_asset ON jobs (asset_id);
