-- SPDX-License-Identifier: AGPL-3.0-only
-- Who approved a revision: a user id or a guest session id. Only the approver (or the team) may withdraw it.
ALTER TABLE revisions ADD COLUMN approved_by_id VARCHAR(36);
