-- SPDX-License-Identifier: AGPL-3.0-only
ALTER TABLE audit_log ADD COLUMN actor_id VARCHAR(36);
ALTER TABLE audit_log ADD COLUMN actor_kind VARCHAR(10);
ALTER TABLE audit_log ADD COLUMN asset_id VARCHAR(36);

-- Where each person stopped reading the activity feed. The reader is a user or a guest session.
CREATE TABLE activity_reads (
    reader_id VARCHAR(36) NOT NULL PRIMARY KEY,
    read_at   BIGINT      NOT NULL
);
