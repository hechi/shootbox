-- SPDX-License-Identifier: AGPL-3.0-only
-- Selections that the team has dealt with. The entry is a "selection.sent" row of the audit log.
CREATE TABLE inbox_done (
    entry_id VARCHAR(36) NOT NULL PRIMARY KEY,
    org_id   VARCHAR(36) NOT NULL,
    done_by  VARCHAR(36) NOT NULL,
    done_at  BIGINT      NOT NULL,
    CONSTRAINT fk_inbox_done_org FOREIGN KEY (org_id) REFERENCES organizations (id)
);
