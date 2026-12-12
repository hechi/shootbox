-- SPDX-License-Identifier: AGPL-3.0-only
CREATE TABLE comments (
    id               VARCHAR(36)  NOT NULL PRIMARY KEY,
    asset_id         VARCHAR(36)  NOT NULL,
    revision         INTEGER      NOT NULL,
    author_kind      VARCHAR(10)  NOT NULL,
    author_id        VARCHAR(36)  NOT NULL,
    author_name      VARCHAR(100) NOT NULL,
    author_is_client BOOLEAN      NOT NULL,
    body             TEXT         NOT NULL,
    start_ms         BIGINT,
    end_ms           BIGINT,
    resolved         BOOLEAN      NOT NULL,
    created_at       BIGINT       NOT NULL,
    edited_at        BIGINT,
    CONSTRAINT fk_comment_asset FOREIGN KEY (asset_id) REFERENCES assets (id)
);
CREATE INDEX ix_comments_asset ON comments (asset_id, created_at);

CREATE TABLE annotations (
    id               VARCHAR(36)  NOT NULL PRIMARY KEY,
    asset_id         VARCHAR(36)  NOT NULL,
    revision         INTEGER      NOT NULL,
    author_kind      VARCHAR(10)  NOT NULL,
    author_id        VARCHAR(36)  NOT NULL,
    author_name      VARCHAR(100) NOT NULL,
    author_is_client BOOLEAN      NOT NULL,
    shape_type       VARCHAR(10)  NOT NULL,
    color            VARCHAR(7),
    points           TEXT         NOT NULL,
    note             VARCHAR(1000),
    start_ms         BIGINT,
    end_ms           BIGINT,
    created_at       BIGINT       NOT NULL,
    CONSTRAINT fk_annotation_asset FOREIGN KEY (asset_id) REFERENCES assets (id)
);
CREATE INDEX ix_annotations_asset ON annotations (asset_id, created_at);
