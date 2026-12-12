-- SPDX-License-Identifier: AGPL-3.0-only
-- What an asset looks like to the photographer: their own marks, else what the clients chose, kept up to date
-- whenever a mark is written. It makes filters, sorts and counts a plain join. The server fills it for marks
-- that were written before this table existed when it starts.
CREATE TABLE review_summary (
    asset_id   VARCHAR(36)  NOT NULL PRIMARY KEY,
    stars      INTEGER      NOT NULL,
    rated_by   INTEGER      NOT NULL,
    stars_sum  INTEGER      NOT NULL,
    average_x100 INTEGER   NOT NULL,
    label      VARCHAR(10),
    flag       VARCHAR(10),
    likes      INTEGER      NOT NULL,
    updated_at BIGINT       NOT NULL,
    updated_by VARCHAR(100) NOT NULL,
    CONSTRAINT fk_summary_asset FOREIGN KEY (asset_id) REFERENCES assets (id)
);
CREATE INDEX ix_review_states_asset ON review_states (asset_id);
