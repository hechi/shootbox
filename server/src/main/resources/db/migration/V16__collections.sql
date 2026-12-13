-- SPDX-License-Identifier: AGPL-3.0-only
-- Sets of photos picked from different shoots. An item points at a file; it holds no copy.
CREATE TABLE collections (
    id         VARCHAR(36)  NOT NULL PRIMARY KEY,
    org_id     VARCHAR(36)  NOT NULL,
    name       VARCHAR(100) NOT NULL,
    name_key   VARCHAR(100) NOT NULL,
    created_by VARCHAR(36)  NOT NULL,
    created_at BIGINT       NOT NULL,
    updated_at BIGINT       NOT NULL,
    CONSTRAINT uq_collection_name UNIQUE (org_id, name_key),
    CONSTRAINT fk_collection_org FOREIGN KEY (org_id) REFERENCES organizations (id)
);
CREATE TABLE collection_items (
    collection_id VARCHAR(36) NOT NULL,
    asset_id      VARCHAR(36) NOT NULL,
    added_at      BIGINT      NOT NULL,
    PRIMARY KEY (collection_id, asset_id),
    CONSTRAINT fk_collection_item_collection FOREIGN KEY (collection_id) REFERENCES collections (id)
);
CREATE INDEX ix_collection_item_asset ON collection_items (asset_id);
CREATE INDEX ix_collection_item_added ON collection_items (collection_id, added_at);
